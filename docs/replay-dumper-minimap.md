# replay-dumper Minimap 数据提取流程参考

> **目标受众**: 需要从零实现 Java 版 replay 解析器 / 理解 minimap 时间线数据的开发者。
> **覆盖范围**: `replay-dumper` crate 的 minimap 数据提取 —— 坐标解码、三条提取路径（Single / Fast / Full）、数据结构、输出 JSON 装配。
> **前置依赖**: `docs/replay-parser-java-port.md`（包解析/解码）、`docs/replay-parser-battle-report.md`（战报）。
> **基准实现**: Rust crate `replay-dumper` 的 `src/position.rs` 与 `src/pipeline.rs`。
> **本地参考仓库**: Rust 基准实现位于本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/replay-dumper`、`crates/wows-replays`、`crates/wows-battle-world`）。

---

## 目录

1. [总览](#1-总览)
2. [入口与选项](#2-入口与选项)
3. [坐标系与 packedData 解码](#3-坐标系与-packeddata-解码)
4. [Single / Full 路径（走 ECS）](#4-single--full-路径走-ecs)
5. [Fast 路径（主回放 ECS + alt 原始扫描）](#5-fast-路径主回放-ecs--alt-原始扫描)
6. [数据结构定义](#6-数据结构定义)
7. [输出 JSON 装配](#7-输出-json-装配)
8. [与渲染器的衔接](#8-与渲染器的衔接)
9. [边界情况与语义清单](#9-边界情况与语义清单)
10. [附录: 源码索引](#10-附录-源码索引)

---

## 1. 总览

minimap 提取是 replay-dumper 的**可选**功能（`--minimap` 开启），产出整场战斗的位置时间线：逐帧船位、开火、命中、伤害、死亡、烟雾、飞机、鱼雷、建筑、Buff 区、天气等，用于渲染 minimap 视频或热力分析。

数据源只有两类包：

| 包 | 内容 | 走向 |
|---|---|---|
| `updateMinimapVisionInfo`（EntityMethod） | 归一化位置 + 朝向 + 可见性（`packedData: u32`） | 帧内实体位置 |
| `receiveDamagesOnShip` / `receiveVehicleDeath` / 射击与命中相关包 | 伤害 / 死亡 / 齐射 / 命中 | 事件流（每时钟边界记录） |

处理框架：

```
extract_minimap_data(game_data, primary, merges, step, params, mode)
   │
   ├─ mode = Single  → 仅主回放走 MergedReplays(空 merges)
   ├─ mode = Full    → MergedReplays 时间对齐交错全部回放
   └─ mode = Fast    → 主回放全 ECS + alt 回放轻量原始包扫描
   │
   ├─ 逐时钟边界: 收集 damage / firing / shot_hits 事件
   ├─ 每 step tick: 快照 Frame（实体/飞机/鱼雷/烟雾/建筑/ward/Buff/天气/比分/占领点）
   └─ 循环后: 终局状态 battle_stage / winning_team / dead_ships / scoring_rules ...
```

---

## 2. 入口与选项

pipeline.rs:118-122 在 `options.minimap` 时调用：

```rust
position::extract_minimap_data(
    &game_data, &replay_file, &options.alt_replays,
    options.minimap_step, params_mm, options.merge_mode,
)
```

| 选项 | 默认 | 作用 |
|---|---|---|
| `minimap_step` | 7 | 每 N 个时钟边界输出一帧 |
| `merge_mode` | Single | `single` / `fast` / `full` |
| `compress` | None | 对 frames/事件流做 brotli(0-11) + base64 |
| `alt_replays` | 空 | fast/full 的额外视角 |

CLI 用字符串（main.rs:172-176），FFI 用整数 0/1/2（ffi.rs:155-157）。

**注意**：`extract_minimap_data` 需要 `params: Vec<Param>`（pipeline 里先 clone 一份，minimap 需要同时持有原始 params 建 provider 和建 report provider）。

---

## 3. 坐标系与 packedData 解码

所有 minimap 位置都来自 `updateMinimapVisionInfo` 的参数 `packedData`，是一个 32 位打包值：

```
bit 0-10   : x      (11 bit, 0..2047)
bit 11-21  : y      (11 bit, 0..2047)
bit 22-29  : heading (8 bit, 0..255)
bit 30     : unknown (big hunt 相关；Java/Rust 均未消费)
bit 31     : is_disappearing
```

解码公式（两处实现，必须一致）：

| 量 | 公式 |
|---|---|
| x | `x_raw / 512 - 1.5` |
| y | `y_raw / 512 - 1.5` |
| heading | `heading_raw / 256 * 360 - 180`（度，0 向上，顺时针为正） |
| sentinel | `x_raw == 0 && y_raw == 0` → 不可见 |
| is_minimap_ping | `disappearing && !sentinel`（水听式一次性 ping，不当作持续探测） |
| visible | `!sentinel && !is_minimap_ping`（= `!sentinel && !disappearing`） |

可见性相关的三个字段（输出到 `frames[].entities[]`）：

| 字段 | 来源 | 含义 |
|---|---|---|
| `visible` | packedData | 该视角小地图上是否有位点（视角相关） |
| `visibility_flags` | Vehicle 属性 `visibilityFlags` | 服务器权威探测原因掩码（雷达/水听/目视…），非零=被点亮 |
| `is_invisible` | Vehicle 属性 `isInvisible` | 实体主动隐身态（潜艇下潜/烟雾），独立于探测 |

- **ECS 路径**：decoder 在 `decode.rs:2008-2031` 解码成 `MinimapUpdate`，ingest 写入 `MinimapPlacement` 组件（`ingest/positions.rs:66`），逐帧从 `world.minimap()` 读。
- **Fast 路径**：不经过 decoder，在 `position.rs:404-422` 内联位解算。

`NormalizedPos`（`wows-core/src/game_types.rs:676`）范围约 `[-1.5, 1.5]`，是**归一化坐标**；渲染器再结合 `space_size` 换算成像素（见 §8）。

---

## 4. Single / Full 路径（走 ECS）

### 4.1 流程

`extract_minimap_data` 统一构造 `MergedReplays::new`（Single 时 merges 为空切片），即使单回放也走合并驱动器：

```
session = MergedReplays::new(specs, &provider, &constants, version, primary, merges)
session.world_mut().set_shot_tracking(ShotTracking::Tracked)   // 开启 ShotHitLog
battle_start = session.battle_start_clock()                     // 主视角扫出的战斗开始时钟
to_elapsed(c) = c - battle_start                                 // 所有时钟统一转 elapsed

while let Some(safe_clock) = session.step() {
    pending_shot_hits.extend(session.world().shot_hits())        // ShotHitLog 每包清空，先攒
    if clock != last_elapsed {                                  // 时钟边界
        // 1. damage: damage_ledger 按 aggressor 计数 diff → 只推新事件
        // 2. firing: for_each_active_shot 的新增 salvo（游标）→ 逐条 ShotEntry（不按 salvoId 去重）
        // 3. shot_hit: drain pending → ShotHitEntry
        if tick % step == 0 {                                   // 帧快照（抽稀）
            frames.push(Frame { ... 见 4.2 ... })
        }
    }
    last_elapsed = clock; tick += 1
}

// 循环后，终局状态
battle_stage  / finish_type  / dead_ships（world.dead_ships()）
arena_id（session.arena_id()）/ captured_buffs / scoring_rules / winning_team
session.finish()
```

### 4.2 帧内容（Frame）

每帧从 ECS 世界快照（position.rs:560-754）：

| 字段 | 来源 | 说明 |
|---|---|---|
| `entities` | `world.minimap()` + `world.vehicle_props_all()` | 船位 + 用 VehicleProps 补 team_id/health/max_health/is_alive/visibility_flags/is_invisible |
| `planes` | `world.active_planes()` | 飞机 |
| `torpedoes` | `world.active_torpedoes()` | 鱼雷 |
| `smoke_screens` / `buildings` / `active_wards` / `buff_zones` / `weather_zones` | 对应读侧查询 | 区域类实体 |
| `team_scores` / `capture_points` | `world.team_scores()` / `world.capture_points()` | 当前比分/占领 |
| `time_left` | `world.time_left()` | 剩余秒数 |

### 4.3 事件流（不受 step 门控）

- **damage**：每个时钟边界对 `damage_ledger` 做**按 aggressor 的累计条数 diff**，只输出新增事件。
- **firing**：**不按 salvoId 去重**（一个 `(ownerId, salvoId)` 可对应多条记录且编号整场复用）；`lastSalvoCount` 游标只处理新增 salvo，逐条输出 `ShotEntry`（含每发炮弹 origin/pitch/speed/target/...）。单视角内每发炮弹（ownerId + shotId）只下发一次（21 份回放核对过）。2026-12-24 修复（commit `3756f93`）。
- **shot_hits**：`ShotHitLog` 每包清空，所以先攒到 `pending_shot_hits`，时钟边界 drain 成 `ShotHitEntry`（含命中位置、弹道、命中时受害者位置）。

### 4.4 烟雾（SmokeScreen）专项

烟雾是「拉长烟幕」区域类实体，语义与其他帧内区域（建筑/天气）不同，单独说明。

**实体模型**（`entity_defs/SmokeScreen.def`）：属性 `bcRadius` / `points` / `radius` / `height` /
`activePointIndex` / `spawnPointEffect` / `livePointEffect`；实现 `BattleLogicEntityOwner` + `WeatherOwner`
接口；`IsManualAoI=true`（位置走 `NonVolatilePosition` 0x2a 包，不走 Position 外推）。中心位置 `x/z` =
实体创建位置（基本不动）。**关键语义**：`points` 是**整条烟雾轨迹（含未来位置）**，真正「已生成」的
部分由 `activePointIndex`（INT8）标记——前端只应渲染 `points[0..activePointIndex]`，否则会把未来烟团
一次画满（表现为「飞机没飞、烟雾先全拉好」）。

**生命周期**（无 duration，纯服务器驱动）：

1. **创建**：`EntityCreate`(0x05) type `"SmokeScreen"` → `smokeScreens.put(eid, es)`，读 `radius` 存
   `smokeRadius`，初始化 `smokePoints = [中心位置]`（对标 Rust `points: vec![position]`），并读初始
   `activePointIndex`。
2. **增长/消散**：`points` 属性更新（`PropertyUpdate` 的 `NestedUpdate`）——`SetRange` 追加/替换沿途
   烟团位置，`RemoveRange` 删除已消散的旧烟团。烟团位置三种编码：`Vector3(x,y,z)` / `Vector2(x,z)` /
   `Array[x,z]`。
3. **活跃游标**：`activePointIndex` 属性更新（`EntityProperty`，INT8）标记「已生成到第几个烟团」，
   随船前进逐步增大。
4. **销毁**：`EntityLeave`(0x04) → 从 `smokeScreens` 与 `entities` 移除、`isAlive=false`。客户端不本地
   推算过期，出现/消失都由服务器实体创建/销毁包驱动。

**输出语义：存活集合快照，不是事件流**：每帧 `smoke_screens[]` 列当前存活烟雾全集，同一 `entity_id`
在存活期内**每帧重复出现**，销毁后消失。对比 `firing_events`/`damage_events`/`dead_ships` 等事件流
（每事件只出现一次）；消费方要拿烟雾的生成/消失时刻只能跨帧做集合差集，且只精确到帧粒度（`SmokeEntry`
无 `added_at/removed_at`，拿不到精确销毁 clock）。

**长烟雾的展示**：

- 时间维度：持续一分钟的烟雾 = 一个 `SmokeScreen` 实体，在存活期每一时钟边界帧里重复出现同一
  `entity_id`。
- 空间维度：`points` 数组随时间增长/移除，还原沿途烟团形状；`x/z/radius` 只是中心点 + 单个烟团半径。

**与玩家的关系：不绑定**：`SmokeEntry` 无 `owner_meta_id`（对比 `planes`/`torpedoes`/`active_wards`
都有 `owner_meta_id`）。`SmokeScreen` 实体创建 props 未解析 owner；`OWNER_ID` 属性
（`ownerID`/`ownerId`/`ownerEntityId`）在 `PropertyDecoder` 被识别但标注 "recorded but not yet handled"。

**Java 落地（对标 Rust）**：

| 环节 | Rust | Java |
|---|---|---|
| 状态 | `SmokeScreenState{radius, position, points}`（components.rs:180） | `EntityState.smokeRadius` + `smokePoints`（:48,50） |
| 创建初始化 | `handle_smoke_create`（entities.rs:162，`points: vec![position]`） | `SmokeScreen` case（BattleWorld:645，`smokePoints=[中心]`） |
| points 更新 | `apply_smoke_points_update`（zones.rs:498） | `BattleWorld.applySmokePoints`（:1009） |
| 输出 | `SmokeScreenEntry{entity_id,x,z,radius}`（**未带 points/activePointIndex**） | `SmokeEntry{entity_id,x,z,radius,points,active_point_index}`（**已补**） |

> Java 输出 `points`（`List<Vec3>`，可空）与 `active_point_index`（int，-1 未知）是对 Rust
> `SmokeScreenEntry` 的**扩展**——Rust 侧 `SmokeScreenState.points` 有维护但输出层 `SmokeScreenEntry`
> 未带出（`activePointIndex` 连状态层都未解析）；这是还原长烟雾形状与「逐步拉长」渲染所需。

---

## 5. Fast 路径（主回放 ECS + alt 原始扫描）

### 5.1 主回放

与 §4 相同，但用 `BattleWorld` 直接逐包（`extract_minimap_fast`，position.rs:804）：`world.process` + 相同的事件/帧提取循环。

### 5.2 alt 回放：fast_extract_secondary（position.rs:321）

**不开 ECS**，`ReplayPacketParser` 直接扫原始包，只抓 5 类数据（`FastSecondaryData`）：

| 数据 | 来源包 | 内容 |
|---|---|---|
| `damage` | `receiveDamagesOnShip` | aggressor=`vehicleID`，victim=方法 entity_id，amount=`damage` |
| `deaths` | `receiveVehicleDeath` | (clock, victim_id) |
| `positions` | `updateMinimapVisionInfo` | 内联解 packedData → 归一化坐标 + heading + visible |
| `health/max_health/team/is_invisible` | `EntityProperty` | 属性更新流 |

位置抽稀：`pos_buf: HashMap<eid, (clock, nx, ny, heading, visible)>` **每实体只留最新**，`step` 边界冲刷到 `positions`，位置记录量比逐 tick 记录少约 step 倍。

**队伍推断**（position.rs:468-477）：一个回放中 Position 记录最多的实体一定是录制玩家自己（自己+队友永远可见），取其 `teamId` 作为该 alt 视角的队伍，只保留同队位置。

### 5.3 合并进主回放帧（position.rs:1005-1134）

1. **damage**：按 `(aggressor_id, victim_id, clock.to_bits())` 去重（同一物理命中可能被多个视角报告）后追加。
2. **属性流**：各自按时钟排序，对每帧用**游标**（`while clock <= frame.clock`）推进应用。
3. **补齐主回放盲区**：
   - 主帧实体 health/max_health 为 0、team 为 -1 时用 alt 数据补（主回放优先，非缺不补）；
   - alt 看到但主帧没有的实体 → 追加 `MinimapEntry`；
   - `dead_set` 标记已死。
4. **death 合并**：按 victim_id 去重并入 `dead_ships`（位置未知 → `x/z = None`）。

---

## 6. 数据结构定义

`MinimapOutput`（position.rs:96）：

| 字段 | 说明 |
|---|---|
| `arena_id` | 第一个通过校验的 arena id |
| `frames` | 位置时间线 |
| `firing_events` | 齐射事件流 |
| `damage_events` | 伤害事件流 |
| `shot_hits` | 命中事件流 |
| `dead_ships` | 沉船（位置+时间） |
| `battle_stage` | 最终战斗阶段 |
| `winning_team` | 获胜队伍 0/1，-1 平局 |
| `finish_type` | 结束方式（timeout/extermination/score） |
| `scoring_rules` | 分数规则 |
| `captured_buffs` | 军备竞赛 Buff（到达顺序） |

事件类：`DamageEntry`（clock/aggressor/victim/amount）、`ShotEntry`（avatar/owner/params/salvo/各炮弹）、`ShotHitEntry`（owner/victim/hit_type/位置/弹道/fired_at/victim_position）。

---

## 7. 输出 JSON 装配

pipeline.rs:586-603，`build_json_output` 末尾把 minimap 数据挂进顶层 JSON：

```
frames / firing_events / damage_events / shot_hits
    (compress_level 时 → compress_minimap_field: JSON → brotli → base64 字符串)
dead_ships / battle_stage / winning_team / scoring_rules
```

**不写进 JSON 的字段**：`MinimapOutput.captured_buffs`（顶层 `captured_buffs` 用的是 `report.captured_buffs()`）。

`space_size` 是顶层独立字段（pipeline.rs:553），不在帧内。

> **Java 落地（2026-08）**：`ReplayDumper`（`dumper/.../ReplayDumper.java`）对标 Single 模式
> 产出**单一 JSON**（meta + BattleReport + `game_events` 时间线 + `space_size` + minimap），
> CLI 入口 `DumperMain`（`<REPLAY> -b <base> [-o out] [--minimap]
> [--self-damage-stats] [--vehicle-events] [--battle-results] [--compress N]`）。
> - `space_size`：解析 `live/spaces/{map}/space.settings`（bounds+chunkSize，position.rs:40）；
> - `game_events`：consumable/kill/chat 按 clock 排序（pipeline.rs:358-429）；
> - minimap `battle_stage` 为阶段名（Waiting/Battle/Results/Finishing/Ended，对齐 Rust `Option<String>`）；
> - **vehicle 富化**：`ShipConfig` 解析（`core/.../data/ShipConfig.java`，对标 wowsunpack ship_config.rs）
>   → `vehicle{ship_id/modernizations/consumables/exteriors}` 原始 id（game_params 不做名称解析）；
> - **minimap 字段补齐**：shot_hits 加 `victim_id/fired_at/victim_position`、firing 加 `fired_at`、
>   torpedo 对齐 Rust（params_id/salvo_id/origin/direction/launched_at/updated_at/has_maneuver）、
>   planes 加 `last_updated`（`PlaneState.lastUpdateAt`）、
>   smoke_screens 加 `points`（`points` 属性 SetRange/RemoveRange 解析沿途烟团，还原长烟雾形状）；
> - **军备竞赛 drop_events**：`state.drop.data` 完整解析成 `drop_events`（`{id, zone_id, params_id,
>   is_contested, start_time, x, z, clock}`），掉落点坐标经 `zone_id` 关联 `dropZonePositions`（EntityCreate 时记录的
>   掉落区坐标累积表）；与 `buff_zones`（掉落点位置快照）、`captured_buffs`（被拿）通过 `params_id` 串成
>   「掉落 → 被拿」链路；掉落点（`radius=48`）的 `params_id` 已由 `MinimapExtractor.enrichBuffZones` 经
>   `entity_id == zone_id` 回填到 `frames[].buff_zones`；InteractiveZone `type=12` 的战斗机巡逻圈单独输出为
>   `frames[].fighter_zones`（与 buff 无关），详见 `docs/replay-dumper-output-structure.md` §4.4。
> - **battle_results 具名解析**：`BattleResultsResolver`（core，对标 wowsunpack battle_results.rs）
>   commonList/playersPublicInfo/playersPrivateInfo 位置数组 → 具名对象；vehicle 挂 `results_info`
>   （db_id 优先、username 兜底）+ `private_results_info`；输出 `playersPrivateInfo` 字段；
>   **Java 注**：`ReplayDumper` 已移除 `players[].vehicle` 的 `results_info` 输出节点（仅保留
>   `private_results_info`）；`BattleReport.VehicleEntity.results_info` 字段本身仍在（战报内部保留，
>   仅 dumper 装配层不再输出）。
> - **--compress N**：frames/firing/damage/shot_hits 各数组 JSON → **brotli**（brotli4j）→ base64 字符串；
> - 多 rep 合并（Fast/Full）暂未实现。
> 测试：`ReplayDumperIT` 输出 `temp/compare/java_dump.json`。

### 7.1 Java 移动增量压缩（`MinimapExtractor.extractCompressed()`）

Java 额外提供一种**移动数据压缩**输出（供外部程序分析，非 Rust 对标）：结构与 `MinimapOutput`
完全一致（frames 里 planes/torpedoes/smoke_screens/… 与全部事件流都保留），仅 frames 的
`entities` 改为**移动增量**——每帧只列出自上次输出以来位置（归一化移动 ≥ 0.01）或航向（≥ 1°）
或可见/探测/隐身/血量/存活发生显著变化、或首次出现的船。顶层加 `movement_delta: true` 标记，
消费方按 `meta_id` 逐帧合并即可重建轨迹。静止/匀速直行的船不再重复，实测移动实体数据约降 87%。

> 注意：`extractCompressed()` 返回 `MinimapOutput.Compressed`（多一个 `movement_delta` 字段），
> 默认 `extract()` 仍是全量帧，不受影响。阈值 `MOVE_EPSILON`/`HEADING_EPSILON` 在
> `MinimapExtractor` 内可调。

---

## 8. 与渲染器的衔接

- `space_size`（来自 `space.settings` 的 `<bounds>` 块坐标换算，position.rs:40）供渲染器把 `NormalizedPos` 转像素：
  `minimap-renderer/src/map_data.rs:84` 的 `normalized_to_minimap` 直接消费归一化坐标。
- 三事件流（firing/damage/shot_hits）+ 帧 + dead_ships 一起构成渲染 minimap 视频所需的全部输入。
- 多视角语义：alt 只补主视角看不见的（Fast 模式限定在 alt 自己队伍内），主回放数据优先。

---

## 9. 边界情况与语义清单

1. **sentinel 与 disappearing（is_minimap_ping）**：`(0,0)` 表示不可见；`disappearing=true` 且位置非 0 是
   一次性 ping（水听 hydrophone，`is_minimap_ping = disappearing && !sentinel`），不当作持续探测
   （`visible = !sentinel && !is_minimap_ping`）。ECS 路径对不可见实体**保留最后已知位置**
   （ingest/positions.rs:84-94）；Fast 路径标记 `visible=false`。
2. **帧抽稀 vs 事件完整**：Frame 每 `step` tick 一次；damage/firing/hit 每个时钟边界都记录。
3. **齐射不去重**（2026-12-24 修复）：salvoId 是每射击者计数器且整场复用，不能当去重键；单视角内由 `lastSalvoCount` 游标保证每条 salvo 只处理一次。
4. **伤害去重（Fast）**：`(aggressor, victim, clock)` 位级去重，跨视角同一命中只留一次。
5. **队伍过滤（Fast）**：alt 位置只保留录制玩家队伍，避免把 alt 视角自己的探测噪音混入。
6. **主回放优先**：alt 属性只在主数据为 0/-1 时补齐，绝不覆盖主回放有效值。
7. **包解析错误**：主循环 warn 后 break；Fast 的 alt 扫描 break；Full 的 `session.step()` 错误 warn 后返回 None 继续（position.rs:550-553）。
8. **死船位置可空**：alt 提供的死亡没有世界坐标 → `x/z = None`。
9. **烟雾无 duration**：`SmokeScreen` 实体只靠 `EntityCreate`/`EntityLeave` 驱动生命周期，无过期字段；
   沿途烟团由 `points` 的 `SetRange`/`RemoveRange` 维护（`applySmokePoints` 对未创建的实体容错：`es == null`
   直接 return）。`points` 是**整条轨迹（含未来位置）**，「已生成到哪」由 `activePointIndex`（INT8）标记，
   前端只渲染 `points[0..activePointIndex]`，否则未来烟团会被一次画满。

---

## 10. 附录: 源码索引

| 内容 | 文件 |
|---|---|
| 提取总入口 | `crates/replay-dumper/src/position.rs` (`extract_minimap_data`:495) |
| MergeMode 枚举 | `position.rs` (:87) |
| 坐标系换算 (Fast 内联) | `position.rs` (:404-422) |
| Full/Single 驱动循环 | `position.rs` (:519-800) |
| Fast 路径 | `position.rs` (`extract_minimap_fast`:804, `fast_extract_secondary`:321, 合并:1005-1134) |
| 数据结构 | `position.rs` (:96-290) |
| space.settings 解析 | `position.rs` (`parse_space_settings`:40) |
| 输出装配 | `crates/replay-dumper/src/pipeline.rs` (:586-603) |
| 压缩工具 | `crates/replay-dumper/src/lib.rs` (`compress_minimap_field`:24) |
| packedData 官方解码 | `crates/wows-replays/src/analyzer/decoder/decode.rs` (:2008-2031) |
| MinimapPlacement 组件 | `crates/wows-battle-world/src/components.rs` (:104) |
| minimap 摄入 | `crates/wows-battle-world/src/ingest/positions.rs` (`handle_minimap_updates`:66) |
| NormalizedPos | `crates/wows-core/src/game_types.rs` (:676) |
| 归一化→像素 | `crates/minimap-renderer/src/map_data.rs` (:84) |
| SmokeScreen 实体定义 | `live/scripts/entity_defs/SmokeScreen.def` |
| 烟雾状态组件 | `crates/wows-battle-world/src/components.rs` (`SmokeScreenState`:181) |
| 烟雾创建 | `crates/wows-battle-world/src/ingest/entities.rs` (`handle_smoke_create`:162) |
| 烟雾 points 更新 | `crates/wows-battle-world/src/ingest/zones.rs` (`apply_smoke_points_update`:498) |
| 烟雾销毁（EntityLeave） | `crates/wows-battle-world/src/ingest/entities.rs` (`handle_entity_leave`:519) |
