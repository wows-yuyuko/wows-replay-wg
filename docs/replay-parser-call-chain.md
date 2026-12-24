# World of Warships Replay Parser — 端到端调用链参考

> **目标受众**: 需要从零实现 Java 版 replay 解析器的 AI/开发者。
> **覆盖范围**: 从应用入口加载一个 `.wowsreplay` 文件开始，直到产出最终 `BattleReport` 的**完整调用链**，含单回放路径与多视角合并路径。
> **前置依赖**: 本文串联并引用 `docs/replay-parser-java-port.md`（Layer 0-3）与 `docs/replay-parser-battle-report.md`（战报装配层）。
> **基准实现**: Rust crate `wows-replays` + `wows-battle-world` + `wows-toolkit`。
> **本地参考仓库**: Rust 基准实现位于本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/wows-replays`、`crates/wows-battle-world`、`crates/wows-toolkit`、`crates/wowsunpack`）。

---

## 目录

1. [端到端调用链总览](#1-端到端调用链总览)
2. [应用层入口 (wows-toolkit)](#2-应用层入口-wows-toolkit)
3. [ReplayFile 构造 (Layer 0)](#3-replayfile-构造-layer-0)
4. [版本匹配与游戏数据准备](#4-版本匹配与游戏数据准备)
5. [Replay::parse 主入口](#5-replayparse-主入口)
6. [包帧解析与语义解码 (Layer 1-2)](#6-包帧解析与语义解码-layer-1-2)
7. [BattleWorld 与 ECS 摄入 (Layer 3)](#7-battleworld-与-ecs-摄入-layer-3)
8. [BattleWorld::finish](#8-battleworldfinish)
9. [into_report 战报装配 (Layer 4)](#9-into_report-战报装配-layer-4)
10. [MergedReplays 多视角合并](#10-mergedreplays-多视角合并)
11. [BattleReport 消费方](#11-battlereport-消费方)
12. [Java 实现建议](#12-java-实现建议)
13. [附录: 源码索引](#13-附录-源码索引)

---

## 1. 端到端调用链总览

整个管线从「文件」到「战报」分为 4 个逻辑段，跨 3 个 crate：

```
┌──────────────────────────────────────────────────────────────────┐
│  A. 应用层加载 (wows-toolkit)                                       │
│  ReplayLoadingRequest::load()                                       │
│    └─ build_replay_from_path() → ReplayFile::from_file()           │
│         → ReplayFile { meta, raw_meta, packet_data }                │
│    └─ 版本匹配 → GameMetadataProvider + GameConstants                │
│    └─ Replay::new(replay_file, resource_loader)                     │
├──────────────────────────────────────────────────────────────────┤
│  B. Replay::parse() (wows-toolkit, 线程内)                          │
│    └─ 校验版本                                                        │
│    └─ [单回放] BattleWorld::new → 逐包 world.process()               │
│    └─ [合并]   MergedReplays::new → 循环 session.step()              │
│         └─ 内部: Parser(包帧) → PacketDecoder(语义) → BattleWorld    │
│    └─ world.finish() → world.into_report()                          │
├──────────────────────────────────────────────────────────────────┤
│  C. ECS 摄入 (wows-battle-world)                                    │
│  process(packet): PacketDecoder.decode → ingest::dispatch           │
│    → 更新 ECS resources / components                                │
├──────────────────────────────────────────────────────────────────┤
│  D. 战报装配 (wows-battle-world)                                     │
│  into_report(self): 读全部 ECS 资源 → BattleReport(独立拥有快照)     │
└──────────────────────────────────────────────────────────────────┘
```

**两种驱动模式**（区别只在于 B 段怎么喂包）：

| 模式 | 驱动方式 | 产出 | 使用方 |
|---|---|---|---|
| 批处理 (batch) | 一口气解析所有包，然后 `into_report()` 一次 | `BattleReport` | 战报 UI、PR 计算、shipbuilds 上报 |
| 流式 (stepped) | 每帧 `session.step()` 前进到 safe_clock，帧间读 world | 逐帧渲染数据 (DrawCommand) | minimap 渲染器、视频导出、时间线 |

两种模式共享同一套 `BattleWorld` + ingest 代码，只是调用的节奏不同。

---

## 2. 应用层入口 (wows-toolkit)

### 2.1 加载请求

`crates/wows-toolkit/src/data/wows_data.rs`:

- `ReplayLoadingRequest` 描述一次加载：输入可以是已构造的 `Replay` 或文件路径（`ReplayInput::Built` / `ReplayInput::Path`），来源标注 `ReplaySource`（文件列表/拖拽/……）。
- `load()` (wows_data.rs:613) 把实际工作放到**后台线程**（`spawn_logged("load-replay", ...)`），UI 不阻塞：
  1. 若是路径输入，先 `build_replay_from_path(&deps, path)` 构造 `Replay`；
  2. 解析 `clientVersionFromExe` 得到 `Version`，用 `deps.wows_data_map.resolve(&replay_version)` 找版本匹配的游戏数据；找不到则返回 `ToolkitError::ReplayBuildUnavailable`（提示安装对应版本客户端）；
  3. 把版本匹配的 `GameMetadataProvider`（`ResourceLoader`）与 `GameConstants` 写回 `Replay`（可能在启动时用别的版本构造过）；
  4. 调用 `replay.read().parse(game_version)`；
  5. 成功后写回 `replay.battle_report = Some(report)` 并 `build_ui_report(&deps)`（wows_data.rs:690-693）；
  6. 通过 channel 把 `BackgroundTaskCompletion::ReplayLoaded` 发回 UI 线程。

### 2.2 从文件构造 Replay

`build_replay_from_path` (wows_data.rs:706):

```
ReplayFile::from_file(&path)               // Layer 0，见 §3
Version::from_client_exe(&meta.clientVersionFromExe)
wows_data_map.resolve(&version)            // 失败 → ReplayBuildUnavailable
  ├─ data.game_metadata  → GameMetadataProvider (Arc)
  └─ data.game_constants → GameConstants (Arc)
Replay::new(replay_file, game_metadata)     // replay_parser/mod.rs:2937
replay.game_constants = Some(game_constants)
replay.source_path = Some(path)
```

`Replay` 是应用层对一份回放的所有状态容器（replay_parser/mod.rs:2894）：

| 字段 | 说明 |
|---|---|
| `replay_file: ReplayFile` | 主视角的元数据 + 包字节流 |
| `alt_replays: Vec<ReplayFile>` | 同场次其他玩家的视角（可空），非空走合并路径 |
| `resource_loader: Arc<GameMetadataProvider>` | 游戏资源查询器（ship params、本地化名、entity specs） |
| `game_constants: Option<Arc<GameConstants>>` | 战斗/通用/舰船常量（版本匹配） |
| `battle_report: Option<BattleReport>` | 解析完成后填充 |
| `ui_report: Option<UiReport>` | 从 BattleReport 派生的 UI 视图模型 |

---

## 3. ReplayFile 构造 (Layer 0)

`crates/wows-replays/src/wowsreplay.rs`，完整文件格式见 `replay-parser-java-port.md` §2-3。这里只列与调用链相关的要点：

- `ReplayFile` (wowsreplay.rs:127) 就两个字段：`meta: ReplayMeta`（已解析的元数据 JSON）和 `packet_data: Vec<u8>`（**已解密已解压**的包字节流）。
- `from_bytes` (wowsreplay.rs:147) 是无文件系统依赖的构造入口（wasm/嵌入式用）：
  1. 解析头：`magic`、`block_count`、`meta_len + meta JSON`、`(block_count-1)` 个 extra block、`decompressed_size + compressed_size`；
  2. 剩余字节是 `encrypted_zlib_data`：先用固定 16 字节 key 做 **Blowfish-CBC 解密**（IV 全零），再 **zlib 解压**，得到 `packet_data`。
     - **Java 注**：解压有 **32MB 上限**（`ReplayFile.MAX_PACKET_DATA_BYTES`）；`decompressed_size` 仅作初始缓冲提示、不可信，超过上限抛 `DataFormatException`（2026-12-24，见 implementation-status §2.1）。
- `from_file` (wowsreplay.rs:176) 是 `from_bytes` 的文件包装。
- `ReplayMeta` (wowsreplay.rs:35)：旧版本缺失的字段用 `Option` + `#[serde(default)]` 容错。`parse()` 会用到的关键字段：`clientVersionFromExe`、`mapName`、`scenario`、`gameType`、`matchGroup`、`duration`、`vehicles`、`playerName`。

Java 等价：`ReplayFile.fromFile(Path)` 返回 `(ReplayMeta, byte[] packetData)`。

---

## 4. 版本匹配与游戏数据准备

一切解析都依赖「版本匹配的游戏数据」：

```
Version::from_client_exe("12,6,0,8854215")   // wowsunpack::data::Version
```

`Version` 有 `build` 字段（`version_parts[3]`，如 `8854215`），是跨版本兼容的判据。游戏数据按 build 组织（`wows_data_map: Map<build, Arc<RwLock<WowsData>>>`），每个 `WowsData` 提供：

| 数据 | 在管线中的作用 |
|---|---|
| `GameMetadataProvider`（`ResourceLoader`） | `game_param_by_id(shipId)`、`localized_name_from_id("IDS_...")`、`entity_specs()`（实体 schema） |
| `GameConstants` | `battle()` / `common()` / `ships()`，供 `PacketDecoder` 和 `BattleType` 解析 |

**关键**：同一个 `GameMetadataProvider` 和 `GameConstants` 同时被两处使用——`Replay::parse` 里的 `BattleWorld::new` 和 `wows_replays::packet2::Parser` 的构造（`resource_loader.entity_specs()`）。Java 端对应 `ResourceLoader` + `GameConstants` 两个注入对象。

---

## 5. Replay::parse 主入口

`crates/wows-toolkit/src/ui/replay_parser/mod.rs:3015`：

```rust
pub fn parse(&self, expected_build: &str) -> Result<BattleReport, Report>
```

### 5.1 版本门禁

`clientVersionFromExe` 按 `,` 拆 4 段，第 4 段（build）必须等于 `expected_build`，否则返回 `ToolkitError::ReplayVersionMismatch`。这是应用层防止用错版本游戏数据的最后防线。

> **Java 端口差异**：分服（如国服）的 build 号与其他服务器不一致，Java 端
> `ReplayDumper.verifyVersion` 只按 `major.minor` 判定匹配，**忽略末尾 build**；
> `GameDataCache` 的语言缓存比较同理（`Version.isAtLeast` 忽略 build）。
>
> **patch 号差异**（分服补丁进度领先，如回放 15.8.1 而本地数据只有 15.8.0）：
> `GameDataCache.resolveGameDataDir` 先精确匹配 `major.minor.patch`（同版本取 build 最高），
> 未命中时回退到同 `major.minor` 的最近 patch（同样取 build 最高），`verifyVersion` 对
> 该情形只打 WARN 不拒绝。

### 5.2 单回放快速路径 (alt_replays 为空)

replay_parser/mod.rs:3033-3051：

```rust
let mut world = BattleWorld::new(&self.replay_file.meta, self.resource_loader.as_ref(), self.game_constants.as_deref());
let mut p = wows_replays::packet2::Parser::with_version(self.resource_loader.entity_specs(), replay_version);
let mut remaining = self.replay_file.packet_data.as_slice();
while !remaining.is_empty() {
    match p.parse_packet(&mut remaining) {
        Ok(packet) => world.process(&packet),   // Analyzer::process
        Err(e) => { debug!("Packet parse error: {:?}", e); break; }
    }
}
world.finish();
return Ok(world.into_report());
```

要点：
- 包解析出错**不中止**整个解析，打日志后 break（坏包之后的包丢弃）。
- `world.process` 内部会再解码一次（见 §7），所以这一层只需要帧级 `Parser`，不需要显式 `PacketDecoder`。

### 5.3 多视角合并路径 (alt_replays 非空)

replay_parser/mod.rs:3059-3070：

```rust
let mut session = MergedReplays::new(
    self.resource_loader.entity_specs(),
    self.resource_loader.as_ref(),
    game_constants,
    replay_version,
    &self.replay_file,
    &self.alt_replays,
).map_err(...)?;
while session.step().map_err(...)?.is_some() {}   // 喂到全部流耗尽
session.finish();
Ok(session.into_world().into_report())
```

细节见 §10。

---

## 6. 包帧解析与语义解码 (Layer 1-2)

这两层在 `wows-replays`，完整文档见 `replay-parser-java-port.md` §4-8。调用链中只有两个入口：

### 6.1 帧级 Parser

```rust
Parser::with_version(specs: &[EntitySpec], version: Version)   // packet2.rs:741
p.parse_packet(&mut remaining: &mut &[u8]) -> PResult<Packet>  // packet2.rs:1382
```

- 按帧头把字节流切成一串 `Packet`，每个带 `payload: PacketType`（Position / EntityProperty / PropertyUpdate / EntityMethod / EntityCreate / CellPlayerCreate / BasePlayerCreate / EntityEnter / EntityLeave / ...）和 `clock: GameClock`。
- `EntitySpec` 来自 `ResourceLoader::entity_specs()`，描述每个实体类的属性/方法 schema，用于 `EntityMethod`/`EntityProperty` 的参数解码。**版本不同 schema 不同**，所以用匹配版本的 provider。

### 6.2 语义解码 PacketDecoder

`wows-replays/src/analyzer/decoder/`。在 `BattleWorld::process` 内部按包构造并调用（见 §7），把 `PacketType` 变成 `DecodedPacketPayload` 枚举（`Chat`、`Position`、`DamageStat`、`ShipDestroyed`、`OnArenaStateReceived`、`EntityCreate`、`BattleEnd`、`Consumable`、……）。解码依赖版本常量（`battle_constants` / `common_constants` / `ships_constants`）。

---

## 7. BattleWorld 与 ECS 摄入 (Layer 3)

`crates/wows-battle-world`，ECS 基于 `bevy_ecs`。Java 端等价物是一个「实体状态管理器」（`EntityManager`），见 §12。

### 7.1 构造 BattleWorld::new (world.rs:58)

```rust
pub fn new(meta: &ReplayMeta, resources: &G, constants: Option<&GameConstants>) -> Self
```

做的事：
1. `World::new()`；
2. `insert_empty_resources(&mut world)` (world.rs:214)：注册全部 23 个资源（`Clock`、`MetadataPlayers`、`MatchState`、`TeamScores`、`ScoringRules`、`CapturedBuffs`、`ChatLog`、`KillLog`、`DamageLedger`、`ShotHitLog`、`ActiveShotOrder`、`ActiveTorpedoOrder`、`SelfStats`、`CapturePointOrder`、`WeatherZoneOrder`、`InteractiveZoneIndex`、`PendingDropParams`、`EntityIndex`、`PlaneIndex`、`WardIndex`、`DeadShips`、`PlayerIndex`、`ReplayVehicles`），全部默认状态；
3. `seed_metadata_players` (world.rs:244)：遍历 `meta.vehicles`，用 `resources.game_param_by_id(shipId)` 解析每艘船的参数，构造 `MetadataPlayers`；解析不到 shipId 的战舰跳过并 `warn!`；
4. `ReplayVehicles` 填充 `meta.vehicles.clone()`。

### 7.2 Analyzer::process (world.rs:265)

实现 `wows_replays::analyzer::Analyzer` trait（analyzer.rs:1：`process(&mut self, packet)` + `finish(&mut self)`）：

```rust
fn process(&mut self, packet: &Packet) {
    // 1. 推进时钟
    if packet.clock.seconds() > 0.0 || self.world.resource::<Clock>().0.seconds() == 0.0 {
        self.world.resource_mut::<Clock>().0 = packet.clock;
    }
    // 2. 可选：清空逐帧命中日志（shot tracking 开启时）
    // 3. 选常量：self.constants 或 DEFAULT_GAME_CONSTANTS 兜底
    // 4. 构造 PacketDecoder（版本 + 三类常量）
    // 5. decoded = decoder.decode(packet)
    // 6. ingest::dispatch(decoded.payload, &mut world, resources, constants, version, &options, clock)
}
```

### 7.3 ingest::dispatch (ingest/mod.rs:28)

把 `DecodedPacketPayload` 每个变体路由到对应 handler（**所有变体都有显式 arm，新增变体是编译错误**）：

| 解码负载 | Handler | 效果 |
|---|---|---|
| `Chat` | `chat::handle_chat_message` | 追加 `ChatLog` |
| `VoiceLine` | 忽略 | |
| `Ribbon` | `combat::handle_ribbon` | 缎带统计 |
| `Position` | `positions::handle_position` | 更新 `Transform3d` 组件 |
| `PlayerOrientation` | `positions::handle_player_orientation` | 朝向 |
| `DamageStat` | `combat::handle_damage_stat` | 服务端权威伤害 → `SelfStats` |
| `ShipDestroyed` | `combat::handle_ship_destroyed` | → `KillLog`、`DeadShips` |
| `EntityMethod` | 忽略 | （帧级语义已由解码器展开） |
| `EntityProperty` | `vehicles` + `zones` + `match_state` | 战舰属性 / 区域 / 比赛级属性（含 `battleStage`） |
| `BasePlayerCreate` / `CellPlayerCreate` | `vehicles::apply_player_create_props` | 战舰初始 props |
| `EntityEnter` | 忽略 | |
| `EntityLeave` | `entities::handle_entity_leave` | 烟雾/区域实体销毁（战舰常驻） |
| `EntityCreate` | `entities::handle_entity_create` | 建实体，写 `GameId`/`Vehicle`/`VehicleState`/`Captain`/`BuildingState` |
| `OnArenaStateReceived` | `match_state` + `entities::seed_vehicles_from_arena_state` | arena id + 按名单播种玩家/战舰 |
| `OnGameRoomStateChanged` | `match_state` | 玩家 state |
| `NewPlayerSpawnedInBattle` | `entities::seed_spawned_players` | 迟到玩家 |
| `CheckPing` | 忽略 | |
| `DamageReceived` | `combat::handle_damage_received` | 可见目标的伤害 → `DamageLedger` |
| `MinimapUpdate` | `positions::handle_minimap_updates` | 视野信息（合并时按源队伍标记） |
| `PropertyUpdate` | `zones::handle_property_update` | 区域状态 |
| `BattleEnd` | `match_state::handle_battle_end` | 胜负、`finish_type`、`match_finished=true` |
| `Consumable` | `consumables::handle_consumable` | 消耗品激活 → `ActiveConsumable` |

### 7.4 关键资源与组件（报告装配的输入）

报告装配（§9）直接读以下 ECS 状态，Java 端需要**至少**累积等价结构：

| ECS 资源/组件 | 报告用途 |
|---|---|
| `DamageLedger` (aggressor → 事件列表) | 每名非自我玩家的总伤害 |
| `SelfStats.damage_stats` | 自我玩家按武器分项伤害 |
| `KillLog` (kill records) | frags / 死亡信息 |
| `MatchState` | 胜负、时钟、`battle_results` JSON |
| `PlayerIndex` (entity → `Rc<Player>`) | 玩家列表 |
| `ChatLog` | 聊天记录 |
| `TeamScores` / `CapturedBuffs` / `CapturePointOrder` / `WeatherZoneOrder` | 比分、Buff、占领点、天气 |
| `EntityIndex` (game id → ECS entity) | 战舰实体查找 |
| `VehicleState` + `Captain` + `GameId` 组件 | 每名玩家的 `VehicleEntity` |
| `BuildingState` + `GameId` 组件 | 建筑重建 |

---

## 8. BattleWorld::finish

world.rs:304-306，目前是**空实现**：

```rust
fn finish(&mut self) {
    // Finalization (report assembly, derived state) lands in a later task.
}

```

调用链里 `finish()` 依然会在 `into_report()` 之前被调用，Java 端同样保留这个钩子位置（后续终态派生逻辑会落在这里）。

---

## 9. into_report 战报装配 (Layer 4)

`crates/wows-battle-world/src/report.rs:208`：

```rust
pub fn into_report(mut self) -> BattleReport   // 消费式：self 被拿走，World 随后 drop
```

**完整算法、字段映射、边界情况见 `docs/replay-parser-battle-report.md`**（该文档即以此函数为基准实现）。这里只强调调用链相关的语义：

- **一次性消费**：`into_report(self)` 拿所有权，装配完后 World 不可再用。Java 等价为 `BattleReport build(EntityManager em, ReplayMeta meta)`，或 `build()` 后清空 `em`。
- **独立拥有**：输出 `BattleReport` 完全自包含（所有数据 clone），World 销毁后仍有效，可在后台线程持有、跨线程发送。
- **值类型复用**：`BattleReport` 里的 `Player`/`VehicleEntity`/`DeathInfo` 等类型来自 `wows_replays::analyzer::battle_controller`，与原始 `BattleController::into_report` 输出**字段集完全一致**，消费方无感知。
- 出错场景：pre-0.9 回放没有 roster RPC，找不到 Self 玩家时**直接 panic**（report.rs:293），不要用默认值掩盖。Java 端对应抛异常并给出明确信息。

---

## 10. MergedReplays 多视角合并

`crates/wows-battle-world/src/merged.rs`。把主视角 + 任意数量同场次 alt 视角合并进**同一个** `BattleWorld`：主视角拥有广播型状态（聊天、击杀、比分、战斗阶段等），alt 视角只贡献"其他玩家战舰"的更新，让合并视图穿透战争迷雾但**不改变全局输出**。

### 10.1 构造 MergedReplays::new (merged.rs:80)

```
输入: specs, game_params(G), game_constants, version, primary, merges
步骤:
 1. 逐个校验 merges 的 clientVersionFromExe == primary 的，否则 VersionMismatch 错误；
 2. 每个回放一个 Parser::with_version + 各自 packet_data 切片；
 3. scan_self_team(specs, constants, version, r)  → 每个回放录制玩家的队伍
      （解码第一个 onArenaStateReceived，按 playerName 匹配）
 4. scan_last_clock(...)  → 每个回放最后一包的时钟，取 max = total_duration
 5. scan_battle_start_clock(...)  → 从主视角找第一个 battleStage==Waiting 的时钟
      （战斗阶段切换是广播，由主视角决定，merged.rs:114-118）
 6. BattleWorld::new(&primary.meta, game_params, Some(game_constants))
```

### 10.2 驱动 step (merged.rs:200)

每次调用喂**一个包**，从"时钟最落后"的回放取（保证合并视图的一致性）：

```rust
pub fn step(&mut self) -> Result<Option<GameClock>, MergeError>
// 返回:
//   Ok(Some(safe_clock)) 处理了一个包后的安全时钟
//   Ok(None)              所有流已耗尽 (is_done)
//   Err                   PacketParse / ArenaIdMismatch
```

内部流程：
1. 选最落后的未完成回放；流空则标记 finished 并递归；
2. `parse_packet` 解析下一个包（出错 → `MergeError::PacketParse`）；
3. 多回放时 `world.set_source_team(self.self_teams[idx])`，给 MinimapUpdate 打来源标记；
4. 过滤：主视角（idx==0）的包全喂；alt 的包只有 `forward_secondary_packet` 放行才喂（见下）；
5. 第二遍低成本抓 arena id（绕过世界路由，因为过滤会把 alt 的 `onArenaStateReceived` 丢掉）；
6. 所有回放的 arena id 齐了就做 `ArenaIdMismatch` 校验；
7. 返回 `safe_clock` = 所有未完成回放 last_clock 的**最小值**。

### 10.3 forward_secondary_packet 过滤 (merged.rs:376)

alt 视角的包**只转发**这两类：

| 包类型 | 转发条件 |
|---|---|
| `Position` | entity 已在 EntityIndex 且带 `Vehicle` 标记组件（`is_known_vehicle`） |
| `EntityProperty` / `PropertyUpdate` | 同上 |
| `EntityMethod` | 方法名在跨视角白名单（merged.rs:397）：`receiveArtilleryShots`、`receiveTorpedoes`、`receiveTorpedoDirection`、minimap 飞行中队系列、`receive_wardAdded/Removed`、`updateMinimapVisionInfo`、`consumableUsed`、`onConsumableUsed`、`syncGun`、`setAmmoForWeapon`、`syncShipCracks`、`receiveDamagesOnShip`、`receiveShotKills` |
| 其余（生命周期、录制玩家设置、主视角视图、全场一次性事件、服务器时序） | 丢弃，主视角拥有 |

### 10.4 收尾

```rust
session.finish();                    // → self.world.finish()（当前空）
session.into_world().into_report();  // → BattleWorld::into_report()
```

### 10.5 合并专用的离线函数（渲染器 lookahead 用）

- `gather_damage_events` (merged.rs:439)：对每个回放各自跑一个 `BattleWorld`，把 `receiveDamagesOnShip` 事件按 (aggressor, victim, clock) 去重后并集。理由：伤害事件只在"能看到受害者的视角"触发，单靠合并世界会漏掉所有人不可见的伤害。
- `gather_replay_facts` (merged.rs:520)：绕过 `BattleWorld` 直接逐包扫所有回放，从 `EntityCreate`/`CellPlayerCreate`/`BasePlayerCreate`/`EntityProperty`/`onArenaStateReceived` 收集每艘车的 `VehicleFacts`（max_health、ship_config、crew）。用于渲染第一帧就能显示所有玩家的满血/消耗品。
- `capture_vehicle_facts` (merged.rs:482)：从一个已处理完的 world 快照 `VehicleFacts`。

---

## 11. BattleReport 消费方

产出 `BattleReport` 后，各消费方各取所需：

| 消费方 | 读取内容 | 位置 |
|---|---|---|
| 战报 UI (`UiReport`) | players、damage、frags、结果、PR 计算 | `build_ui_report` (replay_parser/mod.rs:3073)，`personal_rating` |
| 个人评级 | `ShipBattleStats`（damage/wins/frags） | replay_parser/mod.rs:3106 |
| shipbuilds 上报（debug feature） | 每名玩家 `Player`（含 `vehicle_entity`） | wows_data.rs:671 |
| minimap 渲染器 | **不产报告**，流式驱动 `BattleWorld`/`MergedReplays` 逐帧出 DrawCommand | renderer/playback.rs、renderer/video_export.rs |
| 时间线 / 占点布局 | 独立构造 `BattleWorld` 驱动 | renderer/timeline.rs、data/cap_layout.rs |
| CLI (`replay-dumper`、`replayshark`) | 直接 `BattleWorld::new` + process + `into_report()`，或逐帧 dump | replay-dumper/pipeline.rs、replayshark/main.rs |
| replay-insights | 通过 `seed_consumable_inventories` 注入消耗品库存后驱动 | wows-replay-insights/build/seed.rs |

> 注意：渲染器/时间线这类**非报告**消费方并不调用 `into_report`，它们复用 `BattleWorld` 的 `process` + 读侧查询（`world.vehicle_props_all()`、`positions()` 等，`read.rs`），所以 `into_report` 只是众多终局用法之一。

---

## 12. Java 实现建议

### 12.1 类结构映射

| Rust | Java 等价 |
|---|---|
| `ReplayFile` (wowsreplay.rs) | `ReplayFile { ReplayMeta meta; byte[] packetData; }` |
| `ReplayMeta` | `ReplayMeta` POJO（Option 字段 → `Optional` 或可空） |
| `Version::from_client_exe` | `Version.fromClientExe(String)` |
| `ResourceLoader` (`GameMetadataProvider`) | `ResourceLoader`（`gameParamByShipId`、`localizedName`、`entitySpecs`） |
| `GameConstants` | `GameConstants`（battle/common/ships） |
| `Replay` (replay_parser/mod.rs) | `Replay { ReplayFile primary; List<ReplayFile> alts; ResourceLoader loader; BattleReport report; }` |
| `Parser` (packet2.rs) | `PacketParser { parsePacket(ByteBuffer) -> Packet }` |
| `Packet` | `Packet { PacketType payload; GameClock clock; }` |
| `PacketDecoder` | `PacketDecoder { DecodedPayload decode(Packet) }` |
| `BattleWorld` | `EntityManager`（`Map<EntityId, EntityState>` + `MatchState` + 各统计容器，见 battle-report 文档 §6.1） |
| `MergedReplays` | `MergedSession`（多流时间对齐驱动器） |
| `BattleReport` | `BattleReport` POJO（只读 getter，见 battle-report 文档 §3） |

### 12.2 批处理模式（产出战报）Java 伪代码

```java
BattleReport parse(Replay replay, String expectedBuild, ResourceLoader resources, GameConstants constants) {
    String[] parts = replay.primary.meta.clientVersionFromExe.split(",");
    if (!parts[3].equals(expectedBuild)) throw new ReplayVersionMismatch(...);

    Version version = Version.fromClientExe(replay.primary.meta.clientVersionFromExe);

    if (replay.alts.isEmpty()) {
        EntityManager em = new EntityManager(replay.primary.meta, resources, constants);
        PacketParser parser = new PacketParser(resources.entitySpecs(), version);
        ByteBuffer remaining = ByteBuffer.wrap(replay.primary.packetData);
        while (remaining.hasRemaining()) {
            try {
                Packet p = parser.parsePacket(remaining);
                em.process(p, version, constants);   // 等价 BattleWorld::process
            } catch (PacketParseException e) { break; }
        }
        em.finish();
        return em.intoReport();                       // 消费式：之后 em 不可用
    }

    // 合并路径
    MergedSession session = new MergedSession(resources.entitySpecs(), resources, constants,
                                              version, replay.primary, replay.alts); // 抛 MergeError
    while (session.step().isPresent()) {}
    session.finish();
    return session.intoWorld().intoReport();
}
```

`EntityManager.process` 内部：推进 clock → 构造/复用 PacketDecoder → 按 `DecodedPayload` switch 到各 handler（对应 Rust `ingest::dispatch` 的表，§7.3）。

### 12.3 流式模式（渲染）Java 伪代码

```java
MergedSession session = new MergedSession(specs, resources, constants, version, primary, alts);
while (!session.isDone()) {
    Optional<GameClock> safe = session.step();      // 每次前进到 safe_clock
    if (safe.isEmpty()) break;
    Frame frame = render(session.world());           // 帧间读世界状态
    publish(frame, safe.get());
}
```

要点：
- 帧只能画到 `safe_clock`（所有活跃流都已到达的时钟），保证各视角一致（merged.rs:185）；
- 多视角时 `setSourceTeam` 在 `step` 内部自动处理；
- 合并驱动 + 批处理驱动共享同一份 ingest 代码。

### 12.4 必须对齐的语义清单

1. **版本门禁**：build 不匹配直接拒绝，不要硬解。
2. **包解析错误宽容**：坏包 break 不崩溃（batch 路径），但合并路径的 parse 错误会抛 `MergeError::PacketParse`（行为不同！）。
3. **常量兜底**：无 `GameConstants` 时用 `DEFAULT_GAME_CONSTANTS`，而不是不喂常量。
4. **时钟推进**：`packet.clock > 0 || 当前 clock == 0` 才更新，保证开局前 clock=0 的包不倒退。
5. **战舰生命周期**：战舰/建筑全程常驻（死后仍可查询，另有 `DeadShips` 标记）；只有烟雾/区域在 EntityLeave 时销毁（world.rs:188-193）。
6. **alt 视角过滤**：只有已知战舰的状态更新 + 白名单 EntityMethod 才转发（merged.rs:376-417）。
7. **arena id 校验**：合并时所有回放必须同场次，否则 `ArenaIdMismatch`。
8. **Self 玩家缺失即失败**：pre-0.9 无 roster RPC，`into_report` 抛异常（battle-report 文档 §7.3）。
9. **伤害权威性**：自我玩家用服务端 `receiveDamageStat`（Enemy 类别合计），其他人用 `receiveDamagesOnShip` 折叠（battle-report 文档 §5.1）。
10. **可选值**：用 `Optional`/可空，禁止 `-1`/`0`/空串做哨兵。

---

## 13. 附录: 源码索引

| 内容 | Rust 源文件 |
|---|---|
| 加载请求 / 后台线程 / 写回 report | `crates/wows-toolkit/src/data/wows_data.rs` (load:613, build_replay_from_path:706, 写回:690-693) |
| Replay 状态容器与 parse 主入口 | `crates/wows-toolkit/src/ui/replay_parser/mod.rs` (Replay:2894, parse:3015, 单回放:3033, 合并:3059, build_ui_report:3073) |
| 文件头/解密/解压 | `crates/wows-replays/src/wowsreplay.rs` (ReplayMeta:35, ReplayFile:127, from_bytes:147, from_file:176) |
| 帧级 Parser | `crates/wows-replays/src/packet2.rs` (with_version:741, parse_packet:1382) |
| Analyzer trait | `crates/wows-replays/src/analyzer/analyzer.rs` |
| 语义解码 | `crates/wows-replays/src/analyzer/decoder/` |
| BattleWorld 入口 / new / process / finish | `crates/wows-battle-world/src/world.rs` (new:58, process:265, finish:304) |
| ingest 分发与 handler | `crates/wows-battle-world/src/ingest/mod.rs` (dispatch:28) |
| 读侧查询 | `crates/wows-battle-world/src/read.rs` |
| 战报装配 | `crates/wows-battle-world/src/report.rs` (into_report:208) |
| 多视角合并 | `crates/wows-battle-world/src/merged.rs` (new:80, step:200, forward:376, gather_damage_events:439, gather_replay_facts:520) |
| 值类型 (Player/VehicleEntity/DeathInfo) | `crates/wows-replays/src/analyzer/battle_controller/controller.rs` |
| 状态类型 (KillRecord/CapturePointState/...) | `crates/wows-replays/src/analyzer/battle_controller/state.rs` |
