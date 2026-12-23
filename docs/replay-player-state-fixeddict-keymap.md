# onArenaStateReceived 玩家状态 FixedDict 索引映射（key map）参考

> **目标受众**: 需要从零逆向 WG 客户端、动态生成玩家状态字段映射表的开发者。
> **覆盖范围**: `onArenaStateReceived` 玩家/机器人 pickle 字典的整数键 ↔ 字段名映射 —— 产生规则、各版本布局、字段清单、客户端来源。
> **基准实现**: Rust `wows-replays` 的 `PlayerStateData`（`player_key_map` / `bot_key_map`）与 Java `wows-replay-wg` 的 `PlayerStateData.keyMap*` / `botKeyMap28`。
> **本地参考仓库**: Rust 基准实现位于 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/wows-replays/src/analyzer/decoder/decode.rs`）；Java 实现在 `C:\Users\uuz\Documents\GitHub\wows-replay-wg`（`wows-replay-wg-core/src/main/java/com/shinoaki/wowsreplay/core/decode/PlayerStateData.java`）。

---

## 1. 背景与数据来源

`onArenaStateReceived` RPC（entity `Avatar` 的客户端方法）携带三个 pickle blob：`pre_battles_info`（队前信息）、**players**（玩家列表）、**bots**（机器人列表，旧版本无）。

每个玩家是一个 pickle 的**整数键字典**（`dict[int_key, value]`，pickle 序列化为 `[(key, value), ...]` 的 List of Tuples）。这个字典是客户端 BigWorld 的 **FixedDict** 序列化产物。

**关键规则（客户端行为）**：FixedDict 键**不是**字段名，而是**字段名按字母序排序后的序号**。客户端构建该共享数据结构时执行了 `enumerate(sorted(field_names))`：

```
index = 字段名在「该版本字段清单按字母升序排列」中的位置（从 0 开始）
```

因此**只要知道某一版本的字段清单，就能纯静态推导出整个映射表**——这也是逆向项目应当攻克的点。

回放本身只带整数键；字段名解析必须由解析器侧补齐（两套基准实现都是硬编码 + 按版本分发）。

---

## 2. 字段清单（0.11.11+，38 字段，玩家用）

以下 38 个字段名是 0.11.11+ 版本的完整字段清单（按字母序，与索引一一对应）：

```
accountDBID         antiAbuseEnabled    avatarId            camouflageInfo
clanColor           clanID              clanTag             crewParams
dogTag              fragsCount          friendlyFireEnabled id
invitationsEnabled  isAbuser            isAlive             isBot
isClientLoaded      isConnected         isHidden            isLeaver
isPreBattleOwner    isTShooter          keyTargetMarkers    killedBuildingsCount
maxHealth           name                playerMode          preBattleIdOnStart
preBattleSign       prebattleId         realm               shipComponents
shipConfigDump      shipId              shipParamsId        skinId
teamId              ttkStatus
```

按字母升序后的位置即索引（`accountDBID`=0 … `ttkStatus`=37）。

> 该字段清单与索引在 Rust 中由真实 0.12.8 回放逐字段验证过；`keyTargetMarkers` 的字母序位置在 `keyTargetMarkers` 与 `killedBuildingsCount` 之间（decode.rs 注释确认）。

---

## 3. 版本布局

索引随版本变化（WG 增删字段导致整体平移）。以下为玩家（human/`isBot=false`）各版本布局。

### 3.1 `0.11.11+` — 38 字段

| 索引 | 字段名 | 索引 | 字段名 | 索引 | 字段名 | 索引 | 字段名 |
|---:|---|---:|---|---:|---|---:|---|
| 0 | accountDBID | 10 | friendlyFireEnabled | 20 | isPreBattleOwner | 30 | realm |
| 1 | antiAbuseEnabled | 11 | id | 21 | isTShooter | 31 | shipComponents |
| 2 | avatarId | 12 | invitationsEnabled | 22 | keyTargetMarkers | 32 | shipConfigDump |
| 3 | camouflageInfo | 13 | isAbuser | 23 | killedBuildingsCount | 33 | shipId |
| 4 | clanColor | 14 | isAlive | 24 | maxHealth | 34 | shipParamsId |
| 5 | clanID | 15 | isBot | 25 | name | 35 | skinId |
| 6 | clanTag | 16 | isClientLoaded | 26 | playerMode | 36 | teamId |
| 7 | crewParams | 17 | isConnected | 27 | preBattleIdOnStart | 37 | ttkStatus |
| 8 | dogTag | 18 | isHidden | 28 | preBattleSign | | |
| 9 | fragsCount | 19 | isLeaver | 29 | prebattleId | | |

### 3.2 `0.10.9 – 0.11.10` — 37 字段

比 3.1 少了 `keyTargetMarkers`（22 之后的索引整体 -1）：

| 索引 | 字段名 | 索引 | 字段名 | 索引 | 字段名 |
|---:|---|---:|---|---:|---|
| 0 | accountDBID | 13 | isAbuser | 26 | preBattleIdOnStart |
| 1 | antiAbuseEnabled | 14 | isAlive | 27 | preBattleSign |
| 2 | avatarId | 15 | isBot | 28 | prebattleId |
| 3 | camouflageInfo | 16 | isClientLoaded | 29 | realm |
| 4 | clanColor | 17 | isConnected | 30 | shipComponents |
| 5 | clanID | 18 | isHidden | 31 | shipConfigDump |
| 6 | clanTag | 19 | isLeaver | 32 | shipId |
| 7 | crewParams | 20 | isPreBattleOwner | 33 | shipParamsId |
| 8 | dogTag | 21 | isTShooter | 34 | skinId |
| 9 | fragsCount | 22 | killedBuildingsCount | 35 | teamId |
| 10 | friendlyFireEnabled | 23 | maxHealth | 36 | ttkStatus |
| 11 | id | 24 | name | | |
| 12 | invitationsEnabled | 25 | playerMode | | |

### 3.3 `0.10.7 – 0.10.8` — 35 字段

无 `antiAbuseEnabled`、`shipComponents`、`keyTargetMarkers`：

| 索引 | 字段名 | 索引 | 字段名 | 索引 | 字段名 |
|---:|---|---:|---|---:|---|
| 0 | accountDBID | 12 | isAbuser | 24 | playerMode |
| 1 | avatarId | 13 | isAlive | 25 | preBattleIdOnStart |
| 2 | camouflageInfo | 14 | isBot | 26 | preBattleSign |
| 3 | clanColor | 15 | isClientLoaded | 27 | prebattleId |
| 4 | clanID | 16 | isConnected | 28 | realm |
| 5 | clanTag | 17 | isHidden | 29 | shipConfigDump |
| 6 | crewParams | 18 | isLeaver | 30 | shipId |
| 7 | dogTag | 19 | isPreBattleOwner | 31 | shipParamsId |
| 8 | fragsCount | 20 | isTShooter | 32 | skinId |
| 9 | friendlyFireEnabled | 21 | killedBuildingsCount | 33 | teamId |
| 10 | id | 22 | maxHealth | 34 | ttkStatus |
| 11 | invitationsEnabled | 23 | name | | |

### 3.4 `pre-0.10.7` — 34 字段

无 `isClientLoaded`（在 3.3 基础上 15 之后整体 -1）。此表由 0.9.10 真实回放的 player FixedDict 反推验证：

| 索引 | 字段名 | 索引 | 字段名 | 索引 | 字段名 |
|---:|---|---:|---|---:|---|
| 0 | accountDBID | 12 | isAbuser | 24 | preBattleIdOnStart |
| 1 | avatarId | 13 | isAlive | 25 | preBattleSign |
| 2 | camouflageInfo | 14 | isBot | 26 | prebattleId |
| 3 | clanColor | 15 | isConnected | 27 | realm |
| 4 | clanID | 16 | isHidden | 28 | shipConfigDump |
| 5 | clanTag | 17 | isLeaver | 29 | shipId |
| 6 | crewParams | 18 | isPreBattleOwner | 30 | shipParamsId |
| 7 | dogTag | 19 | isTShooter | 31 | skinId |
| 8 | fragsCount | 20 | killedBuildingsCount | 32 | teamId |
| 9 | friendlyFireEnabled | 21 | maxHealth | 33 | ttkStatus |
| 10 | id | 22 | name | | |
| 11 | invitationsEnabled | 23 | playerMode | | |

---

## 4. 机器人（bot）布局

机器人用**不同的（更小的）字段集**。0.12.8+ 的 bot 是独立布局 `botKeyMap28`（28 字段）；更早版本 bot 与玩家共用同一布局。

### 4.1 `0.12.8+` — 28 字段（bot 专用）

| 索引 | 字段名 | 索引 | 字段名 |
|---:|---|---:|---|
| 0 | accountDBID | 14 | isHidden |
| 1 | antiAbuseEnabled | 15 | isTShooter |
| 2 | camouflageInfo | 16 | keyTargetMarkers |
| 3 | clanColor | 17 | killedBuildingsCount |
| 4 | clanID | 18 | maxHealth |
| 5 | clanTag | 19 | name |
| 6 | crewParams | 20 | realm |
| 7 | dogTag | 21 | shipComponents |
| 8 | fragsCount | 22 | shipConfigDump |
| 9 | friendlyFireEnabled | 23 | shipId |
| 10 | id | 24 | shipParamsId |
| 11 | isAbuser | 25 | skinId |
| 12 | isAlive | 26 | teamId |
| 13 | isBot | 27 | ttkStatus |

> 注意 bot 布局里没有 `avatarId`/`prebattleId`/`isClientLoaded`/`isConnected` 等人类专属字段；`keyTargetMarkers`(16) 与 `killedBuildingsCount`(17) 的相邻位置同样是字母序的结果。

### 4.2 更早版本

bot 直接复用玩家布局（第 3 节），按版本分发。

---

## 5. 客户端来源（逆向项目切入点）

字段名清单来自**客户端 Python 脚本**中定义玩家状态共享数据结构的类/字典（`onArenaStateReceived` 的 players blob 由客户端序列化）。要点：

1. **`.def` 实体文件只声明了 `Blob` 参数**，不包含 blob 内部 player dict 的字段结构；字段结构在客户端 Python 脚本（`scripts/` 下，arena 玩家信息相关类）里。
2. 序列化时客户端把该 dict 的键按**字段名字母升序**重排并编号（`enumerate(sorted(...))`），即本 doc 的索引规则。
3. **逆向目标**：从对应版本客户端脚本里提取该玩家信息类的**完整字段清单**（含字段名），按字母排序后即可动态生成上述映射；再配合真实回放逐字段核对（Rust 已对 0.9.10 / 0.10.7 / 0.10.9 / 0.11.11 / 0.12.8 做过验证，见第 6 节测试）。
4. 跨版本差异通常表现为「某字段被加入/移除」导致的整体平移，可用 §3/§4 表格作为对照基准。

---

## 6. 基准实现与测试锚点

| 实现 | 位置 |
|---|---|
| Rust `player_key_map` / `bot_key_map` | `wows-toolkit/crates/wows-replays/src/analyzer/decoder/decode.rs:206` / `:384` |
| Rust key map 单测 | `decode.rs:2654`（`mod player_key_map_tests`，覆盖 0.9.10 / 0.10.7 / 0.10.9 / 0.11.11 vs 0.12.8） |
| Java `keyMap34/35/37/38` / `botKeyMap28` | `wows-replay-wg/wows-replay-wg-core/.../decode/PlayerStateData.java:191/234/277/318/359` |
| Java `playerKeyMap(version)` / `botKeyMap(version)` 分发 | `PlayerStateData.java:392` / `:400` |
| Rust 反推注释（pre-0.10.7） | `decode.rs:336-343` |

版本分发规则：

```
玩家:  >=0.11.11 → 38 字段；>=0.10.9 → 37；>=0.10.7 → 35；否则 34
机器人: >=0.12.8 → botKeyMap28；否则回退到玩家布局
```

---

## 7. 使用场景

- 解析器把玩家 pickle 的整数键翻译回字段名，供 `initial_state` / `raw_with_names` 输出（Java `PlayerStateData.rawWithNames()`、Rust `convert_raw_dict`）。
- 具名字段提取（`accountDBID`/`id`/`name`/`teamId`/`maxHealth`/…）依赖同一张表。
- 新版本客户端（> 0.11.11 玩家 / > 0.12.8 机器人）出现时，若字段增删，需重新按 §5 方法生成新表。
