# wows-replay-wg 审计与修复摘要

> 对项目进行多次代码审计（对照 `docs/replay-parser-java-port.md` 与 Rust 参考实现
> `wowsunpack 0.39` / `wows_replays 0.40`），并以 15.6.0 真实回放验证。
> 本文记录：代码结构、已解决 Bug、遗留问题与验证方式。
> 本地参考仓库：Rust 参考实现在本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`。

## 1. 代码结构（4 层 / 3 模块）

```
wows-replay-wg-core    Layer 0-1: ReplayFile(解密/解压) → Parser(包帧+类型解码)
                       ├── packet/   包结构与 Parser（spec 驱动解码）
                       ├── spec/     EntitySpec / SpecLoader / EntityRegistry / GameDataCache
                       ├── types/    ArgType / ArgValue（类型系统）
                       ├── model/    EntityId / AccountId / Vec3 / Version 等
                       └── spi/      EntitySpecProvider / GameConstantsProvider / DefFileLoader
wows-replay-wg-decode  Layer 2: PacketDecoder / PropertyDecoder / PlayerStateData / PickleReader
wows-replay-wg-ingest  Layer 3: BattleWorld(ECS) / ReplayAnalyzer / BattleReport
wows-dumper           Layer 3+: 对标 Rust replay-dumper 的 JSON 导出管线 + CLI + minimap

依赖链: core ← decode ← ingest ← dumper
技术栈: JDK 25（record/密封类/模式匹配/switch 表达式）、Jackson 3、BouncyCastle、java.util.zip（zlib 解压，原 jlibdeflate 已替换）
```

## 2. 已解决 Bug

### 2.1 文档与实际格式不符（代码正确，已修正文档 §3/§4.2/§4.3）

| 文档条目 | 原描述 | 实测结论 |
|---|---|---|
| §3 CBC 链式 | 用前一个密文块 XOR | 用**前一个明文块**（`P[i]=D(C[i])⊕P[i-1]`），已用 15.6.0 回放验证 |
| §4.2 包类型表 | 0x00=Version 等 | 0x00=BasePlayerCreate、0x0A=Position、0x08=EntityMethod…（已更新） |
| §4.3 Position | 53 字节 / is_on_ground=u32 | 45 字节 / is_on_ground=u8 |
| §4.3 Map | blob 可变长度 | blob 固定 128 字节 |

### 2.2 类型系统与排序（对照 Rust 参考）

1. **`ArgType.Array` 缺 `fixedSize`** —— 固定长度数组（如 `ARRAY<of>FLOAT32</of><size>4</size>`）线路上无计数字节，原实现会多读一个 count 字节。
2. **变长数组 / 可空类型 `sortSize` 应为 INFINITY** —— 原实现返回元素尺寸，导致方法/属性索引错位（曾使 66,212 个 EntityMethod 中 17,760 个解码失败）。
3. **`FixedDict.sortSize` 需按 INFINITY 饱和** —— 任一字段为 INFINITY 则整体为 INFINITY（对标 Rust `fold`）。此前简单求和会算出 >65535 的值，把 `crewModifiersCompactParams`/`privateBattleLogicState` 排到错误索引，造成 EntityCreate 尾段与 50 个属性包解析失败。
4. **`USER_TYPE` 带内部 `<Type>` 按裸内部类型传输** —— 如 `FLAT_VECTOR`→VECTOR2、`NULLABLE_FLOAT`→FLOAT、`GUN_DIRECTIONS`→UINT16、`NULLABLE_VECTOR3`→VECTOR3（无长度前缀）。新增 `ArgType.UserType`。
5. **`AllowNone` 可用于非 FixedDict** —— 如 `VEHICLE_VISUAL_STATE = UINT8 <AllowNone>`，线路上先读 1 字节存在标志。新增 `ArgType.AllowNone`。
6. **客户端方法按名去重** —— 引擎拒绝重复方法名、保留首次出现；否则方法列表多一项使后续 exposed-method 索引整体偏移。
7. **`VariableLengthHeaderSize` 计入方法排序键** —— 排序 = 参数尺寸和 + vlen（15.6 中多接口使用 `>2`）。
8. **internal/base 属性不排序** —— 现代 wowsunpack 不再排序，仅 client 属性排序。

### 2.3 PickleReader（opcode 修正）

| 问题 | 修复 |
|---|---|
| `'r'`(0x72) 被当作 SETITEM | 协议 2 中为 **LONG_BINPUT** |
| 缺 `'j'`(0x6a) | 补 **LONG_BINGET** |
| `'T'`(0x54) 被当作 BINUNICODE | 实为 **BINSTRING**；BINUNICODE 是 `'X'`(0x58) |
| EMPTY_DICT 写成 `'{'`(0x7b) | 实为 **`'}'`(0x7d)** |
| SETITEMS 字典索引错误 | 字典在 MARK 的 `mark-1` 位置 |
| TUPLE/TUPLE1-3 使用不可变 List | 改为可变（APPEND 不再抛异常） |
| 缺 GLOBAL/NEWOBJ/BUILD/NEWTRUE/NEWFALSE | 补处理，自定义对象（如 CamouflageInfo）作为不透明标记 |

### 2.4 玩家映射

1. **聊天归属错误** —— 原实现用 `chat.entityId()`（接收方 Avatar = 主视角玩家）归属消息，导致全部聊天落到主视角用户。应取 `args[0]` 发送者账号 ID。
2. **`id` 字段是战斗内 meta id，不是账号 ID** —— arena 玩家 pickle 的 `id` 字段（key 11）是战斗内 meta id（`meta_ship_id`），与 `meta.vehicles[].id` 同空间，用于 `m.id() == player.meta_ship_id()` 的 meta→玩家映射；真正的账号 ID 在 `accountDBID` 键（key 0，`db_id`），录制者账号 ID 则是 `ReplayMeta.playerID`。已令 `PlayerStateData.dbId()` 读 key 0（accountDBID）、`metaShipId()` 读 key 11（id），`VehicleInfoMeta.id` 类型改用 `MetaId`（避免误当账号 ID）。

### 2.5 中文/非 ASCII 用户名（BINSTRING UTF-8 还原）

**现象**：用户名为中文（如「笨笨奔奔玩的开心」）时，名册/聊天输出变成 Latin-1 乱码（如 `ç¬¨ç¬¨å¥å¥ç©çå¼å¿`）。

**根因**：WG 客户端（Python2）把用户名、旗标等文本以 `str`（字节串）pickle，内容是 **UTF-8**；
实测 15.7.0 回放 arena 名册 blob 的 24 个玩家名全部由 `U(SHORT_BINSTRING)` 承载（另有少量
`X(BINUNICODE)`/`T(BINSTRING)` 混合）。`PickleReader` 为保真 `shipConfigDump` 之类二进制，把
BINSTRING 按 ISO-8859-1 解成 String（一字符一字节）——ASCII 名不受影响，UTF-8 中文名则被解成乱码。

**修复**（`PickleReader.decodeText`）：把「合法 UTF-8 字节序列」重新按 UTF-8 解码，非法（真二进制/
拉丁文本）原样保留；对已正确解码的 Unicode 文本安全（含 >U+00FF 字符直接返回）。在文本消费点应用：
`parseArenaPlayers` 的 name、`PlayerStateData` 的 username/clanTag/realm 与 `rawWithNames` 字符串值、
`PacketDecoder.strFromPickle`（聊天扩展 playerName/playerClanTag、preBattleInfo）、
`pickleToArgValue` String 分支（onGameRoomStateChanged）。`shipConfigDump` 保持字节保真不变。
新增 `PickleReaderTest`（decodeText 还原/不误伤 + 合成中文名 pickle 的 parseArenaPlayers/PlayerStateData 断言）。

## 3. 验证结果（15.6.0 真实回放）

| 指标 | 修复前 | 修复后 |
|---|---|---|
| EntityMethod | 66% 解码（17,760 下溢） | 66,212/66,212（100%） |
| EntityProperty | 99.9%（50 个 `privateBattleLogicState` 失败） | 48,080/48,080（100%） |
| EntityCreate | 尾段属性降级跳过 | 147/147，leftover=[] |
| CellPlayerCreate | 内部属性降级 | 1/1 |
| 聊天归属 | 全部落到主视角 | 按发送者正确归属，db_id 三处一致 |

## 4. Rust 对照测试（compare_java）

> 在 Rust 参考实现 `wows-toolkit` 中新增集成测试
> `crates/replay-dumper/tests/compare_java.rs`，用同一 15.6.0 回放跑参考管线，
> 输出 `temp/compare/rust_summary.json`；Java 侧 `ReplayAnalyzerIT.summary()`
> 将同构统计落盘 `temp/compare/java_summary.json`，可自动 diff。

```bash
# Rust（参考实现）
cargo test -p replay-dumper --test compare_java -- --nocapture
# Java（被测实现）
mvn test -pl wows-replay-wg-ingest -am -Dtest=ReplayAnalyzerIT \
    -Dsurefire.failIfNoSpecifiedTests=false
# 对比
temp/compare/java_summary.json  vs  temp/compare/rust_summary.json
```

**结论（15.6.0 单回放）**：包帧/类型解码层 100% 对齐——totalPackets=216662、
EntityMethod=66212、EntityProperty=48080、EntityCreate=147。语义层经本次修复后
全部一致：damage=1032、chat=48、consumables=115、salvos=2549、torpedoes=198、
shotHits=2934、buffZones=0、winningTeam=1、finishType=Extermination、
matchResult=Loss、maxDuration=1200、playedDuration=1153.57。

**本次修复（对照 Rust 后确认的 Java 端问题）**：

| 问题 | 修复 |
|---|---|
| `receiveDamagesOnShip`/`receiveDamageReport` 读 `args[1]` | 改为读 `args[0]`（Vehicle.def 单 ARRAY 参数） |
| `setConsumables`（库存初始化）被当成消耗品激活 → 230 双计 | 移除，只认 `onConsumableUsed`（115） |
| `receiveArtilleryShots`/`receiveTorpedoes`/`receiveShotKills` 读 `args[1]` 且键名用 snake_case | 改读 `args[0]`，键名对齐线格式（`ownerID`/`paramsID`/`salvoID`/`pos`/`tarPos`/`shotID`…），avatar 取包 entity |
| `onBattleEnd` 在 15.x 无参数 → 胜负恒 null | 从 BattleLogic `battleResult` 属性读 `winnerTeamId`/`finishReason`（`battle.xml` FINISH_TYPE 映射） |
| buffZones 累积 17 个永不清除 | 改为 active map，EntityLeave 时移除（对齐 Rust 仅计存活） |
| chat 把 sender_id=0 系统消息计入 | 过滤 sender 0（对齐 Rust chat.rs） |
| gameMode/matchGroup/maxDuration 字段未填充 | 构造时从 meta 读取 |
| playedDuration/extraDuration 恒 null | finish() 用 battleStart→battleResult/battleEnd 时钟计算 |

**剩余差异（均为计数口径，非解码 bug）**：
- `decodedPackets`：Java 216661 / Rust 216550——Rust 对 111 个 `NestedPropertyUpdate`
  按位路径解析失败标 Invalid，Java 宽容不校验。
- `entities`：Java `entities`=52（所有跟踪的实体 id）/ Java `entityKinds`=24 =
  Rust `entityKinds`=24。Rust 24 是按 kind 组件（Vehicle/Building/SmokeScreen）统计的
  存活实体 = 24 艘玩家船（玩家船 EntityCreate 复用 Avatar id，Java 用 `kind` 字段标记）。
- `entityToPlayer`：Java 25 / Rust 24——Java 额外把录制玩家本地 Avatar（id 与 Account
  相同）经 CellPlayerCreate 链回玩家，属良性。

## 5. BattleSnapshot（对标 Rust into_report）

`BattleWorld.intoReport()` 消费当前状态，产出可序列化快照 `BattleSnapshot`
（字段对齐 Rust `wows-battle-world` report.rs 的 getter：arena_id/version/map/game_mode/
match_group/winning_team/finish_type/match_result/durations/players/kills/chat/
damage/consumables/ribbons/voice_lines/salvos/torpedoes/shot_hits/planes/wards/
capture_points/buff_zones/weather_zones/buildings/dead_ships）。与实时可变容器
`BattleWorld` 解耦，`JsonMapper.toPrettyJson(snap)` 直接出 JSON。另修复：arenaId
仅保留首个（`onWorldStateReceived` 的 arena_id=0 不再覆盖，对标 Rust handle_arena_id）。

## 6. ReplayAnalyzer.buildReport 重构（基于 intoReport）

`buildReport()` 现驱动一个 `BattleWorld`（解码每个包并 `process`），结束后
`world.finish()` + `world.intoReport()` 产出 `BattleSnapshot`；`BattleReport` 的
**chat/damage/vehicles 三个 section 改由该快照填充**（此前是空/null 占位），包统计、
实体生命周期事件、小地图仍来自单次流扫描（`BattleWorld` 不持有这些数据）。
避免了两套字段来源漂移。`quick()`（无 spec）路径不受影响——仍只做元数据+包类型统计。

## 7. wows-dumper 模块（对标 Rust replay-dumper）

新增模块 `wows-dumper`（`Dumper`/`DumperCli`/`DumperConfig`/`SpaceSettings`），输出 JSON
严格对齐 Rust `replay-dumper`（顶层字段 + players + game_events + battle_results/
playersPrivateInfo + minimap frames/firing/damage/shot_hits/dead_ships/scoring_rules）。
ship_name/ship_index/舰船装备/舰长技能因需 GameParams.data 解析，按用户决定不实现。

### 7.1 过程中修复的既有 Bug（对照 Rust 对拍逼出）

| 问题 | 修复 |
|---|---|
| `Parser.parseBattleResults` 未剥 u32 长度前缀 → JSON 解析失败 | 读取 `[len:u32][json]` 前缀 |
| kill 经 `vehicleToOwner` 多翻译一层 → 实体 id 错位且归属丢失 | KillRecord 直接用原始实体 id |
| `updateMinimapVisionInfo` 位布局/归一化错误 | 对齐 Rust RawMinimapUpdate（x:B11,y:B11,heading:B8,is_disappearing:bit31）+ `x/512-1.5` |
| 小地图实体不可见/哨兵时位置被覆写为 -1.5 | 不可见时保留上次位置（对标 MinimapPlacement 保留逻辑） |
| `receive_addSquadron` 被路由到 PlaneAdded（参数不同） | 改用 `receive_addMinimapSquadron`/`removeMinimapSquadron`/`updateMinimapSquadron` |
| 在飞鱼雷只增不减（帧内计数 96 vs 0） | 命中（ShotKills 匹配 owner+shotId）即移除，对标 ActiveTorpedoOrder |
| `damage_events` aggressor 被 `vehicleToOwner` 翻译 | 直接用原始 aggressor id |
| `visibilityFlags` 战舰属性未追踪 | PropertyDecoder 新增 VISIBILITY_FLAGS kind |
| `PlayerStateData` 缺 `rawWithNames()` | 用 keyMap 反查字段名 |
| `JsonConstantsProvider` 15.x section 名过时 | CONSUMABLE_IDS/DEATH_REASONS(对象)/FINISH_REASONS 对齐 |
| `BattleResults`/`playersPublicInfo` 用错 key | results_info 用 key0(accountDBID)；ship_id 用 shipParamsId(=Rust 值) |
| arenaId 被 `onWorldStateReceived` 覆盖 | 仅保留首个 |

### 7.2 DumperIT 全量对拍测试

`DumperIT` 递归比较**整个 JSON 树**与 Rust CLI 输出（`temp/compare/rust_dump*.json`）：
顺序无关数组比较（按 id/clock 键配对后递归到叶子）、players 按 db_id 排序；仅允许
`ALLOWED_DIFFS` 中声明的已知偏差，其余任何差异即失败并打印模式分布。当前 2/2 通过。

**已知偏差（ALLOWED_DIFFS，即 Java 尚未实现/有意不同）**：
- players vehicle：`ship_name/ship_index`（不需要 game_params）、舰船装备/舰长技能名（需 GameParams）、
  `commander_skills`、`consumable_events`/`kill_events`（--vehicle-events 未生效）
- players initial_state：`connection_change_info`（`human_properties`/`raw_with_names` 已接入，
  见下方 2026-08 更新）
- `game_events` 消耗品名 6 条（usageType=2/3 字节偏移）+ 键错位事件
- minimap：帧内 `entities.is_invisible/visibility_flags/is_alive`、鱼雷生命周期 `has_acoustic/updated_at`、
  `shot_hits` fired_at 部分未匹配、`damage_events`/`firing_events` 事件集合、`dead_ships[*].x/z`、
  `playersPrivateInfo` crew_dump/statist_achievements（已解析为具名对象，个别字段未展开）
- minimap 帧实体位置 x/y/heading 已对齐（位置保留修复后）

> 2026-08 已实现：capture_points/team_scores 中途更新（0x23 值解码）、battle_results 具名解析 +
> playersPrivateInfo + results_info/private_results_info、vehicle ship_id/装载原始 id、space_size、
> minimap shot_hits victim/fired_at/torpedo 字段、brotli 压缩（--compress）。见 capture-point-audit.md
> §3.5 与 replay-dumper-minimap.md §7。
>
> 2026-08 后续：players `initial_state` 整体接入 `Player`（`BattleReport`/dumper 输出），含
> `human_properties` + `raw_with_names`（对标 Rust pipeline.rs player_json，剔除原始 `raw` 索引映射）；
> vehicle 的 shipConfig 新增 `commander_skills`（learnedSkills 6 舰种原始 skill-type id 数组）与
> `commander_skills_id`（`crewModifiersCompactParams.paramsId` 原值），不做名称/传奇舰长解析
> （0.9.x 前为 u64 位掩码，解码后应用到全部舰种）。

## 8. 遗留问题 / 注意事项

- **测试覆盖不足**：`ReplayAnalyzerIT` 为 `*IT` 类，`mvn test` 不会执行；且断言只校验包数量，未校验解码正确性。建议将其纳入默认构建，并补充对击杀/聊天/属性解码结果的断言。
- **`temp/` 追踪**：`temp/wows-data`（约 3269 个游戏资源文件）与回放二进制仍在 git 追踪（按用户选择保留）。
- 流末尾 `0xffffffff` 哨兵包会打印 WARN（预期行为，不影响解析）。
- 消耗品名（usageType=2/3 字节偏移）仍未解决；NestedPropertyUpdate(0x23) 位路径解析已在 2026-08 接入（capture-point-audit.md §3.5）。
- `wows-dumper` 的 minimap 帧内部分状态（可见性/计分/鱼雷）与 Rust 有保真差距，见 §7.2。

## 9. 验证方式

```bash
mvn clean compile                       # 编译
mvn test -pl wows-replay-wg-ingest -am \
    -Dtest=ReplayAnalyzerIT \
    -Dsurefire.failIfNoSpecifiedTests=false   # 集成测试（需 temp/wg_15.6 回放 + temp/wows-data 游戏数据）
mvn test -pl wows-dumper -am \
    -Dtest=DumperIT \
    -Dsurefire.failIfNoSpecifiedTests=false   # dumper 全量对拍（需 temp/compare/rust_dump*.json）
```


## 10. 近期提交与修复（2026-12-24 / 12-25）

| commit | 模块 | 内容 | 文档 |
|---|---|---|---|
| `f1a1c60` | core | 回放解压加 32MB 上限（`MAX_PACKET_DATA_BYTES`）；`decompressed_size` 只作初始缓冲提示、不可信，防伪造文件头撑爆内存；测试 `ReplayFileInflateTest` | 本文 §10；`replay-parser-implementation-status.md` §2.1；`replay-parser-call-chain.md` §3 |
| `5f33046` | shipdata | 换船体后主炮/鱼雷取选中船体挂的组件；三个技能（ConsumablesReload / 防火专家 / 飞机起火率）修正；ViewBuilder 单位/精度/方向 | `ship-data-pipeline/09` §10.18 |
| `56eebd7` | ingest | 占领点易主后同步 `CapturePointState.teamId`；抽 `capturePointOf`；测试 `CapturePointOwnerTest` | `capture-point-audit.md` §2.4 |
| `3756f93` | dumper/minimap | 单视角 firing 导出不再按 salvoId 去重（salvoId 复用会丢一半多炮弹） | `replay-dumper-minimap.md` §4.3 / §9 |
| `5f95f2e` | merge/dumper | 多视角合并：`ViewClock` 先对齐时钟；伤害/聊天/消耗品/语音/已捕获 Buff 按内容一对一配对去重；命中/鱼雷/齐射按 ownerId+shotId 去重（齐射逐发） | `id-normalization-and-multiview-merge.md` |
| `74ecfb4` | shipdata | `AlternativeAmmo.shell` 带替代弹参数（Victoria AP 12000→9000 / HE 5100→3825）；preview「特殊指令」tab | `ship-data-pipeline/09` §10.17 |
| `8c614fe` | preview | 界面按船体→主炮→鱼雷→飞机→副炮→空袭→防空→声纳→消耗品分组 | `ship-data-pipeline/09` §10.16 |
| `f79509a` | shipdata | **技能/插件加成计算移出**：删 `Build` / `BuildEffects` / `EffectiveModifiers` 及 3 个测试 + `p5-builds` golden；仅留数据源；新增 `equipment.skills[].traits` | `ship-data-pipeline/09` §10.19；04 文首；05 §5.2 |
| `e7b207d` | shipdata | 文本字段去 `@` 前缀，直接输出原始 IDS key；ContractCheck 改为禁止 `@` | `ship-data-pipeline/09` §10.20；05 §4 |

> 当前 shipdata：24 测试类 / 145 单测全绿（`mvn -o -pl wows-replay-wg-shipdata -am test`）；`out/` 由 `preview/compile.ps1` 重编译（无 `@` 前缀文本）。
