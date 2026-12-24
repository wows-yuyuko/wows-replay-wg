# Java 实现对照梳理 — vs replay-parser-call-chain

> **目的**: 对照 `docs/replay-parser-call-chain.md`（下称"调用链文档"，基准为 Rust crate 集合）梳理当前 Java 代码的实际实现状态，逐段给出落地情况、对应源码位置与缺口。
> **范围**: `wows-replay-wg-core` / `wows-replay-wg-ingest` / `wows-replay-wg-dumper` 三个模块，截至本次梳理的版本。
> **本地参考仓库**: Rust 基准实现（调用链文档引用的 crate 集合）在本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`。
> **更新**: 2026-08

---

## 1. 总览

Java 端把 Rust 的「文件 → 战报」管线拆成与调用链文档一致的段落，落在三个 Maven 模块：

```
wows-replay-wg-core      Layer 0-2（ReplayFile / 包帧解析 Parser / 语义解码 PacketDecoder + pickle / 元数据 / 模型 / spec / SPI）
wows-replay-wg-ingest    Layer 3（BattleWorld + ingest + BattleReport 装配，对标 wows-battle-world）
wows-replay-wg-dumper    Layer 4（ReplayAnalyzer 管线驱动 + minimap 提取，对标 replay-dumper pipeline）
wows-replay-wg-merge     多视角合并（结果级 ReplayMerger + 归一映射层复用；流式 MergedSession 预留）
```

端到端链路（单回放批处理路径）：

```
ReplayFile.fromFile(path)                     Layer 0   解密+解压 → packetData
  └─ RawPacketIterator（按 version 切帧）      Layer 1 帧
       └─ packet.Parser.parse(RawPacket)      Layer 1 语义（spec-aware）→ Packet
            └─ decode.PacketDecoder.decode    Layer 2 → DecodedPayload
                 └─ ingest.BattleWorld.process(DecodedPayload, clock)   Layer 3 ingest 分发
                      └─ world.finish()
                           └─ report.BattleReportBuilder.build()        Layer 4 → BattleReport
```

覆盖状态一览：

| 调用链文档章节 | 状态 | 说明 |
|---|---|---|
| §3 ReplayFile 构造 (Layer 0) | ✅ 已实现 | `ReplayFile.fromFile/fromBytes/metaFromFile` |
| §4 版本匹配与游戏数据准备 | ⚠️ 部分 | 版本/GameDataCache 就绪；GameConstants 已接 BattleWorld/report（PacketDecoder 未接） |
| §5 Replay::parse 主入口 | ⚠️ 部分 | 单回放批处理已实现；版本门禁已实现（expectedBuild）；合并路径缺失 |
| §6 包帧解析与语义解码 (Layer 1-2) | ✅ 已实现 | `Parser` + `PacketDecoder` 完整 |
| §7 BattleWorld 与 ECS 摄入 (Layer 3) | ✅ 已实现 | `process()` 大 switch 等价 ingest::dispatch |
| §8 BattleWorld::finish | ✅ 已实现 | Java 有实际终态派生（Rust 当前为空） |
| §9 into_report 战报装配 (Layer 4) | ✅ 已实现 | `report.BattleReport` + `BattleReportBuilder` |
| §10 MergedReplays 多视角合并 | ❌ 未实现 | 全仓无合并路径 |
| §11 BattleReport 消费方 | ⚠️ 受限 | 无 UI/渲染器；消费方为测试与 API 调用者 |
| §12 Java 实现建议（语义清单） | ⚠️ 部分 | 逐条核对见 §6 |

---

## 2. 逐段对照

### 2.1 Layer 0 — ReplayFile（调用链文档 §3）✅

- `core/.../ReplayFile.java`
  - `fromBytes` (ReplayFile.java:147)：头解析、extra block 跳过、**Blowfish-CBC 解密**（`decryptBlowfishCbc`:284，硬编码 16 字节 key + 零 IV）、**zlib 解压**（`inflateZlib`:347，JDK `java.util.zip.Inflater`，原 jlibdeflate 已替换）。
  - **解压上限（2026-12-24，commit `f1a1c60`）**：`MAX_PACKET_DATA_BYTES = 32MB`。头里的 `decompressed_size` 是由上传者控制的，只作初始缓冲提示（相对压缩长度封顶：`max(compressed*4, min(expected, compressed*8))`，夹在 `[64, 32MB+1]`），缓冲区按实际解压量增长；**实际解压超过 32MB 抛 `DataFormatException`**（防伪造文件头撑爆内存）。测试 `ReplayFileInflateTest`。
  - `fromFile` (:219)：文件包装；`metaFromFile/metaFromBytes` (:257/:232)：只读 meta、跳过解密。
  - `packetIterator()` (:106)：按回放 version 的 packet-ID 布局切帧。
- 对应 Rust `wowsreplay.rs` 的 `from_bytes/from_file`。

### 2.2 版本匹配与游戏数据（§4）⚠️

- `model/Version.java`：`fromClientExe` (:15) 解析 `major,minor,patch,build`，build 为第 4 段——与文档跨版本判据一致。
- `spec/GameDataCache.java` + `spec/SpecLoader.java`：按版本目录加载 `EntitySpec`（等价 `ResourceLoader::entity_specs()`）。
- `spi/GameConstantsProvider.java` + `core/.../JsonConstantsProvider.java`：提供消耗品/死亡原因/战斗阶段等常量名查找。
- **缺口**：调用链文档要求同一个 `GameConstants` 同时喂给 `BattleWorld::new` 与 `PacketDecoder`，并做 `DEFAULT_GAME_CONSTANTS` 兜底（§12.4.3）。当前已接 `BattleWorld`（构造注入，null → `GameConstantsProvider.empty()` 兜底）并用于 `BattleReportBuilder` 的 gameMode 名解析；`PacketDecoder` 仍未接常量（解码路径硬编码）。

### 2.3 Replay::parse 主入口（§5）⚠️

- Java 入口为 `dumper/ReplayAnalyzer.java`：
  - `buildBattleReport(ReplayFile)` (ReplayAnalyzer.java:84)：单回放批处理路径——`Parser` → `PacketDecoder` → `BattleWorld.process` 循环 → `finish` → `BattleReportBuilder.build`。
  - `analyze()` (:70)：`buildBattleReport` 结果序列化 JSON；`quick()` (:41)：等价默认配置的 `analyze`。
- **对齐点差异**：
  1. **版本门禁**（§5.1）：已实现——`ReplayDumper.verifyVersion` 要求回放与 game-data 目录同 `major.minor`，不同则抛 `ReplayVersionMismatchException`。**忽略末尾 build**（国服等分服 build 与其他服不一致）；**patch 号不同只告警不拒绝**（分服补丁进度领先，如国服回放 15.8.1 + 本地数据 15.8.0）。数据目录由 `GameDataCache.resolveGameDataDir` 两级匹配选出：先精确 `major.minor.patch`（同版本取 build 最高），未命中回退同 `major.minor` 的最近 patch。
  2. **坏包策略**（§5.2）：Rust 是 `Err => break`（坏包后丢弃）；Java 是 `continue` 跳过坏包（ReplayAnalyzer.java:96）。
  3. 时钟推进（§7.2 step 1）：已在 `BattleWorld.process` 内实现 `>0 || ==0` 判据，维护 `currentClock`。
- **multi-view 合并路径**（§5.3 / §10）：**未实现**（见 §4）。

### 2.4 Layer 1 — 包帧解析（§6.1）✅

- `core/.../packet/Parser.java`：
  - `parse(RawPacket)` (Parser.java:77)：按 `PacketTypeId` 分发到各 `parseXxx`。
  - spec-independent 包：Position / Camera / Map / GunMarker / ServerTick 等（Parser.java:118-304）。
  - spec-aware 包（需 `EntitySpecProvider`）：`parseEntityCreate` (:386)、`parseEntityProperty` (:430)、`parseEntityMethod` (:461)、`parseNestedPropertyUpdate` (:499，含位流路径+叶子值解码)、`parseBasePlayerCreate` (:301)、`parseCellPlayerCreate` (:346)。
  - `parseValue` (:583)：BigWorld RPC 类型系统（INT/FLOAT/STRING/BLOB/VECTOR/ARRAY/TUPLE/FixedDict/AllowNone…）。
- 帧切分在 `packet/RawPacketIterator.java`（Rust `parse_packet(&mut remaining)` 的等价）。
- 无 spec 时实体类包返回 `Packet.unknown/invalid`，fail-soft（Parser.java:29-32 注释）。

### 2.5 Layer 2 — 语义解码（§6.2）✅

- `decode/PacketDecoder.java`：
  - `decode(Packet)` (PacketDecoder.java:53)：把 `Packet` 载荷映射为 `DecodedPayload` 密封接口变体。
  - `decodeEntityMethod` (:100)：**方法名 → 域事件**映射表（onChatMessage / onArenaStateReceived / receiveDamagesOnShip / receiveVehicleDeath / receiveDamageStat / onBattleEnd / updateMinimapVisionInfo / receiveArtilleryShots / receiveTorpedoes / onPlaneAdded…），等价 Rust `decoder/` 各 decode 函数。
  - 版本分叉：`decodeVoiceLine` (:170) 按 version 走新旧布局。
- `decode/DecodedPayload.java`：sealed interface，全部域事件变体（Chat/Position/Damage/Combat/Arena/Consumable/Minimap/Artillery/Aviation/Pass-through）。
- `decode/PropertyDecoder.java`：EntityProperty → `PropertyChange`；`decode/PlayerStateData.java`：arena 名册；`pickle/PickleReader.java`：pickle blob 解码。

### 2.6 Layer 3 — BattleWorld 与 ingest（§7）✅

- `ingest/BattleWorld.java`：
  - 构造 `(ReplayMeta, Version[, GameConstantsProvider])` (BattleWorld.java:120)：预播种 meta 玩家（:128，等价 `seed_metadata_players`，但**未按 shipId 解析参数**，因无 resource_loader）；常量参数 null → `GameConstantsProvider.empty()` 兜底（§12.4.3）。
  - `process(DecodedPayload, GameClock)` (BattleWorld.java:147)：单个穷尽 switch 做**路由**（等价文档 §7.3 `ingest::dispatch`），每个 case 委托给独立的 `handleXxx` handler（`handleChat`/`handleDamageReceived`/`handleShipDestroyed`/`handleBattleEnd`/…，位于 process 下方）。覆盖：ArenaState/NewPlayerSpawned、EntityCreate/Enter/Leave、BasePlayerCreate/CellPlayerCreate、PropertyChange、Position/NonVolatile/PlayerOrientation、Map、DamageReceived、ShipDestroyed（KillLog+DeadShips）、Chat、Consumable、BattleEnd、BattleResults、PropertyUpdate、Artillery/Torpedo/ShotKills、GunSync/SetAmmo、Plane/Ward、DamageStat（`selfDamageStats`）、Minimap、Ribbon、VoiceLine；不入战报的变体（Camera/ServerTick/EntityControl 等）走 `default` 直通。
  - 生命周期策略（§12.4.5）：EntityLeave 只销毁 SmokeScreen/BuffZone（:171-181），战舰/建筑常驻，死亡进 `deadShips` ✅。
  - `ingestBattleLogic` (:563)：teamScores / scoring rules / hold / localWeather。
  - `ingestInteractiveZone` (:633)：capture points / buff zones。
  - `battleStartClock` 在 battleStage==Waiting 锁定（:783），等价 `scan_battle_start_clock` ✅。
  - 23 个 ECS 资源压成 Java 字段/Map（`damageByAggressor`/`killLog`/`chatLog`/`capturePoints`/`buffZones`/`weatherZones`/`buildings`/`activeTorpedoes`/`activePlanes`/`activeWards`…，:42-101）。

### 2.7 finish 与 into_report（§8 / §9）✅

- `finish()` (BattleWorld.java:1072)：比 Rust 空实现更前——派生 `playedDuration/extraDuration`、Win/Loss/Draw（:1084）、汇总日志。
- 产出两层：
  - `ingest/BattleSnapshot.java`：dumper 视角的终局汇总快照。
  - `ingest/report/BattleReport.java`（record，对齐 `replay-parser-battle-report.md`）：由 `report/BattleReportBuilder.java:57 build()` 装配——players（含 VehicleEntity）、frags、teamScores、capturePoints、buffZones、buildings、weatherZones、selfDamageStats、activeConsumables、durations、胜负。
  - **Self 玩家缺失即失败**（§12.4.8）：`BattleReportBuilder` 找不到 relation==0 时抛 `IllegalStateException`（BattleReportBuilder.java:111-113），对应 Rust panic。
- 伤害权威性（§12.4.9）✅：Self 用 `receiveDamageStat`（`world.selfDamageStats()`，Enemy 类别合计），其他人用 `damageByAggressor`（`receiveDamagesOnShip` 折叠）。

### 2.8 MergedReplays 多视角合并（§10）⚠️（结果级已实现，流式预留）

新模块 `wows-replay-wg-merge`（`com.wows.replay.merge`），详见 `docs/id-normalization-and-multiview-merge.md`：

- **结果级合并已实现**：`ReplayMerger.parse` → `merge`，每视角经映射层归一（entity id → 全局一致 metaId）后按 metaId 键去重；广播状态（玩家/击杀/比分/控制点/buff 区/天气区）取主视角，其余事件流跨视角并集去重。版本/竞技场校验（`MergeException`）。`mergeNormalized(List<NormalizedReplay>)` 为流式收尾预留入口。
- **id 映射层**：`ingest/mapped/ReplayMapper`（`map`/`metaIdOf`）+ `NormalizedReplay`，全局输出以 metaId 为主、accountId 保留在玩家信息；minimap 玩家身份字段同样归一到 metaId。
- **流式合并未实现**（§10.3 白名单 / §10.2 safe_clock / §10.5 gather_*）：`MergedSession` 接口已预留，未实现 `step()` 驱动。

### 2.9 消费方（§11）⚠️

- 无 wows-toolkit UI / 渲染器等价物；当前消费方为：
  - `dumper/src/test/.../ReplayAnalyzerIT.java`（战报装配 + 序列化）、`dumper/src/test/.../ReplayAnalyzerTest.java`（API）、`ingest/src/test/.../BattleWorldIT.java`（BattleWorld 摄入）、`dumper/.../MinimapExtractorIT.java`（minimap）、`merge/src/test/.../ReplayMergerIT.java`（多视角合并 + metaPlayers 一致性），真实 15.6.0 回放（含 `temp/wg_15.6/热点` 双方全员 18 视角）。
  - API 调用者（`analyze()`/`buildBattleReport()` 返回 JSON / 结构化报告）。
- 流式渲染驱动（§12.3）未实现；`BattleWorld` 只暴露只读访问器（BattleWorld.java:1190+）。
- **minimap 提取（replay-dumper-minimap.md）**：已实现 **Single 模式**，落在新模块 `wows-replay-wg-dumper`（`com.wows.replay.dumper.minimap.MinimapExtractor`）——逐时钟边界事件流（damage diff / firing 去重 / shot_hits diff）+ step 抽帧 + 终局状态（arena_id/battle_stage/winning_team/finish_type/scoring_rules/captured_buffs/dead_ships）；玩家身份字段已归一为 metaId。Full/Fast 多视角合并与顶层 JSON 装配（pipeline）暂未实现。

### 2.10 统一常量布局管理器 GameConstants（id→名称布局统一）

`core/.../constant/GameConstants.java` 把散落在各层的内部硬编码 id→名称布局集中维护，消除"两套并存"的重复映射（此前 `BattleWorld.finishTypeName` 与 `report/FinishType.fromRaw` 各自硬编码）。所有查找方法都要求携带 `Version`（常量布局随客户端版本变化）。

**查找优先级**（自上而下）：
1. **本类静态规范表**：对齐 Rust 枚举 Debug 输出的显示名，跨版本稳定；
2. **`GameConstantsProvider`**（外部 per-version 数据，如 constants.json）：版本漂移 / 新增 id 兜底；
3. **原始回退串** `"Name(id v<版本>)"`：附带回放版本号，永不抛异常。

**覆盖布局**：

| 布局 | 方法 | 数据源 |
|---|---|---|
| `FINISH_TYPE` | `finishTypeName(id, version)` | battle.xml / constants.json |
| `BATTLE_STAGES` | `battleStageName(id, version)` | constants.json |
| `DAMAGE_STATS` | `damageStatCategoryName(id, version)` | constants.json |
| VoiceLine 快捷指令 | `voiceLineName(line, version, ...)` | 客户端 Python（本地无源，仅内部表） |

**消费方**：`BattleWorld`（finishType 名）、`report/FinishType.fromRaw`、`report/DamageStatCategory.fromRaw`（均改为按名匹配规范表，不再各自硬编码 id→枚举）、`MinimapExtractor.battleStageName`、`PacketDecoder.voiceLineName`。

**配套**：`GameConstantsProvider` SPI 增补 `finishTypeName/finishTypeNames/damageStatCategoryName/damageStatCategories`（均带 `Version`）；`JsonConstantsProvider` 加载 `FINISH_TYPE`/`DAMAGE_STATS` 反向查找（id→名称）。

---

## 3. §12.4 对齐语义清单逐条核对

| # | 文档要求 | 状态 | 说明 |
|---|---|---|---|
| 1 | 版本门禁：build 不匹配拒绝 | ✅（改大版本） | `ReplayDumper.verifyVersion` 校验大版本 M.m.p 与数据目录一致，**忽略 build**（国服分服 build 不同不拒），不匹配抛 `ReplayVersionMismatchException`（门禁先于 spec 检查） |
| 2 | 批处理坏包 break；合并路径抛 MergeError | ⚠️ | 单回放为 `continue` 跳过，非 `break` |
| 3 | 无 GameConstants 用 DEFAULT 兜底 | ✅ | `BattleWorld(meta, version, GameConstantsProvider)`，null → `GameConstantsProvider.empty()`；`game_mode` 直接取 `meta.scenario`（对标 Rust `report_game_mode`，不再走已移除的 `gameModeName`） |
| 4 | 时钟推进 `>0 \|\| ==0` 才更新 | ✅ | `BattleWorld.process` 维护 `currentClock`，按 §12.4.4 规则推进；事件时钟取推进后的值 |
| 5 | 战舰/建筑常驻，EntityLeave 只销毁烟雾/区域 | ✅ | BattleWorld.java:171-181 |
| 6 | alt 视角过滤 + 白名单 EntityMethod | ❌ | 无合并路径 |
| 7 | 合并时 ArenaIdMismatch | ❌ | 无合并路径 |
| 8 | Self 玩家缺失抛异常 | ✅ | BattleReportBuilder.java:111 |
| 9 | 伤害权威性（receiveDamageStat vs receiveDamagesOnShip） | ✅ | `selfDamageStats` + `damageByAggressor` |
| 10 | 可选值用 Optional/null，禁止哨兵 | ⚠️ | 大体遵守；`matchResult` 内部用 String 语义串，报告层已是 enum |

---

## 4. 缺口清单与建议

| 优先级 | 缺口 | 建议落点 |
|---|---|---|
| 高 | 流式合并 `MergedSession.step()`（§10.2-10.3 全套） | 已预留 `merge/MergedSession.java` 接口 + `ReplayMerger.mergeNormalized` 收尾入口；实现 `step()` safe_clock 最小推进、`forwardSecondaryPacket` 白名单；驱动复用 `BattleWorld.process`，收尾复用 `ReplayMapper.map` 归一 |
| 中 | minimap Full/Fast 合并 + 顶层 JSON 装配 | `MinimapExtractor` 已有 Single 模式（玩家身份已归一 metaId）；Fast 需 alt 原始扫描 + 队伍推断/去重，Full 需 MergedSession；输出装配（brotli/base64、space_size）待 pipeline 接入 |
| 中 | GameConstants 进入解码路径（§4、§12.4.3） | 已接 `BattleWorld`/`BattleReportBuilder`（gameMode 兜底）；进一步可喂 `PacketDecoder`（常量名/阶段名落地报告） |
| 中 | 流式渲染驱动（§12.3） | 在 `BattleWorld` 暴露 `process` + 逐帧读 API，提供 safe_clock 步进封装 |
| 低 | `ReplayAnalyzerConfig` 遗留开关 | `minimap/vehicleEvents/selfDamageStats/decodePackets` 已随清理删除（仅剩 prettyPrint/expectedBuild） |
| 低 | `quick()` 语义 | 已改为依赖 spec（无 spec 抛 `IllegalArgumentException`），README 同步更新 |

---

## 5. 源码索引附录

| 调用链文档内容 | Java 类 / 方法 |
|---|---|
| 文件头/解密/解压 | `core/.../ReplayFile.java` (fromBytes:147, decryptBlowfishCbc:284, inflateZlib:319) |
| 帧切分 | `core/.../packet/RawPacketIterator.java` |
| 版本解析 | `core/.../model/Version.java` (fromClientExe:15) |
| 实体 spec / 游戏数据 | `core/.../spec/GameDataCache.java`、`SpecLoader.java`、`spi/EntitySpecProvider.java` |
| 常量查询 | `core/.../spi/GameConstantsProvider.java`、`JsonConstantsProvider.java` |
| 统一常量布局管理器 | `core/.../constant/GameConstants.java`（§2.10；含 SPI 增补与 FINISH_TYPE/DAMAGE_STATS 加载） |
| 帧级 Parser | `core/.../packet/Parser.java` (parse:77, parseValue:779) |
| Packet / RawPacket | `core/.../packet/Packet.java`、`RawPacket.java` |
| 语义解码 | `decode/PacketDecoder.java` (decode:53, decodeEntityMethod:100)、`DecodedPayload.java` |
| 嵌套属性更新解码 | `core/.../packet/Parser.java` `parseNestedPropertyUpdate` (:499)、`walkNested` (:572)、`terminalCommand` (:617)、`parseAlignedScalar` (:674)；`packet/NestedUpdate.java`；`PropertyUpdatePacket.java` |
| 属性解码 / pickle | `decode/PropertyDecoder.java`、`decode/PlayerStateData.java`、`pickle/PickleReader.java` |
| BattleWorld 入口 / process / finish | `ingest/BattleWorld.java` (ctor:120, process:147, finish:1072) |
| ingest 分发 | `ingest/BattleWorld.java` process 路由 switch + `handleXxx` handler（等价 Rust ingest::dispatch） |
| 读侧查询 | `ingest/BattleWorld.java` 访问器 (1190+) |
| 战报装配 | `ingest/report/BattleReportBuilder.java` (build:57)、`report/BattleReport.java` |
| 终局快照 | `ingest/BattleSnapshot.java` |
| 批处理入口 | `dumper/ReplayAnalyzer.java` (buildBattleReport:84, analyze:70, quick:41) |
| replay-dumper 管线 | `dumper/ReplayDumper.java`（单一 JSON：meta+report+game_events+space_size+minimap+压缩）、`dumper/DumperMain.java`（CLI）、`dumper/minimap/MinimapExtractor.java` |
| ShipConfig 解析 | `core/.../data/ShipConfig.java`（对标 wowsunpack data/ship_config.rs） |
| 战报具名解析 | `core/.../data/BattleResultsResolver.java`（对标 wowsunpack battle_results.rs） |
| id 映射层（entity→metaId） | `ingest/mapped/ReplayMapper.java`、`NormalizedReplay.java` |
| 多视角合并（结果级） | `merge/ReplayMerger.java`、`MergedResult.java`、`ParsedReplay.java`；流式 `MergedSession.java`（预留） |

---

## 6. 打包与外部依赖（dumper）

`wows-replay-wg-dumper` 可编译为 jar 供外部项目使用：

**Maven 坐标消费**（推荐）：`mvn install` 把 `com.wows:wows-replay-wg-{core,ingest,merge,dumper}`
装到本地仓库；外部 Maven 项目加 `<dependency>com.wows:wows-replay-wg-dumper</dependency>`，
依赖经坐标传递解析。

**自包含 fat jar**（非 Maven / 单文件）：dumper 的 `maven-shade-plugin`（classifier=`all`）在
`mvn package` 时产出 `wows-replay-wg-dumper-<version>-all.jar`——打包全部依赖（jackson/bouncycastle/
brotli/slf4j 等）与原生库，`Main-Class=com.wows.replay.dumper.DumperMain`，
可直接 `java -jar` 运行 CLI（亦可在 classpath 里作库依赖）。
