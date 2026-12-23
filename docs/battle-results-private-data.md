# 战报私有收益数据（playersPrivateInfo / privateDataList）详解

> **覆盖范围**: `battle_results`（0x22 包）里**录制玩家自己的私有结算数据**——银币/经验/消耗品/舰长/排位/任务等
> 服务器只下发给录制者本人的那部分。对应 Java `BattleResultsResolver` 解析的 `playersPrivateInfo` / `privateDataList` 节点。
> **参考实现**: Rust `wows-toolkit`（`wowsunpack/battle_results.rs` + `replay-dumper/pipeline.rs`）、
> Python `replays_unpack`（`battle_results.py` + 各版本 `constants.py`）。

---

## 1. 数据来源与两种形态

| 项 | 说明 |
|---|---|
| 来源 | `battle_results` JSON（0x22 包，>= 12.6.0 才有） |
| 旧版形态 | `playersPrivateInfo` = `{ db_id: [位置数组], ... }`，按账号分组 |
| 新版形态 | `privateDataList` = `[v0, v1, ...]` **扁平数组**（录制玩家自己的数据，无 db_id 键；WG 把 key 改名） |
| 覆盖范围 | **只有录制者**有私有收益；其他玩家服务器不下发经济数据 |
| 输出 | 战报顶层 `playersPrivateInfo` = `{ db_id: 具名对象 }`（多视角合并时按 db_id 归并，主视角优先） |

> 实测（15.7.0）：`privateDataList` 是扁平数组，`playersPrivateInfo` 不存在。

## 2. 解析链路（三套实现对照）

| 实现 | 位置 | 顶层解析（数组→具名对象） | 嵌套子结构展开 |
|---|---|---|---|
| Rust `wows-toolkit` | `wowsunpack/battle_results.rs` + `replay-dumper/pipeline.rs` | `PLAYER_PRIVATE_RESULTS_INDICES` | ✅ `BR_NESTED/PLAYER_PRIVATE_RESULTS`（pipeline.rs `resolved_private`） |
| Python `replays_unpack` | `battle_results.py::unpackPlayerPrivateRes` | `PLAYER_PRIVATE_RESULTS` 元组 `listToDict` | ✅ `INIT_ECONOMICS` / `COMMON_ECONOMICS` / `SUBTOTAL_ECONOMICS` |
| Java `wows-replay-wg` | `core/data/BattleResultsResolver.resolve()` | `PLAYER_PRIVATE_RESULTS_INDICES`（兼容对象/扁平两形态） | ❌ 未展开（BR_NESTED 未接入，`crew_dump`/`tasks` 等按原样输出） |

常量来源：`constants.json` 的 `PLAYER_PRIVATE_RESULTS_INDICES`（name→index 映射）；
Rust 的 `resolve_battle_results` 只处理对象形态（扁平数组跳过，注释 `kept as-is`），
扁平数组的解析在 `pipeline.rs` 单独做并挂到 `self_player.db_id` 名下。

## 3. 字段总表（15.7.0，54 个，按索引）

数据源：本地 `data-15.7.0.0.13015811/live/constants.json` 的 `PLAYER_PRIVATE_RESULTS_INDICES`；
类型/含义结合实测样例（见 §7）与 `replays_unpack` 字段表。

| idx | 字段 | 实测类型 | 含义 |
|---|---|---|---|
| 0 | `team_id` | int | 队伍 id |
| 1 | `killer_db_id` | int | 击杀者账号 id（0=无） |
| 2 | `killer_building_id` | int | 击杀者建筑 id |
| 3 | `killer_building_params` | int | 击杀者建筑 params id |
| 4 | `premium_type` | int | 高级账号类型（0=无，实测 2） |
| 5 | `account_prev_tier` | int | 上赛季段位（实测 17） |
| 6 | `account_points_prev` | int | 上赛季积分（实测 16187） |
| 7 | `init_economics` | array[5] | 初始经济结算（§4.1） |
| 8 | `common_economics` | array[32] | 通用经济结算（§4.2） |
| 9 | `subtotal_economics` | array[6] | 分类经济小计（§4.3） |
| 10 | `globalboosts_mods` | object | 全局加成倍率 `{crewExpFactor, expFactor, creditsFactor}` |
| 11 | `tasks` | object | 任务进度 `{task_id: 任务详情}`（§4.5） |
| 12 | `epics` | object | 史诗任务进度 |
| 13 | `chains` | object | 任务链 |
| 14 | `sse_bonuses` | object | SSE（服务器端加成）加成 |
| 15 | `campaign_tasks` | object | 战役任务 |
| 16 | `bonus_tags` | array | 加成标记列表 |
| 17 | `ship_aces` | object | 舰船王牌（个人战绩牌） |
| 18 | `strategic_actions` | object | 战略行动 |
| 19 | `survey_info` | null/object | 问卷信息 |
| 20 | `rank_battles_season_id` | int | 排位赛季 id |
| 21 | `rank_stars_old` | int | 排位星星（战前） |
| 22 | `rank_stars_gained` | int | 排位星星（本场获得） |
| 23 | `rank_stars_new` | int | 排位星星（战后） |
| 24 | `rank_old` | int | 排位段位（战前） |
| 25 | `rank_new` | int | 排位段位（战后） |
| 26 | `rank_league` | int | 排位联赛 |
| 27 | `rank_victories_old` | int | 排位胜利数（战前） |
| 28 | `rank_victories_new` | int | 排位胜利数（战后） |
| 29 | `rank_victory_rewards` | array | 排位胜利奖励列表 |
| 30 | `first_rank_rewards` | array | 首个段位奖励 |
| 31 | `rank_qualification_rewards` | array | 排位定级奖励 |
| 32 | `fast_rank_qualification_rewards` | array | 快速定级奖励 |
| 33 | `rank_victory_rewards_progress` | int | 排位胜利奖励进度 |
| 34 | `battles_to_clean_abuse` | int | 清除滥用标记所需战斗数 |
| 35 | `abuser_status` | int | 滥用者状态 |
| 36 | `abuser_cleaned` | int | 是否已清除滥用 |
| 37 | `is_afk` | bool | 挂机标记 |
| 38 | `is_leaver` | bool | 中途退出标记 |
| 39 | `is_tshooter` | bool | 团队伤害标记 |
| 40 | `is_complained` | bool | 被举报标记 |
| 41 | `is_griefer` | bool | 恶意玩家标记 |
| 42 | `is_ineffective` | bool | 无效玩家标记 |
| 43 | `crew_dump` | array[12] | 舰长数据 dump（§4.4） |
| 44 | `pve_details` | object | PvE 行动详情 |
| 45 | `arc_details` | object | 军备竞赛（Arms Race）详情 |
| 46 | `bonus_currency` | object | 奖励货币 |
| 47 | `isMercenary` | bool | 是否雇佣兵 |
| 48 | `teamLadder` | int | 队伍天梯段位（实测 2） |
| 49 | `event_hub_rewards` | array | 活动中心奖励 |
| 50 | `event_hub_next_rewards` | array | 活动中心下一档奖励 |
| 51 | `event_hub_next_points` | int | 活动中心下一档分数 |
| 52 | `mastery_sign` | null/int | 精通徽记 |
| 53 | `statist_achievements` | array | 统计数据成就列表 |

## 4. 嵌套子结构

### 4.1 `init_economics`（INIT_ECONOMICS，5 字段）

| idx | 字段 | 含义 |
|---|---|---|
| 0 | `credits` | 银币收入 |
| 1 | `credits_penalty` | 银币惩罚（如团队伤害扣款） |
| 2 | `exp_penalty` | 经验惩罚 |
| 3 | `exp` | 基础经验 |
| 4 | `credits_compensation` | 银币补偿 |

### 4.2 `common_economics`（COMMON_ECONOMICS，32 字段）

| idx | 字段 | 含义 |
|---|---|---|
| 0 | `auto_repair_list` | 自动修理列表 |
| 1 | `auto_repair_credits` | 自动修理费 |
| 2 | `auto_repair_factor` | 自动修理倍率 |
| 3 | `auto_load_list` | 自动补给（弹药）列表 |
| 4 | `auto_load_credits` | 自动补给费 |
| 5 | `auto_camo_credits` | 自动涂装费（银币） |
| 6 | `auto_camo_gold` | 自动涂装费（金币） |
| 7 | `auto_camo_list` | 自动涂装列表 |
| 8 | `auto_signals_list` | 自动信号旗列表 |
| 9 | `auto_signals_credits` | 自动信号旗费 |
| 10 | `auto_boost_list` | 自动加成列表 |
| 11 | `auto_boost_credits` | 自动加成费 |
| 12 | `auto_boost_gold` | 自动加成费（金币） |
| 13 | `deficit_list` | 欠费列表 |
| 14 | `ship_service_enabled` | 舰船维护开关 |
| 15 | `credits_enabled` | 银币结算开关 |
| 16 | `exp_enabled` | 经验结算开关 |
| 17 | `crew_exp_enabled` | 舰长经验开关 |
| 18 | `free_exp_enabled` | 全局经验开关 |
| 19 | `acc_points_enabled` | 账号积分开关 |
| 20 | `clan_supply_bonuses_enabled` | 军团补给加成开关 |
| 21 | `free_exp_factor` | 全局经验倍率 |
| 22 | `premium_credits_factor` | 高账银币倍率 |
| 23 | `premium_exp_factor` | 高账经验倍率 |
| 24 | `wows_premium_credits_factor` | WoWS 高账银币倍率 |
| 25 | `wows_premium_exp_factor` | WoWS 高账经验倍率 |
| 26 | `camo_applied` | 是否应用涂装 |
| 27 | `signals_applied` | 是否应用信号旗（12.7 无此字段） |
| 28 | `boost_applied` | 是否应用加成 |
| 29 | `serve_applied` | 是否应用补给 |
| 30 | `aogas_factor` | 舰长学院（AOGAS）倍率 |
| 31 | `aogas_online` | 舰长学院在线时间戳 |

### 4.3 `subtotal_economics`（SUBTOTAL_ECONOMICS，6 字段）

数组元素顺序 = 6 个分类，每个元素是 `{sse: [], base: [], mod: []}` 加成桶
（`sse`=SSE 加成、`base`=基础加成、`mod`=模块/消耗品加成；桶内元素形如
`[id 或 IDS_ 名, 倍率, 是否生效, 0]`，如 `["CLAN_SUPPLY_BONUS", 0.5, true, 0]` 或 `[4251971504, 3.0, true, 0]`）。

| idx | 字段 | 含义 |
|---|---|---|
| 0 | `elite_exp` | 精英经验 |
| 1 | `free_exp` | 全局经验 |
| 2 | `ship_exp` | 舰船经验 |
| 3 | `credits` | 银币 |
| 4 | `crew_exp` | 舰长经验 |
| 5 | `acc_level` | 账号等级 |

### 4.4 `crew_dump`（CREW_DUMP_FILEDS_INDICIES，12 字段）

来源：`replays_unpack/.../12_7_0/constants.py::CREW_DUMP_FILEDS_INDICIES`（`BattleResultsSystem.ClientCrew.DUMP_FIELDS_INDICES`）。

| idx | 字段 | 实测值（15.7.0） |
|---|---|---|
| 0 | `id` | 1052 |
| 1 | `paramsId` | 3768756016 |
| 2 | `name` | "\u000126\u000327"（IDS 拼接名） |
| 3 | `experience` | 0 |
| 4 | `level` | 20 |
| 5 | `skills` | 6 舰种技能 id 数组 `[[],[3,5,7,12,23,42,44],...]` |
| 6 | `specialization` | 3530503632（舰种 params id） |
| 7 | `guiAppearance` | 28 |
| 8 | `adaptationExperiencePenalty` | 0 |
| 9 | `adaptationExperienceEarned` | 0 |
| 10 | `retrainingType` | 0 |
| 11 | `vanities` | [0,0,0,0] |

### 4.5 `tasks`

对象：`{ task_id: {count, rewards, reduceModifierApplied, tag, progress, conditions, conditionsProgress, desc} }`，
键即任务 id（如 `PRT_157_1_task_q016`）。`desc` 含任务名/奖励/链接等；`conditions` 为条件树。

## 5. BR_NESTED（constants.json 嵌套展开规则）

15.7.0 实测只有 3 条（`BR_NESTED/PLAYER_PRIVATE_RESULTS`）：

| field | index | sub_list | sub_fields |
|---|---|---|---|
| `init_economics` | 7 | `INIT_ECONOMICS` | 5 字段（§4.1） |
| `common_economics` | 8 | `COMMON_ECONOMICS` | 32 字段（§4.2） |
| `subtotal_economics` | 9 | `SUBTOTAL_ECONOMICS` | 6 字段（§4.3） |

> `crew_dump`/`tasks` 等在 15.7.0 的 BR_NESTED 中**没有**展开规则，保持原样输出。

## 6. 版本差异

| 版本 | PLAYER_PRIVATE_RESULTS 字段数 | 说明 |
|---|---|---|
| 12.7.0 | 47 | 无 `sse_bonuses` / `strategic_actions` / `event_hub_rewards` / `event_hub_next_rewards` / `event_hub_next_points` / `mastery_sign` / `statist_achievements` |
| 15.2/15.3/15.4+ | 54 | 新增上述 7 个字段（含 `statist_achievements`），`teamLadder` 之后追加 |
| COMMON_ECONOMICS | 12.7：29 字段 | 15.4+ 新增 `signals_applied`（共 32 字段） |

> 字段序按版本变化，务必以当版本 `PLAYER_PRIVATE_RESULTS_INDICES` 为准；索引漂移时
> 用错误的旧索引解析会产生错位（但不会崩溃）。

## 7. 实测样例（15.7.0 超测房，录制者）

```json
{
  "team_id": 1, "killer_db_id": 3002022769, "killer_building_id": 0, "killer_building_params": 0,
  "premium_type": 2, "account_prev_tier": 17, "account_points_prev": 16187,
  "init_economics": [280898, 0, 0, 1734, 0],
  "common_economics": [[["IDS_SSE_REPAIR_DISCOUNT", 0.0, true, 0], ...], 51000, 0.85, [[119, 23800], ...], 23800, 0, 0, [], [], 0, [], 0, 0, [], true, true, true, true, true, true, true, 0.1, 1.5, 1.5, 1.5, 1.65, true, true, true, true, 1.0, 1.786773070746811E9],
  "globalboosts_mods": { "crewExpFactor": 1.1, "expFactor": 1.05, "creditsFactor": 1.05 },
  "tasks": { "PRT_157_VT_1": { "count": [0, 0], "rewards": [...], "tag": "ST_ships", "progress": [[0.2222222222222222, 0.027777777777777776]], "conditions": [...], "desc": {...} } },
  "crew_dump": [1052, 3768756016, "\u000126\u000327", 0, 20, [[], [3, 5, 7, 12, 23, 42, 44], [], [], [], []], 3530503632, 28, 0, 0, 0, [0, 0, 0, 0]],
  "is_afk": false, "is_leaver": false, "is_tshooter": false, "is_complained": false, "is_griefer": false, "is_ineffective": false,
  "statist_achievements": [], "mastery_sign": null, "teamLadder": 2, "event_hub_rewards": [], "event_hub_next_rewards": [], "event_hub_next_points": 0,
  "pve_details": {}, "arc_details": {}, "bonus_currency": {}, "epics": {}, "chains": {}, "sse_bonuses": {}, "campaign_tasks": {}, "ship_aces": {}, "strategic_actions": {}
}
```

## 8. 注意事项

- 只有录制者有自己的私有收益；其他玩家的 `playersPrivateInfo` 不存在（服务器不下发）。
- `< 12.6.0` 旧回放没有 0x22 BattleResults 包，`privateDataList` / `playersPrivateInfo` 不会出现。
- 无 constants.json（或 `PLAYER_PRIVATE_RESULTS_INDICES` 为空）时保持**原始位置数组**，不可读。
- 外部 constants 生成器缺陷排查：15.7.0 曾出现 `PLAYER_PRIVATE_RESULTS_INDICES` 为空 `{}` 的 dump
  （见 `docs/constants-json-usage.md` §5），导致 `battle_results` 私有节点解析为空对象——先查 constants.json 再怀疑解析器。
- 多视角合并时按 db_id 归并，主 replay > 先传入的 alt replay（Rust `resolved_private` 的
  `merged.entry(db_id).or_insert(val)` 语义）。
