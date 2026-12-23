# constants.json 使用清单（供瘦身参考）

> **目标**: 梳理 `wows-replay-wg` 项目实际消费了 `<live>/constants.json` 的哪些字段，
> 为后续精简 constants.json（去掉未用字段、缩小体积）提供依据。
> **加载入口**: `core/.../JsonConstantsProvider`（读整树到 `JsonNode`）+ `core/.../data/BattleResultsResolver`
> （经 `JsonConstantsProvider.root()` 直接读特定节）。

---

## 1. 结论速览

| 状态 | 键 | 消费处 |
|---|---|---|
| ✅ 必需 | `CONSUMABLE_IDS` | 消耗品 id→名（`consumableName`） |
| ✅ 必需 | `DEATH_REASONS`（+旧 `DEATH_REASON_NAME`） | 击杀死亡原因名（`deathReasonName`） |
| ✅ 必需 | `BATTLE_STAGES` | 战斗阶段名（`battleStageName`） |
| ✅ 必需 | `FINISH_TYPE` | 结束类型名（`finishTypeName`） |
| ✅ 必需 | `DAMAGE_STATS` | 伤害类别名（`damageStatCategoryName`） |
| ✅ 必需 | `RIBBONS` | 勋带 id→枚举名（`ribbonNames`，战斗时间线 ribbon_log 事件） |
| ✅ 必需 | `PLAYER_NUM_MEMBER_MAP` / `BOT_NUM_MEMBER_MAP` | arena 名册玩家/机器人成员字段索引（`playerMemberIndices`/`botMemberIndices`） |
| ⚠️ 已加载未消费 | `OBSERVER_NUM_MEMBER_MAP` | `observerMemberIndices` 已实现，观察者解析未接入 |
| ✅ 必需 | `COMMON_RESULTS` | 战报 commonList 字段名序（`resolveArray`） |
| ✅ 必需 | `CLIENT_PUBLIC_RESULTS_INDICES` | 战报 playersPublicInfo 索引 |
| ✅ 必需 | `CLIENT_VEH_INTERACTION_DETAILS` | 战报 interactions 字段名序 |
| ✅ 必需 | `PLAYER_PRIVATE_RESULTS_INDICES` | 战报 playersPrivateInfo/privateDataList（对象 + 扁平数组）索引 |
| ✅ 必需 | `BR_NESTED` | 战报私有结果嵌套子数组展开规则（`resolveNested`） |
| ✅ 必需 | `INIT_ECONOMICS` / `COMMON_ECONOMICS` / `SUBTOTAL_ECONOMICS` | BR_NESTED `sub_list` 指向的字段名序（`resolveNested` 展开经济结算） |
| ⚠️ 加载但无用 | `CAMERA_MODE` | `cameraModeName` 无调用方 |
| ❌ 完全未引用 | 其余所有键 | 见 §4 |

> 精简后只需保留上面 **16 个「必需」键**，即可维持当前全部功能（战报解析 + 私有收益嵌套展开 + 名册成员解析 + 勋带/消耗品/死亡原因/阶段/结束类型/伤害类别名称兜底）。
> 「加载但无用」的 `CAMERA_MODE` 是 `JsonConstantsProvider` 构造时预加载的死数据，可连同对应 getter 一起移除。

---

## 2. 必需键的消费路径

### 2.1 id→名称 兜底（`JsonConstantsProvider`）

| 键 | 加载 | getter | 生产调用链 |
|---|---|---|---|
| `CONSUMABLE_IDS` | `buildReverseLookup` | `consumableName(int)` | `ReplayDumper.buildGameEvents`（消耗品事件 icon/name 解析，`ReplayDumper.java:547`） |
| `DEATH_REASONS`（+旧 `DEATH_REASON_NAME`） | `buildDeathReasonMap` | `deathReasonName(int)` | `ReplayDumper.getData`（kill 事件 `cause_name`） |
| `BATTLE_STAGES` | `buildReverseLookup` | `battleStageName(int, Version)` | `GameConstants.battleStageName` ← `MinimapExtractor`/`MinimapMerger` |
| `FINISH_TYPE` | `buildReverseLookup` | `finishTypeName(int, Version)` | `GameConstants.finishTypeName` ← `BattleWorld`（battleResult.finishReason）/ `FinishType.fromRaw` |
| `DAMAGE_STATS` | `buildReverseLookup` | `damageStatCategoryName(int, Version)` | `GameConstants.damageStatCategoryName` ← `DamageStatCategory.fromRaw` |
| `RIBBONS` | `buildRibbonNames`（id→name 正向表） | `ribbonNames()` | `BattleWorld.handleRibbon`（战斗时间线 ribbon_log 事件 id→`RIBBON_X` 枚举名，未知 id 回退 `ribbon_<id>`；本地化显示文本暂不做） |
| `PLAYER_NUM_MEMBER_MAP` | `buildNameToIndex`（index→field 反转） | `playerMemberIndices()` | `PacketDecoder.parseStateList`/`parsePlayerList`（onArenaStateReceived / NewPlayerSpawned 名册玩家解析） |
| `BOT_NUM_MEMBER_MAP` | `buildNameToIndex`（index→field 反转） | `botMemberIndices()` | 同上（机器人名册，28 字段布局与玩家不同） |

> 注意：这些 `GameConstants` 静态表（`FINISH_TYPE_NAMES` / `BATTLE_STAGE_NAMES` / `DAMAGE_STAT_CATEGORY_NAMES`）
> 是**第一优先**；constants.json 只作版本漂移/新增 id 的兜底。对已知 id 而言，即使删掉这些键，输出名也不变。

### 2.2 战报位置数组→具名对象（`BattleResultsResolver.resolve`）

| 键 | 类型 | 用途 |
|---|---|---|
| `COMMON_RESULTS` | 字符串数组 | `commonList` 数组 → 对象（字段名序） |
| `CLIENT_PUBLIC_RESULTS_INDICES` | `{name: index}` 对象 | `playersPublicInfo` 每玩家数组 → 对象 |
| `CLIENT_VEH_INTERACTION_DETAILS` | 字符串数组 | `playersPublicInfo[*].interactions` 逐受害者数组 → 对象 |
| `PLAYER_PRIVATE_RESULTS_INDICES` | `{name: index}` 对象 | `playersPrivateInfo` / `privateDataList` → 具名对象：对象形态 `{db_id: [array]}` 逐玩家、扁平数组形态整体转一个 |
| `BR_NESTED` | `{PLAYER_PRIVATE_RESULTS: [{field, index, sub_list}, ...]}` | 私有结果嵌套子数组展开：`field` 对应字段若是数组，用 `sub_list` 指向的字段名序转具名对象（`resolveNested`） |
| `INIT_ECONOMICS` | 字符串数组 | `init_economics` 展开（5 字段：credits/credits_penalty/exp_penalty/exp/credits_compensation） |
| `COMMON_ECONOMICS` | 字符串数组 | `common_economics` 展开（32 字段：auto_repair_*/auto_load_*/倍率等） |
| `SUBTOTAL_ECONOMICS` | 字符串数组 | `subtotal_economics` 展开（6 字段：elite_exp/free_exp/ship_exp/credits/crew_exp/acc_level） |

> 说明：`resolve()` 只做顶层索引映射 + BR_NESTED 三层展开（15.7.0 实测只有
> `init_economics` / `common_economics` / `subtotal_economics` 三条规则）；`crew_dump`/`tasks` 等
> 无展开规则，保持原样输出。详细字段定义见 `docs/battle-results-private-data.md`。

> 冗余说明：constants.json 里同源的 `CLIENT_PUBLIC_RESULTS`、`PLAYER_PRIVATE_RESULTS`、
> `PLAYER_FULL_RESULTS`、`CLIENT_VEH_INTERACTION_DETAILS_INDICES`、`INIT_ECONOMICS_INDICES`、
> `COMMON_ECONOMICS_INDICES`、`SUBTOTAL_ECONOMICS_INDICES` 等**解析器不读**
> （解析器用 `_INDICES` 对象解析 players，用 `COMMON_RESULTS` / `CLIENT_VEH_INTERACTION_DETAILS` /
> `BR_NESTED` 指向的数组解析列表/嵌套）。

---

## 3. 加载但无调用方（死代码，可删）

`JsonConstantsProvider` 构造时预加载，但对应 getter 在整个工程无生产调用：

| 键 | getter | 说明 |
|---|---|---|
| `CAMERA_MODE` | `cameraModeName(int)` | 相机模式名；无调用方 |

另有 4 个 getter 定义了但**从未被调用**（瘦身时可一并移除接口默认方法与实现）：
`consumableIds()`、`finishTypeNames()`、`damageStatCategories()`、`battleStages()`。

---

## 4. 完全未引用的键（constants.json 有、工程从不用）

| 键 | 备注 |
|---|---|
| `GAME_MODES` | SPI `gameModeName(int)` 已移除；`game_mode` 直接取 `meta.scenario`（对标 Rust `report_game_mode`，本地化走 `IDS_SCENARIO_*` 而非本表）→ 该键实际无作用 |
| `BATTLE_TYPES` / `SHIP_TYPES` / `BATTLE_XML_ENUMS` / `UNIT_TYPES` | 未引用（战舰类型走 `wowsinfo.json` 的 `ships` 段，不走这里） |
| `OBSERVER_NUM_MEMBER_MAP` | ~~未引用~~ → 已实现 `observerMemberIndices()`（见 §1 ⚠️），观察者解析未接入 |
| `CLIENT_BUILDING_INTERACTION_DETAILS`（+`_INDICES`） | 建筑交互未解析 |
| `COMMON_ECONOMICS_INDICES` / `INIT_ECONOMICS_INDICES` / `SUBTOTAL_ECONOMICS_INDICES` | `{name: index}` 变体未引用（解析器用 `BR_NESTED` 指向的字段名序数组，不走 `_INDICES`） |
| `PLAYER_FULL_RESULTS`（+`_INDICES`） | 未引用（解析器用 `PLAYER_PRIVATE_RESULTS_INDICES`） |
| `CLIENT_PUBLIC_RESULTS` / `PLAYER_PRIVATE_RESULTS` | 原始 name 数组，解析器不用（见 §2.2 冗余说明） |
| `COMMON_RESULTS_INDICES` | 未引用（解析器用 `COMMON_RESULTS` 数组） |
| `SHARED_DATA_CONSTANTS` / `VERSION` | 未引用 |

---

## 5. 外部依赖注意（15.7 已踩坑）

`constants.json` 由**外部工具**生成（`wows-sandbox-buildConstantsBy-wows-toolkit` 的 `build_constants.py`，
从 WG 客户端 `scripts.zip` 反编译抽取）。该工具输出不完整时，本工程会静默退化：

- **15.7.0.0.13015811** 实测：`CLIENT_PUBLIC_RESULTS_INDICES` / `PLAYER_PRIVATE_RESULTS_INDICES` 为空 `{}`，
  `COMMON_RESULTS` / `CLIENT_PUBLIC_RESULTS` / `CLIENT_VEH_INTERACTION_DETAILS` / `PLAYER_PRIVATE_RESULTS` /
  `PLAYER_FULL_RESULTS` 为空 `[]`，且 `FINISH_TYPE` / `CAMERA_MODE` 整键缺失。
  → 直接后果：`battle_results.playersPublicInfo` / `playersPrivateInfo` / `commonList` 解析为空
  （`BattleResultsResolver` 拿到空索引映射 → 输出空对象）。
  → 根因在外部生成器，不在本工程解析代码。

> 排查提示：遇到「battle_results 某节点空」先检查该版本 constants.json 的
> `COMMON_RESULTS` / `CLIENT_PUBLIC_RESULTS_INDICES` / `CLIENT_VEH_INTERACTION_DETAILS` /
> `PLAYER_PRIVATE_RESULTS_INDICES` / `BR_NESTED`（含 `INIT_ECONOMICS` / `COMMON_ECONOMICS` / `SUBTOTAL_ECONOMICS`）
> 是否为空，再考虑是否是解析器问题。

### 5.1 名册字段漂移（15.10 已踩坑）

arena 名册（`onArenaStateReceived` 的 playersStates/botsStates）是按字段名排序的 FixedDict，
WG 每次增删字段都会让 `PLAYER_NUM_MEMBER_MAP` / `BOT_NUM_MEMBER_MAP` 的索引整体后移：

| 版本 | 变化 | 位置 |
|---|---|---|
| 15.9 | 新增 `shipFrags` | 玩家 33（`shipConfigDump` 与 `shipId` 之间） |
| 15.10 | 新增 1 个布尔字段 | 玩家 11（`friendlyFireEnabled` 与 `id` 之间）、机器人 10 |

15.10 实测：玩家名册 40 字段、机器人名册 30 字段。若继续用 15.9 的常量（39/29），
`id` 会读到那个布尔值、`teamId` 会读到 `skinId`、`shipId` 读到 0，于是：

- 玩家全部没有队伍/血量，`account_id` 退化成 meta id；
- 机器人全部进不了世界（Bravo 队 0 人）；
- 前端按 `account_id` 去 `battle_results.playersPublicInfo` 取伤害/经验/点亮，全部落空 → 全 0。

**排查方式（已内置日志）**：`PacketDecoder#checkRosterLayout` 会在首次解析名册时比对
「常量字段数 vs 回放字段数」，不一致直接 WARN/ERROR 并带上版本号；`GameDataCache` 缺少
`constants.json`、`BattleResultsResolver` 缺少战报字段名时也会显式报错。

**修复**：用该版本 `scripts.zip` 重新跑 `build_constants.py`，不要复用旧版本 constants.json。
