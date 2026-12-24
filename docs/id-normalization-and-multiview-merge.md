# id 归一化（metaId 主键）与多视角合并参考

> **目标受众**: 需要理解 Java 版解析器 id 设计与多视角合并的开发者。
> **覆盖范围**: ① 同场次各视角 id 不一致问题；② 映射层 `ingest/mapped`（BattleWorld 处理后的 id 归一）；③ 结果级多视角合并模块 `wows-replay-wg-merge`；④ 全局输出契约（以 metaId 为主、accountId 保留在玩家信息）。
> **前置依赖**: `docs/replay-parser-java-port.md`（管线 Layer 0-3）、`docs/replay-parser-call-chain.md`（§10 多视角合并）、`docs/replay-parser-battle-report.md`（战报装配）。
> **状态**: 2026-08。结果级合并已落地；流式合并（`MergedSession`）为预留接口。

---

## 目录

1. [问题：跨视角实体 id 不一致](#1-问题跨视角实体-id-不一致)
2. [总体架构：映射层置于 BattleWorld 之后](#2-总体架构映射层置于-battleworld-之后)
3. [映射层 ingest/mapped](#3-映射层-ingestmapped)
4. [id 策略](#4-id-策略)
5. [全局输出契约](#5-全局输出契约)
6. [多视角合并模块 wows-replay-wg-merge](#6-多视角合并模块-wows-replay-wg-merge)
7. [minimap 归一](#7-minimap-归一)
8. [流式合并预留](#8-流式合并预留)
9. [源码索引](#9-源码索引)

---

## 1. 问题：跨视角实体 id 不一致

同场次（同一竞技场）由不同玩家录制的多份 replay 中：

- `metaId`（战斗内 meta id，`meta.vehicles[].id` / arena 玩家状态 `id` 字段）跨视角**全局一致**；
- `accountId`（accountDBID）跨视角**全局一致**；
- **实体 id（entity id）不一致**：录制者自身实体 id 各视角相差 ±1（已用 18 视角真实回放实测，34 处差异）。同一玩家的船在不同视角里 entity id 不同。

**后果**：直接按实体 id 做跨视角去重会漏重（同一伤害/消耗品事件出现在多视角时 id 不同而并不去重）；输出里的 entity id 跨视角不可比。

**结论**：跨视角的全局一致主键只能是 `metaId`。

## 2. 总体架构：映射层置于 BattleWorld 之后

```
BattleWorld（原始实体 id）                ingest/mapped/ReplayMapper
  killLog / damageEvents / chatLog    ──▶  NormalizedReplay（metaId 主键）
  consumableLog / deadShips / ...
  + BattleReport（players / 元数据）        （BattleWorld 本体零改动）
```

- `BattleWorld` 保持原始（事件记录带实体 id + 部分 metaId），内部状态、handler、minimap 位置追踪不受影响。
- 映射层 `ReplayMapper` 在 BattleWorld **处理完成之后**统一把实体 id 解析为 metaId，产出规范化输出 `NormalizedReplay`。
- 单视角输出、多视角合并、流式合并共用同一归一入口。

## 3. 映射层 ingest/mapped

包：`com.wows.replay.ingest.mapped`（ingest 模块）。

### 3.1 ReplayMapper

```java
public final class ReplayMapper {
    /** 已处理的 world + report → 规范化输出。 */
    public static NormalizedReplay map(BattleWorld world, BattleReport report);

    /** entity → metaId：entityToPlayer 直查 → vehicleToOwner（船→Avatar）→ entityToPlayer → 兜底 0。 */
    public static long metaIdOf(BattleWorld world, int eid);
}
```

解析链（`metaIdOf`）：

```
eid ──entityToPlayer──> PlayerLink.metaId      （Avatar/玩家实体直查）
   └─未命中─→ vehicleToOwner[eid] ──> avatarEid ──entityToPlayer──> metaId   （Vehicle 船 → Avatar → 玩家）
   └─仍未命中─→ 0
```

`vehicleToOwner` 回退是解决"录制者自身船实体 id ±1"的关键：每份回放里自己的船经由 `Vehicle.owner` 属性关联到自身 Avatar，从而解析出正确的 metaId。

### 3.2 NormalizedReplay

规范化回放（输出视图），字段：

| 分组 | 字段 | 说明 |
|---|---|---|
| 元数据 | arena_id / version / map_name / game_mode / game_type / match_group / match_result / finish_type / winning_team / battle_*_clock / battle_results | 来自 report + world |
| 玩家 | `players: List<NormalizedPlayer>` | metaId + **accountId** + username/teamId/relation/isBot |
| 玩家事件流（metaId 主键） | kill_log / damage_events / chat_log / consumable_log / dead_ships / voice_line_log / ribbon_log | 见 §4 键策略 |
| 稳定 id 流 | fired_salvos / torpedoes / shot_hits | 身份用 ownerId + shotId（齐射逐发；salvoId 会复用，不能当身份） |
| 非玩家实体状态（保留 entityId） | team_scores / capture_points / buff_zones / weather_zones / buildings | entityId 跨视角本就一致 |
| 已捕获 Buff | captured_buffs | 由**队伍**捕获（paramsId + teamId + clock，无实体 id） |

## 4. id 策略

| 对象 | 使用键 | 说明 |
|---|---|---|
| 玩家身份（事件流） | **metaId** | kill/damage/chat/consumable/deadShip 全部用 metaId |
| 玩家信息 | **metaId + accountId** | accountId 保留在 `NormalizedPlayer`（用户信息），不进事件流 |
| 齐射/鱼雷/命中 | **ownerId + shotId**（齐射逐发） | 编号是每射击者自己的计数器，必须带射击者；组合后跨视角一致 |
| 非玩家实体 | **entityId** | 建筑/控制点/buff 区/天气区/烟幕/巡逻机本体；跨视角一致 |
| 录制者自身船 | metaId | 经 `vehicleToOwner` 回退解析，规避 entity id ±1 |

## 5. 全局输出契约

**目标**：全局输出以 `metaId` 为主、`accountId` 保留在玩家信息。

- **players**：`{ meta_id, account_id, username, team_id, relation, is_bot }`（无 entity_id）。
- **game_events**（单视角 dump 的 consumable/kill/chat）：只带 `meta_id`（无 entity_id/db_id）。
- **合并输出**（`MergedResult.replay`）：与单视角 `NormalizedReplay` 同构。
- **minimap**：玩家身份字段全部归一为 metaId（见 §7）。

## 6. 多视角合并模块 wows-replay-wg-merge

新 Maven 模块 `wows-replay-wg-merge`，依赖 core + ingest。对标 Rust `MergedReplays`（call-chain §10）的结果级部分。

### 6.1 类

| 类 | 职责 |
|---|---|
| `ReplayMerger` | 解析（`parse(ReplayFile)` 走完整管线）+ 合并（`merge(List<ParsedReplay>)`） |
| `mergeNormalized(List<NormalizedReplay>)` | 对已归一数据合并去重（流式收尾也复用此入口） |
| `ParsedReplay` | 解析输入单元 `(replay, world, report)` |
| `MergedResult` | `(replay_count, replay: NormalizedReplay, playersPrivateInfo, dedup_stats)` |
| `MergedSession` | 流式合并预留接口 |
| `MergeException` | 版本 / 竞技场不一致 |

### 6.2 合并策略

**广播状态取主视角**（各视角一致，主视角为权威，不做并集/去重）：玩家、击杀、队伍比分、控制点、buff 掉落区、天气区域。

**先对齐时钟**：回放时钟从各自客户端开始录制时计，起点不同（实测同场 18 份最多差约 25 秒），但差值整场固定。
`ViewClock.align` 用两个视角共同看到的命中（ownerId + shotId）和击沉（victimMetaId）求时钟差的中位数，没有共同事件时
退回开战时刻之差。所有事件换算到主视角时钟后再去重，**输出的事件时钟全部是主视角时钟**。

**其余事件流跨视角并集 + 去重**（键全为全局一致 id）：

| 流 | 去重方式 |
|---|---|
| 沉船 | 编号 victimMetaId（首条） |
| 齐射 | **逐发** ownerId + shotId；一条记录里只有部分炮弹是新的时，只保留新的那几发 |
| 鱼雷 | 编号 ownerId + shotId |
| 命中 | 编号 ownerId + shotId |
| 聊天 | 配对 metaId + channel + message |
| 伤害 | 配对 aggressorMetaId + victimMetaId + amount |
| 消耗品 | 配对 metaId + consumableId |
| 语音 | 配对 senderId + message |
| 已捕获 Buff | 配对 paramsId + teamId |
| 勋带 | 不跨视角合并（只发给录制者本人，且不带玩家 id）；同一份录像传两次时去重 |

- **配对**：事件本身没有编号，内容相同且对齐后时刻相差不超过 3 秒的，按时间顺序**一对一**配对，配不上的才追加。
  同一视角内的重复是真实的多次事件（一轮齐射多发同伤害、火灾每秒一跳），不会互相合并。
  3 秒的依据：18 视角合并在 2~5 秒之间结果一致，且没有玩家的伤害高于战报；1.5 秒以下开始重复计算。
- **齐射不能按 salvoId 去重**：一个 (ownerId, salvoId) 对应多条记录，且编号整场会复用（实测同号记录最多相隔 280 秒）。
  单视角 minimap 导出（`MinimapExtractor`）同样不去重。消费方识别一条 `firing_events` 要用
  owner_meta_id + salvo_id + clock + **params_id**：同一时刻可能有两条只有弹种不同的记录。

事件流按 clock 升序输出。

### 6.3 私有战报汇总（playersPrivateInfo）

合并时对<b>每个回放</b>的 `battle_result.playersPrivateInfo / privateDataList` 提取
（`BattleResultsResolver.resolvePrivatePlayers`，core 共享），按 `db_id` 并集到
`MergedResult.playersPrivateInfo`（`db_id → 具名对象`）。每个玩家的私有数据在其<b>自身回放</b>
里最完整（`privateDataList` 扁平数组即录制玩家自己的数据），跨回放并集即得全部玩家的私有战报。
扁平数组解析需要 constants.json（`PLAYER_PRIVATE_RESULTS_INDICES` + `BR_NESTED`）；
无 constants 时仅对象格式 `playersPrivateInfo` 生效。

### 6.4 校验

- **版本一致**：`NormalizedReplay.version` 全部相等，否则 `MergeException.versionMismatch`。
- **竞技场一致**：`arenaId` 双方非 0 时必须相等，否则 `MergeException.arenaMismatch`。

### 6.5 去重统计

`dedup_stats: Map<String, Integer>`：流名 → 被合并掉（重复）的条数。广播状态（players/kills/teamScores/capturePoints/buffZones/weatherZones）记 0。

## 7. minimap 归一

`MinimapExtractor`（dumper）复用 `ReplayMapper.metaIdOf`，把 minimap 输出中所有**玩家身份字段**归一为 metaId：

| 字段 | 原 | 现 |
|---|---|---|
| frames.entities[] | entity_id | **meta_id** |
| firing_events | avatar_id / owner_id | **avatar_meta_id / owner_meta_id** |
| shot_hits | owner_id / victim_id | **owner_meta_id / victim_meta_id** |
| damage_events | aggressor / victim | **aggressor_meta_id / victim_meta_id** |
| dead_ships | victim_id | **victim_meta_id** |
| planes | owner_entity_id | **owner_meta_id** |
| torpedoes / wards | owner_id | **owner_meta_id** |

**保留 entityId / 队伍 id（非玩家）**：烟幕（SmokeEntry）、建筑（BuildingEntry）、控制点/区域、buff 区、
天气区、巡逻机本体（WardEntry.entityId）；已捕获 Buff 由**队伍**捕获（`captured_buffs.team_id`，非玩家 metaId，
对标 Rust `CapturedBuff.team_id`）。

实测单回放 dump：`meta_id` 60221 处、`owner_id`/`victim_id` 清零、`entity_id` 仅剩非玩家实体（4354 处）。

### 7.1 双回放 minimap 合并（MinimapMerger）

`dumper/minimap/MinimapMerger.java`（dumper 依赖 merge 模块）：

- **移动坐标（frames）只用主/副两份 replay**：主 replay（本方）+ 敌对玩家副 replay（其本方 = 主方敌方），每份只提取**本方**移动坐标（去掉敌方），按 safe_clock 锁步合并成完整双方移动数据。副 replay 的时钟先经 `ViewClock` 换算到主 replay 时钟，否则敌方船位会整体提前或滞后。
- **其余流（firing/damage/shot_hits/dead_ships/captured_buffs）由全部 replay 去重**提取（复用 `ReplayMerger.mergeNormalized`）。输出形状与单 replay `MinimapOutput` 一致（数据更全面）。
- **敌我分类 `side`**（相对主视角，避免"两视角主视角都是 0"）：`0`=主视角自己, `1`=主视角友军, `2`=敌方。分类表**优先从主 replay 提取**（`metaId → side`），副 replay 的实体按此表划分（查不到回退其自身 relation）。`MinimapEntity` 新增 `side` 字段（单视角为相对本视角录制者）。
- **主/副选择 + battle_result 检测**：主 replay 为候选第一个，缺失 battle_result（0x22 战报 JSON）时在候选里找有战报的补位；副 replay 为敌对队伍、优先有战报的。全部候选都无 battle_result 或无法配对敌对副 replay → 仅输出警告（数据不完整），不中断。

## 8. 流式合并预留

`MergedSession`（接口）为后续流式合并预留契约：

```java
public interface MergedSession {
    java.util.Optional<com.wows.replay.model.GameClock> step();  // 推进到 safe_clock
    com.wows.replay.ingest.BattleWorld world();                    // 合并视图
    boolean isDone();
    void finish();
}
```

流式收尾复用 `ReplayMapper.map` 归一 + `ReplayMerger.mergeNormalized`，保证全局输出与单视角/结果级一致（metaId 主键）。

## 9. 源码索引

| 内容 | 位置 |
|---|---|
| 映射层入口 / 解析链 | `ingest/mapped/ReplayMapper.java` |
| 规范化输出视图 | `ingest/mapped/NormalizedReplay.java` |
| 规范化记录 | `ingest/mapped/Normalized{Player,Kill,Damage,Chat,Consumable,DeadShip}.java` |
| 合并模块 | `merge/ReplayMerger.java`、`MergedResult.java`、`ParsedReplay.java`、`MergedSession.java`、`MergeException.java` |
| minimap 归一 | `dumper/minimap/MinimapExtractor.java`、`MinimapOutput.java` |
| 双回放 minimap 合并 | `dumper/minimap/MinimapMerger.java`（dumper → merge 依赖） |
| 单视角输出装配 | `dumper/ReplayDumper.java`（players/game_events） |
| metaPlayers 一致性测试 | `merge/src/test/.../ReplayMergerIT.java` |
