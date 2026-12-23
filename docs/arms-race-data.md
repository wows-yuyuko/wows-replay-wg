# 军备竞赛（Arms Race）数据调查与渲染指南

> **目标受众**: 消费 `ReplayDumper` 输出、需要渲染小地图军备竞赛 buff 掉落/捕获的前端/后端开发者。
> **覆盖范围**: 军备竞赛的三个数据结构（`drop_events` / `buff_zones` / `captured_buffs`）与易混淆的
> 战斗机巡逻圈（`fighter_zones`）的语义、关联关系、时间基准、字段调查结论、渲染指南。
> **前置**: `docs/replay-dumper-output-structure.md` §4.4、`docs/replay-dumper-minimap.md` §4。
> **基准数据**: 本仓库 `ReplayDumper` 输出；军备竞赛样本 `...Zigzag`（15.7）、占点样本 `...AngelWings`（15.6）。

---

## 1. 关键结论（先看这里）

`InteractiveZone` 是服务器的**通用「小地图圆圈」实体**，靠 `type`（UINT8）区分用途：

| `type` | 是什么 | radius | team_id | 输出到 |
|---|---|---|---|---|
| **6** | 军备竞赛**掉落点**（buff 将在这里掉出） | 48 | -1 | `buff_zones` |
| **9** | 占领点 | 各异 | -1 | `capture_points` |
| **12** | **战斗机巡逻圈**（与 buff 无关） | 116.667 / 146.667 | 0/1 | `fighter_zones` |

- **没有「powerup 拾取物」实体**。早期文档里「powerup = radius 116.667」是**误判**——那是 `type=12`
  的战斗机巡逻圈，不是 buff。
- 三者 `componentsState` 都带 `controlPoint`/\`captureLogic` 键，区别只在 `controlPoint` 是不是
  `DictVal`（占领点是 DictVal，其余是 NullVal）。旧代码用「有无 controlPoint」二分，会把战斗机圈漏进
  `buff_zones`；现已按 `type` 三分。

---

## 2. 数据流

军备竞赛的 buff 生命周期只有「掉落点 → 预告 → 被拿」三段（没有独立 powerup）：

```
掉落点(buff_zones, type=6, radius=48, 整数坐标, team_id=-1)
   │  服务器 state.drop.data 预告
   ▼
drop_events{id, zone_id=掉落点, params_id=buff类型, is_contested, start_time=计划掉落时间}
   │  玩家在掉落点位置拾取
   ▼
captured_buffs{params_id, team_id=捕获队伍, clock=捕获时刻}
```

战斗机巡逻圈是**另一条独立数据**，与 buff 掉落/捕获无关：

```
战斗机圈(fighter_zones, type=12, radius=116.667/146.667, team_id=0/1, owner_id=拥有者实体id)
   │  effectState.leftTime 倒计时，EntityLeave 消失
```

---

## 3. 数据结构

| 数据 | 来源包/属性 | 位置 | 性质 | 字段 |
|---|---|---|---|---|
| `drop_events` | `state.drop.data` | 顶层（--minimap） | 事件流（一次性，18 条样例） | `{id, zone_id, params_id, is_contested, start_time, x, z, clock}` |
| `buff_zones` | `EntityCreate` InteractiveZone `type=6` | 帧内 `frames[].buff_zones` | 当前活跃掉落点快照 | `{entity_id, x, z, radius, team_id, is_active, clock, params_id?}` |
| `captured_buffs` | `state.drop.picked` | 顶层 | 事件流（一次性，14 条样例） | `{params_id, team_id, clock}` |
| `fighter_zones` | `EntityCreate` InteractiveZone `type=12` | 帧内 `frames[].fighter_zones` | 当前活跃战斗机巡逻圈快照 | `{entity_id, x, z, radius, team_id, owner_id, left_time, clock}` |

### 字段语义

- **`drop_events`**：掉落计划（权威的「哪个点何时掉什么 buff」）。
  - `id` = 掉落事件序号（1..N）；`zone_id` = 掉落点实体 id；`params_id` = buff 的 GameParamId；
  - `is_contested` = 该掉落是否处于争夺中（`DROP_ITEM_STATE.isContested`，BOOL）；
  - `start_time` = 计划掉落时间（**游戏内秒**，服务器下发）；`clock` = 计划被解析的 **raw clock**；
  - `x`/`z` = 掉落点坐标（后端经 `zone_id` 关联 `dropZonePositions` 累积表填好）。
- **`buff_zones`**：掉落点位置快照（**只含 `type=6`**）。`radius=48`、`team_id=-1`、整数坐标。
  `params_id` 由后端经 `entity_id == drop_events.zone_id` **精确回填**（「要掉什么 buff」）。
  `clock` = 实体 `EntityCreate` 时刻（raw clock）。
- **`captured_buffs`**：被拿。`params_id` = buff 类型；`team_id` = 捕获队伍（`state.drop.picked` 里第一个
  owner 的 teamId）；`clock` = 捕获时刻（raw clock）。
- **`fighter_zones`**：战斗机巡逻圈（`type=12`，**不是 buff**）。`team_id` = 归属队伍；`owner_id` = 拥有该圈的
  实体 id（一条船/玩家实体，可用于反查归属）；`left_time` = EntityCreate 时剩余巡逻时间（秒）；
  `clock` = 实体创建时刻（raw clock）。

### buff 类型（GameParamId）

军备竞赛的 buff 类型只有 4 种，`drop_events`/`captured_buffs` 共用同一套 id：

| params_id | 十六进制 |
|---|---|
| `4291708848` | `0xffce47b0` |
| `4251862960` | `0xfd6e47b0` |
| `4292757424` | `0xffde47b0` |
| `4250814384` | `0xfd5e47b0` |

前端拿 `params_id` 去 `wowsinfo.json`/game_params 查图标、名称。

---

## 4. 关联分析

| 关联 | 键 | 能否 |
|---|---|---|
| `drop_events` ↔ `buff_zones`(掉落点) | `zone_id` = `entity_id` | ✅ 精确（后端已把 `params_id` 回填到掉落点条目） |
| `drop_events` ↔ `captured_buffs` | `params_id` = `params_id` | ✅ 精确（但多个掉落点可能同 `params_id`，需 time 兜底） |
| `captured_buffs` ↔ 掉落点 | — | ❌ 断（`drop.picked` 无 `zoneId`/`id`） |
| `fighter_zones` ↔ buff | — | 无关联（两类独立实体） |

**断链根因**：`state.drop.picked` 只下发 `{paramsId, owners}`，`owners` 是捕获者 Avatar，没有「被拿的
buff 是哪个掉落点」的 `zoneId`/`id`。因此「`captured_buffs` → 对应掉落点」只能启发式（见 §6）。

---

## 5. 时间基准

| 基准 | 字段 | 说明 |
|---|---|---|
| **raw clock**（回放开始） | `frames[].clock`、`buff_zones.clock`、`fighter_zones.clock`、`captured_buffs.clock`、`drop_events.clock` | 同轴，前端可直接对齐 |
| **游戏内秒**（battle_start） | `drop_events.start_time` | 服务器下发的计划掉落时间，与 raw clock 差一个 `battle_start` 偏移 |

渲染一律用 **raw clock** 对齐；`start_time` 仅作服务器语义参考。

---

## 6. 渲染指南

### 6.1 基本结论

- **buff 的「生成/被拿」用 `drop_events + captured_buffs` 渲染即可**；`buff_zones` 只含掉落点，`params_id`
  已回填，直接查图标。
- **`fighter_zones` 是独立的战斗机巡逻圈**，单独渲染（圆 + `team_id` 上色 + `left_time` 倒计时），
  **不要当 buff**。

### 6.2 渲染流程

```
按 clock 递增推进（帧循环）：
  ① 渲染 frames[i].entities（船位）
  ② 渲染 frames[i].buff_zones（掉落点，params_id 决定图标）
  ③ 渲染 frames[i].fighter_zones（战斗机巡逻圈，team_id 上色，left_time 倒计时）
  ④ 触发 drop_events（clock 到达的掉落事件 → 掉落点位置播掉落动画）
  ⑤ 触发 captured_buffs（clock 到达的被拿事件 → 播被拿动画，team_id 上色）
```

- 掉落点：buff 类型直接读该条目 `params_id`（后端已回填）。
- 没被拿的 buff：`drop_events`（18）> `captured_buffs`（14）时，多出的 buff 没有「被拿」事件，会一直挂到
  对局结束，前端自行处理（结束清掉或一直显示）。

### 6.3 「被拿的 buff 是哪个掉落点」的启发式

需要把「被拿」精确对应到某个掉落点时（可选），用 `drop_events` 做桥梁 + 时间就近：

```
captured_buffs.params_id → drop_events.params_id（精确）
  → 找「该 params_id 且 clock/start_time 最接近 captured_buffs.clock」的 drop_event → 掉落点坐标
  → 就近匹配该掉落点 → 移除
```

同 `params_id` 的掉落点通常只有几个，掉落点坐标已知，就近匹配够用。

---

## 7. 源码索引

| 内容 | 位置 |
|---|---|
| `DropEvent`（掉落计划 record） | `ingest/DropEvent.java` |
| `FighterZoneState`（战斗机圈 record） | `ingest/FighterZoneState.java` |
| `state.drop.data` 解析（→ dropEvents） | `ingest/BattleWorld.java` `ingestStatePropertyUpdate` |
| `state.drop.picked` 解析（→ capturedBuffs） | `ingest/BattleWorld.java` `ingestStatePropertyUpdate` |
| InteractiveZone `type` 三分（buff/占领点/战斗机圈） | `ingest/BattleWorld.java` `ingestInteractiveZone` |
| 掉落点坐标累积表（`dropZonePositions`） | `ingest/BattleWorld.java` |
| 输出记录（`DropEventEntry`/`BuffZoneEntry`/`FighterZoneEntry`/`CapturedBuff`） | `dumper/minimap/MinimapOutput.java` |
| 掉落点 `params_id` 回填（`enrichBuffZones`） | `dumper/minimap/MinimapExtractor.java`（`extractCompressed`/`ReplayDumper.dump`/`MinimapMerger.merge` 调用） |
| 顶层输出装配 | `dumper/ReplayDumper.java` `assembleFinal`（`drop_events`/`captured_buffs`；`buff_zones`/`fighter_zones` 只在 `minimap.frames[]` 内） |
| 数据结构简表 | `docs/replay-dumper-output-structure.md` §4.4 |

---

## 8. 未解决的开放项

- **`captured_buffs` → 掉落点精确关联**：服务器未下发 `drop.picked` 的 `zoneId`/`id`，只能启发式（§6.3）。
- **`fighter_zones.left_time` 实时更新**：当前只在 `EntityCreate` 时记录一次 `left_time`；若需要实时倒计时，
  需解析后续 `effectState.leftTime` 的 property 更新（目前未做，渲染方可自行用 `left_time - (now - clock)` 估算）。
