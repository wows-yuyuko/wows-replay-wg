# World of Warships Replay Parser — 战报装配层 (BattleReport / into_report) 完整技术参考

> **目标受众**: 需要从零实现 Java 版 replay 解析器的 AI/开发者。
> **覆盖范围**: 解析管线最后一层 —— 将整个回放期间累积的状态装配成一份「战斗结束快照」`BattleReport`。
> **基准实现**: Rust crate `wows-battle-world` 的 `src/report.rs` (`BattleWorld::into_report`)。
> **本地参考仓库**: Rust 基准实现位于本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/wows-battle-world`、`crates/wows-replays`）。
> **前置依赖**: 本文是 `docs/replay-parser-java-port.md` 的后续章节；Layer 0-2（文件/解包/解码）和 Layer 3（状态累积）必须先完成。
> **跳过条件**: 如果只需要逐包 JSON dump，不需要本层。本层只在需要「完整战斗报告」（玩家列表、击杀、伤害、胜负、占领、消耗品等终局统计）时实现。

---

## 目录

1. [本层职责](#1-本层职责)
2. [输入数据总览](#2-输入数据总览)
3. [输出结构 BattleReport](#3-输出结构-battlereport)
4. [处理流程 (into_report)](#4-处理流程-into_report)
5. [关键算法细节](#5-关键算法细节)
6. [Java 实现设计](#6-java-实现设计)
7. [边界情况与版本差异](#7-边界情况与版本差异)
8. [验证方法](#8-验证方法)

---

## 1. 本层职责

`into_report` 是一个**一次性、消费式**的装配函数：

- 输入：已经灌满所有战斗状态的 World（Rust 侧是 bevy_ecs World；Java 侧对应你的状态管理器 `EntityManager`）+ `ReplayMeta` + 游戏资源查询器。
- 输出：一个**独立拥有**的 `BattleReport` 快照。快照在 World 被销毁后依然有效，所有数据都已拷贝/clone。
- 它**不解析任何新包**，只把解析期间累积的数据汇总、交叉引用、计算派生值。

Rust 代码中一次关键的约束：`into_report(self)` 拿走 `self`（`BattleWorld` 所有权），报告装配完成后 World 即废弃。Java 中没有所有权概念，等价做法是 `BattleReport build(EntityManager em, ReplayMeta meta)`。

> **为什么单独一层**: 原始 `BattleController` 有同名 `into_report`。重构到 ECS 后这个装配逻辑从 controller 里拆出来单独成 `report.rs`，输入从「controller 内部字段」变成「ECS 资源 + 组件」，但**输出的 BattleReport 字段集完全一致**，保证消费方无感知。

---

## 2. 输入数据总览

装配一份完整报告需要**六类数据**。Java 端在解码时把每类数据累积成对应结构即可，不需要 ECS。

### 2.1 战斗累积状态（Java 端等价于 Rust ECS 资源）

| Rust 资源 | Java 等价结构 | 填充来源 | 报告用途 |
|---|---|---|---|
| `DamageLedger` | `Map<EntityId, List<DamageEvent>>` | `receiveDamagesOnShip` 解码 | 每人造成的总伤害（非自我玩家的唯一伤害来源） |
| `SelfStats.damage_stats` | `Map<WeaponCategory, DamageStatEntry>` | `receiveDamageStat` 解码（服务端权威） | 自我玩家按武器分项伤害 |
| `KillLog` | `List<KillRecord>` | `receiveVehicleDeath` 解码 | 击杀者→被杀者列表（frags）与死亡信息 |
| `MatchState` | `MatchState` 对象 | 见 2.2 | 胜负、时钟、战报JSON |
| `PlayerIndex` | `Map<EntityId, Player>` | `onArenaStateReceived` / `NewPlayerSpawnedInBattle` | 玩家列表 |
| `ChatLog` | `List<GameMessage>` | `onChatMessage` 解码 | 聊天记录 |
| `TeamScores` | `List<TeamScore>` | `state.missions.teamsScore` PropertyUpdate | 队伍比分 |
| `CapturedBuffs` | `List<CapturedBuff>` | 军备竞赛 Buff 捕获事件 | 已捕获 Buff |
| `CapturePointOrder` | `List<CapturePointState>` | 控制点组件状态 | 占领点 |
| `WeatherZoneOrder` | `List<LocalWeatherZone>` | InteractiveZone(type==5) | 局部天气 |
| `EntityIndex` | `Map<EntityId, EntityState>` | EntityCreate 等 | 战舰实体查找 |

### 2.2 MatchState 字段（来自 BattleLogic / BattleManager 实体）

| 字段 | 类型 | 来源 |
|---|---|---|
| `arena_id` | i64 | `onArenaStateReceived` 第一个参数 |
| `battle_start_clock` | f32 | 战斗阶段进入 `Waiting` 时的时钟 |
| `battle_end_clock` | f32 | 收到 `BattleEnd` 包时的时钟 |
| `battle_result_clock` | f32 | BattleLogic 属性 `battleResult` 被设置时的时钟（正赛结束） |
| `winning_team` | i8 (0/1/-1) | BattleLogic `battleResult.winnerTeamId`；**缺失时**兜底取 0x22 `battle_results.commonList.winner_team_id` |
| `finish_type` | Recognized<FinishType> | `BattleEnd` 包 / BattleLogic `battleResult.finishReason`；**缺失时**兜底取 0x22 `commonList.win_type_id`（`FINISH_REASONS`） |
| `match_finished` | bool | 收到 `BattleEnd` 包置 true；**缺失时**由 0x22 `battle_results` 兜底置 true |
| `battle_results` | Option<String> | 包类型 0x22 (`>=12.6.0`) 的完整 JSON 战报字符串 |

> **15.8 实测坑**：15.8.1 回放中 `onBattleEnd` 方法体不存在、BattleLogic 也没有 `battleResult` 属性，
> 整局只有 `battleStage` 属性。若仅依赖这两条路径，`winningTeam`/`matchFinished` 恒为初值，
> `match_result`/`finish_type` 输出 null。以 0x22 `BattleResults`（服务端权威结算）为兜底源即可修复。

### 2.3 每个玩家的战舰实体（ECS 组件 → Java EntityState）

| Rust 组件 | Java 等价 | 来源 |
|---|---|---|
| `VehicleState` (`VehicleProps`) | `VehicleProps` | Vehicle 实体全部属性（最后一次已知值） |
| `Captain` | `Param?` (船长定义) | EntityCreate 时的 `crewModifiersCompactParams.params_id` 解析，**之后永不刷新** |
| `GameId` | `EntityId` | 实体 ID |
| `BuildingState` | `BuildingState` | Building 实体 |

### 2.4 ReplayMeta（元数据 JSON）

`report_version` / `report_match_group` / `report_map_name` / `report_game_mode` / `report_game_type` / `max_duration` 均来自这里。

| 字段 | 用途 |
|---|---|
| `clientVersionFromExe` | 版本号，如 `"12,6,0,8854215"` |
| `matchGroup` | 匹配分组（可选，缺失→空串） |
| `mapName` | 地图 ID 名，如 `"map_labyrinth"` |
| `scenario` | 场景配置名 |
| `gameType` | 游戏类型字符串（可选） |
| `duration` | 最大时长（秒），即 `max_duration` |

### 2.5 游戏资源查询器（ResourceLoader）

| 方法 | 用途 |
|---|---|
| `game_param_by_id(shipId)` | 通过 shipId 解析战舰 `Param`（玩家对象需要） |
| `localized_name_from_id("IDS_...")` | 地图/场景的本地化显示名 |
| `Version.from_client_exe(v)` | 解析版本 |
| `BattleType.from_value(s, v)` | 游戏类型→枚举（带版本） |

### 2.6 预计算的派生输入

`into_report` 内部还会做三个预处理：

1. `damage_by_entity: Map<EntityId, Double>` — 把 `DamageLedger` 每个 aggressor 的所有 `DamageEvent.amount` 累加。
2. `authoritative_self_damage: Optional<Double>` — 只统计自我玩家 `damage_stats` 中 `category == Enemy` 的条目 `total` 之和；`damage_stats` 为空则 `None`。
3. `frags_by_killer` + `death_by_victim` — 从 `KillLog` 展开，见 §5.2。

---

## 3. 输出结构 BattleReport

以下字段与 Rust `BattleReport` 一一对应（§1 提到的「与原始 BattleController 输出字段集完全一致」）。

| 字段 | 类型 | 说明 |
|---|---|---|
| `arena_id` | i64 | 默认 0 |
| `self_player` | `Player` | 录制者玩家（必须存在，见 §7.3） |
| `version` | `Version` | 从 `clientVersionFromExe` |
| `map_name` | String | 本地化地图名 |
| `game_mode` | String | 本地化场景名 |
| `game_type` | `Recognized<BattleType>` | 游戏类型 |
| `match_group` | String | 匹配分组 |
| `players` | `List<Player>` | 全部玩家（含 self_player），每个都带 `VehicleEntity` |
| `game_chat` | `List<GameMessage>` | 聊天记录（到达顺序） |
| `battle_results` | `Optional<String>` | 原始战报 JSON |
| `frags` | `Map<Player, List<DeathInfo>>` | 击杀者→死亡记录 |
| `match_result` | `Optional<BattleResult>` | Win/Loss/Draw，见 §5.4 |
| `finish_type` | `Optional<Recognized<FinishType>>` | 结束方式 |
| `capture_points` | `List<CapturePointState>` | 按控制点索引序 |
| `buff_zones` | `Map<EntityId, BuffZoneState>` | 军备竞赛掉落区 |
| `captured_buffs` | `List<CapturedBuff>` | 到达顺序 |
| `team_scores` | `List<TeamScore>` | 按队伍索引序 |
| `buildings` | `List<BuildingEntity>` | 海岸炮台/堡垒等 |
| `local_weather_zones` | `List<LocalWeatherZone>` | 创建顺序 |
| `battle_start_clock` | `Optional<f32>` | 战斗开始时钟 |
| `self_damage_stats` | `List<DamageStatEntry>` | 自我玩家按武器伤害 |
| `active_consumables` | `Map<EntityId, List<ActiveConsumable>>` | 全船消耗品激活记录 |
| `max_duration` | u32 | 元数据 `duration` |
| `played_duration` | `Optional<f32>` | 正赛时长 |
| `extra_duration` | `Optional<f32>` | 正赛结束后到最后一包的时间 |

辅助方法（时钟换算，`GameClock` 与 `ElapsedClock` 互转）基于 `battle_start_clock`，Java 端等价实现即可。

---

## 4. 处理流程 (into_report)

```
into_report(self)
│
├─ 1. 伤害汇总
│    damage_by_entity ← 折叠 DamageLedger (每个 aggressor 求和)
│    authoritative_self_damage ← SelfStats 中 Enemy 类别 total 之和 (空→None)
│
├─ 2. KillLog 展开
│    frags_by_killer :  Map<killer, List<DeathInfo>>
│    death_by_victim :  Map<victim, DeathInfo>  (每个受害者的第一条，保证确定性)
│
├─ 3. 解析战报 JSON
│    parsed_battle_results ← MatchState.battle_results 字符串 → serde_json::Value
│    (playersPublicInfo 段用于补充每人的 results_info)
│    → Java 注：`BattleReport.VehicleEntity.results_info` 保留；`ReplayDumper` 装配层已移除
│      该节点输出（仅 `private_results_info` 进入 dumper 顶层 players）。
│
├─ 4. 构建最终 Player 列表
│    for each player in PlayerIndex:
│        vehicle = build_vehicle_entity(entity_id, db_id, damage_by_entity,
│                    authoritative_self_damage, is_self, death_by_victim,
│                    frags_by_killer, parsed_battle_results)
│        player.vehicle_entity = vehicle        (无战舰→None)
│
├─ 5. frags 关联到 Player 对象
│    frags: Map<Player, List<DeathInfo>>  ← 用 entity_id 在 players 里反查
│
├─ 6. 解析 self_player (找不到→panic，见 §7.3)
│
├─ 7. 时钟与时长
│    match_end = battle_result_clock ?? battle_end_clock
│    played_duration = end - start
│    extra_duration  = battle_end - match_end (仅当 end > match_end)
│
├─ 8. 胜负判定 match_result (见 §5.4)
│
├─ 9. 元数据字段
│    arena_id / version / match_group / map_name / game_mode / game_type
│    max_duration = meta.duration
│
└─ 10. 快照其余字段
     game_chat, self_damage_stats, buildings, capture_points,
     team_scores, captured_buffs, local_weather_zones, buff_zones,
     active_consumables
```

装配**顺序没有依赖**的各分支（1-3、9、10）可以任意先后；4-6 依赖 1-3；7 依赖 MatchState；8 依赖 6 和 MatchState。

---

## 5. 关键算法细节

### 5.1 伤害

```java
// DamageLedger: aggressor -> List<DamageEvent(amount)>
Map<EntityId, Double> damageByEntity = new HashMap<>();
for (var e : damageLedger.entrySet()) {
    double total = e.getValue().stream().mapToDouble(ev -> ev.amount).sum();
    damageByEntity.put(e.getKey(), total);
}

// 自我玩家权威伤害：只算 Enemy 类别
Optional<Double> authoritativeSelfDamage;
if (selfStats.damageStats.isEmpty()) {
    authoritativeSelfDamage = Optional.empty();
} else {
    authoritativeSelfDamage = Optional.of(
        selfStats.damageStats.values().stream()
            .filter(e -> e.category == DamageStatCategory.Enemy)
            .mapToDouble(e -> e.total).sum());
}
```

关键语义：`receiveDamageStat` 是**服务端权威**（覆盖 AoI 外看不见的持续伤害），优先采用；`DamageReceived` 事件只覆盖可见目标。**非自我玩家**没有服务端权威值，只能用 `damage_by_entity`（`receiveDamagesOnShip`）。

```java
// build_vehicle_entity 内：
double damage = isSelf
    ? authoritativeSelfDamage.orElseGet(() -> damageByEntity.getOrDefault(entityId, 0.0))
    : damageByEntity.getOrDefault(entityId, 0.0);
```

### 5.2 击杀与死亡

`KillLog` 里每个 `KillRecord { clock, killer, victim, cause }`：

```java
// 每个击杀者累积 frags（保留全部，含被击杀者被多次击沉的场景）
fragsByKiller.computeIfAbsent(kill.killer, k -> new ArrayList<>())
    .add(DeathInfo.from(kill));

// 每个受害者只保留第一条死亡（操作战重生时同一 victim 会多次出现，
// 取第一条保证与原始实现的确定性一致）
deathByVictim.putIfAbsent(kill.victim, DeathInfo.from(kill));
```

`DeathInfo` 构造（`DeathInfo::from(KillRecord)`）——**注意 30 秒偏移**：

```
time_lived = max(0, kill.clock - 30.0)   // TIME_UNTIL_GAME_START = 30s
killer     = kill.killer
cause      = kill.cause
```

`frags` 输出前要把 `Map<EntityId, List<DeathInfo>>` 反查成 `Map<Player, List<DeathInfo>>`（用 `players` 里 `entity_id` 匹配）。

### 5.3 战舰实体 VehicleEntity

```java
VehicleEntity {
    EntityId id;
    float visibilityChangedAt;      // 恒为 0.0
    VehicleProps props;             // 实体最后已知的战舰属性
    Param? captain;                 // EntityCreate 时冻结，永不刷新
    double damage;                  // §5.1
    DeathInfo? deathInfo;           // deathByVictim 查到则为该死亡
    JsonNode? resultsInfo;          // 战报 JSON playersPublicInfo[dbId]，见下
    List<DeathInfo> frags;          // fragsByKiller 查到则为该列表
}
```

`resultsInfo` 提取：

```java
JsonNode resultsInfo = parsedBattleResults
    .get("playersPublicInfo")       // 可能是 null
    .get(String.valueOf(dbId));     // 用 AccountId 字符串做 key
```

玩家无匹配战舰（掉线、无 EntityCreate 的机器人）→ `vehicle_entity = null`，**不是默认值**。

`captain` 的来源在 Rust 里是 `Captain` 组件 = `EntityCreate` 时的 `crewModifiersCompactParams.params_id` 解析出的 `Param`，`params_id == 0`（自我玩家常见）时为 `null`。

### 5.4 胜负判定

```java
// MatchState.match_finished 为 false（玩家中途离开）→ match_result = null
BattleResult? matchResult = null;
if (matchFinished) {
    int winning = winningTeam;            // 0/1 = 队伍, -1 = 平局
    if (winning == selfTeamId) {
        matchResult = BattleResult.WIN(winning);
    } else if (winning >= 0) {
        matchResult = BattleResult.LOSS(1);
    } else {
        matchResult = BattleResult.DRAW;
    }
}
```

`winningTeam` 来自 BattleLogic `battleResult` 属性（`MatchWinner::Team(t)` 或 `Draw`）。
当该属性缺失（15.8 实测）时，回退到 0x22 `battle_results` 的 `commonList.winner_team_id`
并把 `matchFinished` 置 true（`BattleWorld.handleBattleResults`）。

### 5.5 时钟与时长

```java
// match_end 优先用 battle_result_clock（battleResult 属性代表正赛法定结束）
// 若从未观察到 battleResult 包，回退到 BattleEnd 包时钟
float? matchEnd = battleResultClock ?? battleEndClock;

float? playedDuration = (battleStartClock != null && matchEnd != null)
    ? matchEnd - battleStartClock : null;

float? extraDuration = null;
if (matchEnd != null && battleEndClock != null && battleEndClock > matchEnd)
    extraDuration = battleEndClock - matchEnd;
```

### 5.6 建筑重建

Java 端维护 `Map<EntityId, BuildingState>`（或直接累积 `List<BuildingEntity>`）：

```java
BuildingEntity {
    EntityId id;           // GameId
    WorldPos position;
    boolean isAlive;
    boolean isHidden;
    boolean isSuppressed;
    int teamId;            // TeamId.raw() 转 i8
    GameParamId paramsId;
}
```

### 5.7 地图/场景本地化

```java
String mapName = localizedNameOrFallback("IDS_" + meta.mapName.toUpperCase(), meta.mapName);
String gameMode = localizedNameOrFallback("IDS_SCENARIO_" + meta.scenario.toUpperCase(), meta.scenario);
// 找不到本地化时回退到原始 ID 字符串（.unwrap_or_else）

BattleType gameType = BattleType.fromValue(meta.gameType, version);  // 空串→Unknown
```

---

## 6. Java 实现设计

### 6.1 类放置

```
com.wows.replay/
  ├── model/
  │   ├── BattleReport.java        ← 输出 POJO（只读 getter）
  │   ├── VehicleEntity.java
  │   ├── DeathInfo.java
  │   ├── DamageStatEntry.java
  │   ├── Player.java              ← 复用/扩展已有 Player
  │   ├── MatchResult.java         (enum: WIN/LOSS/DRAW)
  │   ├── PlayerStateData.java     ← 已有
  │   └── ... (CapturePointState 等已有)
  ├── state/
  │   ├── EntityManager.java       ← Layer 3 的状态容器（等价 ECS World）
  │   ├── MatchState.java          ← 等价 Rust MatchState 资源
  │   └── EntityState.java         ← 每个实体：VehicleProps/Captain/BuildingState...
  └── report/
      ├── BattleReportBuilder.java ← 核心装配逻辑（等价 into_report）
      └── BattleReport.java        ← 也可放这里，见下
```

### 6.2 核心入口签名

```java
public final class BattleReportBuilder {

    /** 所有累积状态的持有者（Layer 3 的输出）。 */
    private final EntityManager em;
    private final ReplayMeta meta;
    private final ResourceLoader resources;   // game_param_by_id / localized_name

    public BattleReport build() {
        // 1. 伤害汇总
        // 2. KillLog 展开
        // 3. 战报 JSON 解析
        // 4. 构建 players
        // 5. frags 关联
        // 6. self_player
        // 7-8. 时钟 / 胜负
        // 9-10. 元数据 + 快照其余字段
        return new BattleReport(...);
    }
}
```

Rust 侧因为是**消费式**（`into_report(self)`），资源与实体组件读取需要一次性。Java 里如果 `EntityManager` 之后还要用，可以让 builder 只读；要完全对齐 Rust 语义就 `build()` 后清空 `em`。

### 6.3 与「跳过 ECS」的关系

如果你按 `replay-parser-java-port.md` §9 的简化做法（只做 JSON 输出），没有实体状态管理，那么本层**大部分字段不可用**（`players`、`frags`、`buildings`、`capture_points`、`active_consumables` 等都需要累计状态）。

要产出完整 `BattleReport`，至少要在解码层累积（建议在 `EntityManager`）：

- `Map<EntityId, List<DamageEvent>>` — `receiveDamagesOnShip`
- `Map<WeaponCat, DamageStatEntry>` — `receiveDamageStat`
- `List<KillRecord>` — `receiveVehicleDeath`
- `List<GameMessage>` — `onChatMessage`
- `MatchState` — `onArenaStateReceived` + `BattleEnd` + BattleLogic 属性
- `List<TeamScore>` — `state.missions.teamsScore` PropertyUpdate；`List<CapturedBuff>` — `state.drop.picked` PropertyUpdate（由队伍捕获）
- `Map<EntityId, EntityState>` — EntityCreate + 各属性/方法
- 各 zone 列表 — 见 Layer 3

### 6.4 依赖

| 功能 | Java 库 |
|---|---|
| 战报 JSON 解析 (`playersPublicInfo`) | Jackson / Gson（解析失败→`Optional.empty()`，**不崩溃**） |
| 时间/时长 | `java.time.Duration` 或直接 `float` 秒数（对齐 Rust `f32` 语义，建议直接用 float） |
| 可空 | 推荐 `Optional`/`OptionalInt`/`OptionalDouble`，禁止哨兵值（`-1`/`0`/空串表示缺失） |

---

## 7. 边界情况与版本差异

### 7.1 玩家无战舰实体
掉线玩家、无 `EntityCreate` 的机器人 → `vehicle_entity = null`，报告里照常出现在 `players`，只是没有战舰数据。

### 7.2 战报 JSON 缺失
- 老版本（`< 12.6.0`）没有 0x22 战报包 → `battle_results = null`，`resultsInfo` 全部为 null。
- **击杀仍然可用**：frags 直接从 `KillLog` 无条件归因（Rust 注释：`Frags are attributed unconditionally so kills show on older replays that carry no post-battle results blob.`）。
- JSON 解析失败 → `parsedBattleResults = null`，不抛异常。

### 7.3 找不到自我玩家（必须失败）
`PlayerIndex` 里没有任何 `relation == Self` 的玩家时（**pre-0.9 老回放没有 roster RPC**），直接抛异常，错误信息明确说明原因：

> "could not resolve the recording (self) player: replay carries no roster RPC (pre-0.9 format)"

不要用默认值掩盖。

### 7.4 控制点缺索引
`CapturePointOrder` 用索引数组保存，缺索引位置填 `CapturePointState` 默认值，保证 `list.size() == maxIndex+1`。

### 7.5 天气/消耗品快照
- `active_consumables` 只收集 `active` 非空实体的记录（按实体 id 分组）。
- 天气区域顺序以创建顺序为准（`WeatherZoneOrder`），不要依赖实体 id 或 HashMap 迭代序。
- `consumable` 在 `>=15.2` 版本才有 `usage_params`，老版本为 null。

### 7.6 自我玩家伤害统计
`self_damage_stats` 输出的是**全部类别**的 `DamageStatEntry`（不只 Enemy），而权威伤害合计（`authoritative_self_damage`）只算 Enemy —— 两者用途不同，别混。

---

## 8. 验证方法

Rust 工作区有现成测试可参考（本层是无状态装配，测试友好）：

```bash
cargo test -p wows-battle-world report
```

### 8.1 单元验证清单

| 检查点 | 期望 |
|---|---|
| 自我玩家伤害 = 各 Enemy 条目 total 之和 | `match_result` 与 `battle_results` 战报 JSON 一致 |
| 每名玩家 `frags` 数量 | 与 `playersPublicInfo` 里的 `fragsCount` 一致 |
| `time_lived = clock - 30s` | 确认 30 秒偏移生效 |
| 中途离开（未收 `BattleEnd`） | `match_result = null`，`played_duration = null` |
| 无 0x22 战报的老版本 | 报告仍完整，`battle_results = null` |
| 同一 victim 多次 ShipDestroyed | `death_by_victim` 只取第一条 |

### 8.2 端到端
用同一份 `.wowsreplay` 分别跑 Rust `replay_dump` 和 Java 端，diff JSON。字段级一致即可；数值精度用 float 容差（±0.5）比较。

---

## 附录: 源码索引

| 内容 | Rust 源文件 |
|---|---|
| 装配逻辑 (into_report) | `crates/wows-battle-world/src/report.rs` |
| ECS 资源定义 | `crates/wows-battle-world/src/resources.rs` |
| 实体组件定义 | `crates/wows-battle-world/src/components.rs` |
| 读取辅助 (read-side queries) | `crates/wows-battle-world/src/read.rs` |
| BattleWorld 入口 | `crates/wows-battle-world/src/world.rs` |
| 值类型 (Player/VehicleEntity/DeathInfo/...) | `crates/wows-replays/src/analyzer/battle_controller/controller.rs` |
| 状态类型 (CapturePointState/.../KillRecord) | `crates/wows-replays/src/analyzer/battle_controller/state.rs` |
| PlayerStateData / DamageStatEntry | `crates/wows-replays/src/analyzer/decoder/decode.rs` |
| ReplayMeta | `crates/wows-replays/src/wowsreplay.rs` |
