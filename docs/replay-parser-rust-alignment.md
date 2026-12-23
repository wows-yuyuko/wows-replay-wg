# Java 实现与 Rust wows-toolkit 对标索引

> **目标受众**: 维护 Java 版 replay 解析器、需要对照 Rust 基准实现确认语义/字段出处、或做行为差异审计的开发者。
> **背景**: 本项目（Java）以 Rust [wows-toolkit](https://github.com/landaire/wows-toolkit) 为基准实现移植。
> **约定**: 源码注释中**不再内嵌**「对标 Rust xxx」这类声明；所有对标关系统一收录于本文档。
> **本地参考仓库**: `C:\Users\uuz\Documents\GitHub\wows-toolkit`（crates: `wows-replays`、`wows-battle-world`、`wowsunpack`、`wows-core`、`replay-dumper`）。
> **配套文档**: 完整移植参考见 `docs/replay-parser-java-port.md`；Java 输出结构见 `docs/replay-dumper-output-structure.md`。

---

## 1. 模块/包级映射

| Java 模块 | Rust crate / 模块 | 说明 |
|---|---|---|
| `wows-replay-wg-core` | `wows-replays` + `wowsunpack` | 文件 I/O、解密解压、包帧、类型系统、实体规范、语义解码 |
| `wows-replay-wg-ingest` | `wows-battle-world` + `wows-replays::analyzer` | ECS 摄入、战斗世界、战报装配 |
| `wows-replay-wg-dumper` | `replay-dumper` crate | 单一 JSON 输出、minimap 时间线 |
| `wows-replay-wg-merge` | `replay-dumper::merged` / `MergedReplays` | 多视角合并 |
| `wows-replay-wg-main` | `replay-dumper::main` | CLI 入口 |
| `wows-replay-wg-ship` | `wowsunpack::data::ship_config` 等 | 船配置解析/名称解析（独立模块） |

---

## 2. 核心类型对标（Java ↔ Rust）

### 2.1 core 层

| Java | Rust | 出处 |
|---|---|---|
| `core.ReplayFile` | `ReplayFile` | `wows-replays/src/wowsreplay.rs` |
| `core.ReplayMeta` / `VehicleInfoMeta` | `ReplayMeta` struct | 同文件 |
| `core.packet.Parser` | packet framing | `wows-replays/src/packet2.rs` |
| `core.packet.Packet` | `Packet<'replay, 'argtype>` | 同文件 |
| `core.packet.RawPacketIterator` | 包流迭代 | 同文件 |
| `core.decode.PacketDecoder` | `PacketDecoder` | `wows-replays/src/analyzer/decoder/` |
| `core.decode.DecodedPayload` | `DecodedPacketPayload` | 同目录 |
| `core.decode.PlayerStateData` | `PlayerStateData` | 同目录（字段索引来自 constants.json `NUM_MEMBER_MAP`） |
| `core.types.ArgType` | `ArgType` / `PrimitiveType` | `wowsunpack/src/rpc/typedefs.rs` |
| `core.types.ArgValue` | `ArgValue` | 同文件 |
| `core.spec.SpecLoader` | `entitydefs` + `typedefs` 加载 | `wowsunpack/src/rpc/` |
| `core.spec.Property` / `Method` / `PropertyFlags` | `entitydefs::Property` / `Method` / `Flags` | `wowsunpack/src/rpc/entitydefs.rs` |
| `core.data.ShipConfig` | `ShipConfig` | `wowsunpack/src/data/ship_config.rs` |
| `core.data.CommanderSkills` | `CrewModifiersCompactParams.learnedSkills` 的 `Skills` | 客户端 CrewModifiers |
| `core.data.BattleResultsResolver` | `resolve_battle_results` | `wowsunpack/src/battle_results.rs` |
| `core.constant.GameConstants` | `GameConstants` | `wows-replays` |
| `core.model.Version` | `wows_core::version::Version` | `wows-core` |
| `core.model.Vec2` / `WeaponType` / `WeaponLockType` / `Recognized` | `wowsunpack::game_types::*` | `wowsunpack/src/game_types.rs` |
| `core.pickle.PickleReader` | `pickled` crate | 名册/聊天等 pickle 解码（Rust 用完整 `pickled`，Java 为手写子集） |
| `core.ReplayVersionMismatchException` | 版本门禁 | replay-dumper `verify_version` |
| `core.packet.NestedUpdate` | `nested_property_path::PropertyNesting` / `UpdateAction` | `wows-replays/src/analyzer/decoder/nested_property_path.rs` |

### 2.2 ingest 层（report 包 ↔ `report.rs` §3/§5）

| Java | Rust | 出处 |
|---|---|---|
| `ingest.BattleWorld` | `BattleWorld` | `wows-battle-world` / `wows-replays` ingest dispatch |
| `ingest.report.BattleReport` | `BattleReport` | `report.rs`（`BattleWorld::into_report()` 输出） |
| `ingest.report.BattleReportBuilder` | `BattleWorld::into_report()` | 同上 |
| `ingest.report.Player` | `Player` | `report.rs` §3 |
| `ingest.report.VehicleEntity` | `VehicleEntity` | `report.rs` §5.3 |
| `ingest.report.DeathInfo` | `DeathInfo` | `report.rs` §5.2 |
| `ingest.report.DamageStatEntry` / `DamageStatCategory` | `DamageStatEntry` / `DamageStatCategory` | `report.rs` §5.1 |
| `ingest.report.CapturePointState` | `CapturePointOrder` | `report.rs` §2.1 |
| `ingest.report.CapturedBuff` / `BuffZoneState` / `BuildingEntity` / `LocalWeatherZone` | 同名类型 | `report.rs` §3/§5.6 |
| `ingest.report.TeamScore` / `GameMessage` | `TeamScore` / `GameMessage` | `report.rs` §3/§2.1 |
| `ingest.report.BattleType` / `FinishType` / `MatchResult` | `BattleType` / `FinishType` / `BattleResult` | `game_types.rs` / `battle.xml` / `report.rs` §5.4 |
| `ingest.mapped.ReplayMapper` | `ReplayMapper` | `wows-replays/src/analyzer/battle_controller/merged.rs` |
| `ingest.BattleSnapshot` / `CapturedBuff` / `ActiveConsumable` | `BattleSnapshot` / `CapturedBuff` / `ActiveConsumable` | `report.rs` §3 |
| `ingest.merge.MergedSession` | `MergedReplays` | `merged.rs` §10 |

### 2.3 dumper 层

| Java | Rust | 出处 |
|---|---|---|
| `dumper.ReplayDumper` | `replay-dumper` crate Single 模式 | `crates/replay-dumper/src/pipeline.rs` |
| `ReplayDumper.Options` | `ParseOptions` | 同文件 |
| `ReplayDumper.buildPlayers` | `pipeline::player_json` | 同文件 |
| `ReplayDumper.buildInitialState` | `player_json` 的 initial_state 段 | 同文件 |
| `ReplayDumper.buildGameEvents` | `pipeline.rs` game_events | 同文件 |
| `ReplayDumper.compressMinimapField` | `compress_minimap_field` | 同文件 |
| `dumper.minimap.MinimapExtractor` | `replay-dumper::position::extract_minimap_data` | `crates/replay-dumper/src/position.rs` |
| `dumper.minimap.MinimapOutput` | `replay-dumper::position::MinimapOutput` | 同文件 |
| `ReplayDumper.resolveGameDataDir` / 版本门禁 | `verify_version` | `pipeline.rs` |
| `DumperMain` | `replay-dumper::main` | `crates/replay-dumper/src/main.rs` |

---

## 3. 行为/方法级对标

| Java 行为 | Rust 对标 | 备注 |
|---|---|---|
| `buildVehicleEntity` 实体流 shipConfig 缺失时回退名册 `shipConfigDump` | `wows-battle-world` `arena_state_to_args` → `parse_ship_config` | 名册 dump 与实体流 dump 同格式，直接可解析；舰长技能仍只来自实体创建包 |
| `resolveVehicleEid`（`vehicleToOwner` 反查，复用 Avatar id 即自身） | `build_vehicle_entity` 的 owner 反查 | `report.rs` §5.3 |
| `resolve_battle_results` 位置数组 → 具名对象 | `resolve_battle_results` | 需 constants.json 位置表 |
| `report_game_mode`：直接取 `meta.scenario` | `report_game_mode` | **差异**：Rust 用 `IDS_SCENARIO_*` 查 gettext 本地化；Java 无 global.mo 时原样输出 |
| `game_mode` 兜底（null → 空实现） | `GameConstantsProvider::empty` | `§12.4.3` |
| `space_size` 解析 | `position::parse_space_settings` | `replay-dumper/src/position.rs` |
| minimap 可见性 = 非哨兵 && 非一次性 ping | `MinimapUpdate::is_minimap_ping` / `positions.rs:82` | 水听一次性 ping 不当作持续探测 |
| 烟雾 `points` 属性更新 | `apply_smoke_points_update` | `zones.rs:498` |
| 军备竞赛掉落/拾取 | `zones.rs` drop/picked | `state.drop.data` / `state.drop.picked` |
| 在飞鱼雷命中即移除 | `remove_matching_torpedo` | |
| `selfDamageStats` 累积 | `SelfStats.damage_stats` | |
| 击杀记录用原始实体 id | `KillRecord` | 不再经 `vehicleToOwner` 翻译 |
| nested property path 解码（位流 + 类型化叶子） | `nested_property_path.rs`：`get_nested_prop_path_helper`、`nested_update_command`、`read_aligned_scalar`、`BitReader`、`slice_insert` | `update` = 位流路径 + 叶子值解码 |
| 版本门禁（大版本 major.minor.patch 匹配，忽略 build） | `ReplayVersionMismatchException` | 国服 build 号不一致 |

---

## 4. 已知行为差异（审计备忘）

1. **`vehicle` 节点**: Java 端 `players[].vehicle` 在玩家只有名册、无实体流时,通过名册 `shipConfigDump` 回退输出装配（与 Rust `arena_state_to_args` 一致）;实体流缺失的玩家天然没有 `commander_skills`/舰长信息（两端一致）。
2. **`game_mode` 本地化**: Rust 对 `IDS_SCENARIO_*` 做 gettext 翻译,Java 直接输出 `meta.scenario` 原值（无 global.mo 时）。
3. **`ShipConfig.exp`**: Rust 参考实现漏读该字段,Java 保留（isOwned 与 last_boarded_crew 之间）。
4. **`visibility_changed_at`**: Java 恒为 0.0（`report.rs` §5.3 注释），非数据信号。
5. **minimap `winning_team`**: 顶层不输出（对标 Rust），`finish_type` 等来自 `BattleReport`。
6. **pickle 解码**: Rust 使用完整 `pickled` crate,Java 为手写子集（`PickleReader`）;已补齐 `s`(SETITEM)、`U` 字节保真(ISO-8859-1)等关键 opcode。
7. **多视角合并**: Java `ReplayMerger` 对标 `merged.rs`,其中"空装配用其他视角 ship_config 回填"逻辑在 Rust 端存在（`merged.rs:156`）。
