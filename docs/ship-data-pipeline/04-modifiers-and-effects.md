# 04 · modifier 数据源与选项表（当前实现）

> 归属：`wows-replay-wg-shipdata/build/`（数据源提取）、`ttx.ModifierBundle`、`emit.*` 的 meta 契约
> 相关：[05 产物契约](./05-output-contract.md) · [03 卡面引擎](./03-ttx-engine.md) · [09 进度与交接](./09-progress-and-handoff.md)

## 0. 边界：shipdata 只提供数据源

- shipdata 产出的是**数据源**：选项（升级品 / 舰长技能 / 信号旗 / 战役天赋）+ 每个选项的 modifier（name / value 或 speciesValues）+ 折叠用的 op/base（`modifier-meta.json`）+ 技能的非数值控制项（`equipment.skills[].traits`）+ 其余全局表（skill-grid / tech-tree / commanders）。
- **「某个选择 → 加成 → 卡面」的计算本库不负责（不实现）**：本库只提供上面的数据源；折叠、应用与 build 求解都不做。
- `out/ships/<id>.json` 是 **stock 卡**：`ttx.Orchestrator.shipStats(ship, index)` 全部走 `ModifierBundle.identity()`（无玩家选择）。引擎重载仍接受 `ModifierBundle`（`Orchestrator.shipStats(ship, selection, bundle, level, index)`、`Derived.core(...)`），外部算好 bundle 后可复用公式层。
- `ttx.FormulaLedger`（33 条）是代码内台账：每条公式读哪些 modifier 名、摘要与参考实现位置。

---

## 1. 数据源一览（`meta/*.json`）

| 文件 | 内容（15.10 实测） | 生产者 |
|---|---|---|
| `meta/equipment.json` | `modernizations[]` 136 + `skills[]` 82（含 `traits`） | `build.OptionExtractor` |
| `meta/signals.json` | 信号旗 14 | 同上 |
| `meta/talents.json` | 传奇舰长天赋 33 token | 同上 |
| `meta/commanders.json` | 舰长 670 | 同上 |
| `meta/skill-grid.json` | 技能树格位布局（5 布局） | `build.SkillGrid` |
| `meta/tech-tree.json` | 科技树（1246 ships / 66 (nation,species) / 14 nation） | `build.TechTree` |
| `meta/modifier-meta.json` | 565 个 modifier 的 op/base + 展示字段 | `build.ModifierCatalog` |

编译期审计：选项里出现、但 catalog 未登记的 modifier 名 → `api.CompileReport.unknownModifiers` / `Manifest.Report.unknownModifiers`（15.10 全量 17 个）。未知名字不写 meta、不进 bundle。

---

## 2. modifier 的形态与语义（供消费方折叠用）

### 2.1 `ModifierValue`：value / speciesValues

- 所有舰种同值 → `{"name":"GMShotDelay","value":0.88}`；
- 按舰种不同 → `{"name":"GMRotationSpeed","speciesValues":{"AirCarrier":0.87,…,"Submarine":0.87}}`（缺的列不写、`value` 省略）；六列全相同也归一成 `value`。
- 按舰种取值：`Ship.species()` 的列名（AirCarrier / Auxiliary / Battleship / Cruiser / Destroyer / Submarine）。该舰种缺列 → 该条贡献**跳过**，不拿 1.0 / 0.0 冒充。
- `excludedConsumables` / `fireResistanceEnabled` 是 modifier dict 里的**同级控制键**（不是 modifier），`parseModifiers` 跳过它们 → 见 `Skill.traits`（§2.2）。

### 2.2 `equipment.skills[].traits`

```java
public record SkillTraits(List<String> reloadExcludedConsumables, Boolean mergesFireZones) {}
```

- `reloadExcludedConsumables` ← 技能 `excludedConsumables`：`reloadFactor` 不作用的消耗品类型（如 `["crashCrew","regenCrew"]`）。
- `mergesFireZones` ← 技能 `fireResistanceEnabled`：防火专家，起火点减 1。
- 都没有 → `traits` 省略。15.10 仅 2 个技能带：`ConsumablesReload` → `{"reloadExcludedConsumables":["crashCrew","regenCrew"]}`；`DefenceFireProbability` → `{"mergesFireZones":true}`。

### 2.3 折叠规则 op / base（`modifier-meta.json`）

`{"schema":1,"modifiers":{name → {op, base, measure?, digits?, positive?, titleKey?}}}`

```jsonc
{
  "schema": 1,
  "modifiers": {
    "GMMaxDist":       { "op": "mul", "base": 1.0, "measure": "percent", "digits": 1, "positive": true },
    "GMShotDelay":     { "op": "mul", "base": 1.0, "measure": "percent", "digits": 1, "positive": false },
    "healthPerLevel":  { "op": "add", "base": 0.0, "measure": "none",    "digits": 1, "positive": true },
    "torpedoSpeedBonus": { "op": "add", "base": 0.0, "measure": "knotsShort", "digits": 1, "positive": true },
    "GMMaxDistAbsoluteCap": { "op": "min", "base": 9999999.0 }
  }
}
```

- `op ∈ mul | add | min | max`；`base` 是恒等值（mul → 1.0、add → 0.0、min/max → 客户端默认值）。同名多来源：mul 连乘、add 累加、min/max 取极值。
- `measure` / `digits` / `positive` / `titleKey` 是**展示字段**：`digits` = round_digits；`positive` 只染色、不决定符号；`measure` 词表：`percent / second / kilometer / knotsShort / degreeSecond / unitsSecond / meter / none / shipIcons`。
- 分类来源：客户端 `MODIFIER_SETTINGS` 的 `baseValue`（1.0 → mul，0.0 → add）＋显式缺口清单 / caps 清单、以及 Java 补的 `GMSigmaCount` → mul（客户端表缺该条）。**不按名字后缀猜**。catalog 共 565 名。
- 产出集合 = 选项里出现过的 modifier 名 ∪ 公式读取的 63 个名字；`hidden=true` 的条目也收 catalog（能分类，`titleKey` 可为 null）；catalog 外的名字只进 `unknownModifiers`，不写 meta。
- 自检：出现过的名字都必须能在 catalog 分类（`ContractCheck` 断言「出现过的名字都在 modifier-meta 内」）。
- `max` 类暂无实际名字（`GMMaxDistAbsoluteCap` 是 `min`）。
- `reloadFactor` 不在 `MODIFIER_SETTINGS` 表里（靠缺口清单分类），不进展示元数据示例。

### 2.4 `triggers`（只描述，不计算）

- `emit.Trigger(kind, key?, descKey?)`，`kind ∈ binary|stacking|heat|healthScaled`。
- 由 `CrewSkill.logicTrigger` 映射：`triggerType` / `triggerDescIds` → `descKey`（原始 IDS key；缺省 `IDS_SKILL_TRIGGER_<TRIGGER_TYPE>`）；`countToModifier` 非空 → `stacking`；`heatInterpolator` 非空 → `heat`；`healthFactor` / `lastChanceReloadCoefficient*` → `healthScaled`；其余 → `binary`。`key` = triggerType（没有则 skill key）。
- `Skill.modifiers` 只放技能顶层的常驻 modifiers；`LogicTrigger.modifiers` / `countToModifier` 等触发后才有的加成**不进 modifiers**，进 `Skill.triggered`（05 §5.2）；`heatInterpolator` 只体现在 `triggers.kind`。
- 15.10：21 个技能带 trigger（binary 16 / healthScaled 2 / heat 1 / stacking 2）。
- `talents.json.triggers`：`Trigger(kind="binary", key=activator type, descKey=null)`。

### 2.5 升级品适用范围 `appliesTo`（`isModApplicable` 同语义）

`AppliesTo(ships, excludes, shipTypes, tiers, nations, groups)`。客户端语义（`ship.name` 为内部名 `PASB017_Montana_1945`，tier=`ship.tier()`）：

```text
if excludes contains ship.name            -> false
inShips = ships contains ship.name
if group     not in group       -> return inShips
if nation    not in nation      -> return inShips
if shiptype  not in shiptype    -> return inShips
return shiplevel contains tier || inShips
```

- **空列表 ≠ 匹配全部**：空列表时成员判断为 false → 落到 `return inShips`；全空且不在 `ships` → 谁都不适用。
- 前端只凭 `appliesTo` 过滤时要按同一顺序（`OptionExtractor.isModApplicable(Ship, Modernization)`）。
- 判定只用于「这艘船能不能装」；`Orchestrator` 不校验 `appliesTo`（测试可绕过）。

### 2.6 `FormulaLedger` 与引擎读取的 63 个 modifier 名

- `ttx.FormulaLedger.ENTRIES` 33 条：`FormulaId` / summary / `modifiers`（该公式读的名字）/ reference（Rust/客户端出处）。完整清单见代码。
- 公式读取侧（`coef(…)` / `bonus(…)` / `cap(…)`）共 63 个名字：61 个直接读取 + `GMPenetrationCoeffHE` / `GSPenetrationCoeffHE`（经变量传入）。它们全部能在 catalog 分类（`ModifierCatalogTest` 锁定）。
- 7 个名字不在 `MODIFIER_SETTINGS`：`GMMaxDistAbsoluteCap`(cap)、`GMSigmaCount`(mul，Java 补)、`uwCoeffMultiplier` / `burnChanceFactorHighLevel` / `burnChanceGMGSMultiplier` / `burnChanceMultiplier` / `penetrationCoeffHE`（缺口清单）。
- `ttx.ModifierBundle`：3 张不可变 Map（coefficients 恒等 1.0 / bonuses 恒等 0.0 / caps 可空）+ `identity()` / `of` / `ofCoef` / `coef(name)` / `bonus(name)` / `cap(name)`。它**不校验名字该进哪个桶**（读错桶得恒等值）——外部折叠要按 `modifier-meta.json` 的 op 入桶。
- stock 入口（`Orchestrator.shipStats(ship, index)` 等）一律 `ModifierBundle.identity()`；`Orchestrator.shipStats(ship, selection, bundle, level, index)` / `Derived.core(...)` 接受任意 bundle，外部算好后可复用。

---

## 3. 来源提取口径

输入是 `GameParamsIndex`（`ParamType` 已有实体：15.10 Modernization 136、Crew 670、Exterior 2381、Ability 209）。15.10 实际输出：**136 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders**，全量 `unknownModifiers` **17**。

### 3.1 升级品：`Modernization` → `equipment.modernizations[]`

| 契约字段 | 来源 / 规则 |
|---|---|
| `key` | Param 内部名，如 `PCM013_MainGun_Mod_III` |
| `name` / `description` | `IDS_TITLE_<UPPER(key)>` / `IDS_DESC_<UPPER(key)>`（`IdsKeys.modernizationName/Desc`） |
| `icon` | 内部名 |
| `slot` | `slot` 原值（0-based）；`<0` → 省略 |
| `unique` | `type == 3` → true；type 0 常规 / 1 消耗品改型 / 3 传奇；缺失 → false |
| `appliesTo` | shiplevel→tiers, shiptype→shipTypes, nation→nations, ships, excludes, groups |
| `modifiers` | `modifiers` dict → `ModifierValue[]`（§2.1） |
| `triggers` | 省略（升级品常驻） |

- `type==1`（消耗品改型）也进 `modernizations[]`。
- `costCR` 无契约字段 → 不输出。

### 3.2 舰长技能：`Crew.skills` → `equipment.skills[]` + `skill-grid`

- 来源：`Crew.skills` 列表（`internal_name` / `modifiers` / `logic_trigger` / `can_be_learned` / `is_epic` / `skill_type` / `tier` / `ui_treat_as_trigger`）；按 `internal_name` 去重、按 key 排序。
- 映射：`key = internal_name`；`name = IDS_SKILL_<UPPER_SNAKE>`；`nameAlt = IDS_SKILL_<UPPERCASE>`；`description = IDS_SKILL_DESC_<UPPER_SNAKE>`；`icon` 同 key；`epic = isEpic`；`species` 取该技能有值的舰种；`modifiers` = 顶层 `modifiers`；`triggers` 从 `LogicTrigger` 映射（§2.4）；`traits`（§2.2）。
- `can_be_learned == false` 的技能仍按 key 去重进表；同 key 变体代表取「`canBeLearned=true` 且 `isEpic=false`」的标准版；全量审计会扫其他变体。
- `tier` / `points`：`Skill.tier` 固定 null；`points` = 按舰种技能点消耗（全同 → 该值，不同 → max；15.10 为 1–4，13 个 key 跨舰种不同）；`species` 取 tier map 六键（82 条全六类）。
- `nameAlt` 是旧版（<0.10）拼写 fallback（`IDS_SKILL_<UPPERCASE>`）。

### 3.3 信号旗：`Exterior` → `signals.json`

- 规则：`key` 含 `SignalFlag`（`PCEF*_SignalFlag`）且非 `hidden`；排序 `(sortOrder, key)`。
- 映射：`key` = Param 名；`name` = 实体 `title` 原值，15.10 SignalFlag 无 `title` → `IdsKeys.exteriorName`（`IDS_<UPPER>`）；`description` = `IdsKeys.exteriorDesc`（`…_DESCRIPTION`）；`icon` = `key`；`sortOrder` = 实体 `sortOrder`（缺省 0）；`modifiers` = `Exterior.modifiers`。

### 3.4 传奇舰长天赋：`Crew.UniqueSkills` → `talents.json`

- 来源：`Crew.UniqueSkills`（`id` / `battleGroup` / `sortIndex` / `maxTriggerNum` / `triggerAllowedShips` / `activators` / `effects`）。
- key：`<crew.index>_<sortIndex>_<sorted uniqueType 拼接>`；`name = IDS_TALENT_<KEY>`；`description = IDS_TALENT_<KEY>_DESCRIPTION`；`commander` = Crew 实体名；`icon` = `gui/crew_commander/talents/<key>.png`（可空）。
- `modifiers`：`effects[].values`（base 块）里的 `CrewSkillModifier` 归一成 `ModifierValue[]`；`level_N` 覆盖和激活条件不进 `talents.json`，在 `commanders.json` 的 `uniqueSkills[]` 里（05 §5.3）。
- `triggers`：`activators` type → `Trigger.key`，kind 固定 `binary`，descKey null。

### 3.5 消耗品 / 特殊能力边界

- 消耗品（`Ability` 209 个 + `ShipAbilities` 槽位）的 modifiers 不在选项表里；消耗品卡在 `blueprint.consumables[]`（05 §3.1）。
- 15.10 没有 `Special` 这个 `ParamType`：特殊能力是组件内段（`hull.specials.RageMode` → `combatInstructions`；主炮 `SwitchableModeArtilleryModule` → `alternativeFireMode`），在 `ShipVo.specialAbilities`（05 §3.7）。
- 天赋 / 条件触发 / 消耗品 / 特殊能力 的**加成计算**本库不负责；只给结构描述（`triggers`、`specialAbilities`、`blueprint.consumables`）。

---

## 4. Java 类（`build/` 数据源，6 类 + 3 资源）

| 类 | 职责 |
|---|---|
| `ModifierOp` (enum) | `MUL / ADD / MIN / MAX`；`wire()` → `mul/add/min/max` |
| `ModifierMeta` (record) | 一个名字的 `op`, `base`, `measure`, `digits`, `positive`, `titleKey`；`toEmit()` → `emit.ModifierMetaTable.Meta` |
| `ModifierCatalog` | 不可变 `name → ModifierMeta`（565 名）；`standard()` 由资源 `modifier-settings.json` + 缺口/caps 清单构建；`meta(name)`；`toTable(names)` / `toTableAll()` → `emit.ModifierMetaTable` |
| `OptionExtractor` | `extract(index[, catalog[, warnings]])` → `Result`（equipment / signals / talents / commanders + `unknownModifiers` + 4 张 key 查找表）；`parseModifiers(...)`；`isModApplicable(Ship, Modernization)`；`skillTraits(sk)` |
| `SkillGrid` | 资源 `skill-grids.json`（5 个布局）→ `table()` / `table(build)` / `layoutFor(...)` / `skillTierBySpecies(...)` / `tierOf(species, skillKey)` |
| `TechTree` | `build(index[, warnings])` → `TechTreeTable`（1246 ships / 66 (nation,species) / 14 nation，+1 warning） |

资源（`src/main/resources/.../build/`）：`modifier-settings.json`、`skill-grids.json`、`skill-grids.LICENSE.txt`。

共享值类型（`emit/`）：`ModifierValue(name, value, speciesValues)`、`Trigger(kind, key, descKey)`、`AppliesTo(...)`、`EquipmentTable.SkillTraits(reloadExcludedConsumables, mergesFireZones)`。

---

## 5. 测试

| 测试类 | 数 | 覆盖 |
|---|---|---|
| `build/ModifierCatalogTest` | 4 | 565 名、op/base、gap/cap、unknown/toTable 排序、63 代码名 + 64 ledger 名全可分类 |
| `build/OptionExtractorTest` | 19 | 15.10 计数与稳定排序、PCM013 字段、skills 去重/points/triggers、signals、talents、commanders、parseModifiers 归一、unknown 17、isModApplicable、`skills[].traits` |
| `build/SkillGridTest` | 6 | 5 布局、6 舰种 4 行、minBuild 选择、跨舰种 tier 冲突、序列化形状 |
| `build/TechTreeTest` | 6 | 1246/66/14、Montana、多前任/缺失 next warning、cost、确定性、空 index |

全库当前 **145 个单测 / 24 个测试类**（`mvn -o -pl wows-replay-wg-shipdata -am test` 全绿）。

---

## 6. 边界与注意

1. **文本字段是原始 IDS key**（`IDS_...`，不带 `@`）：`ID` 类原名 / 图标 / 枚举不带 `@`。
2. **`appliesTo` 只是摘要**，真实可用性判定按 §2.5 的 `isModApplicable` 语义。
3. **`hidden=true`** 的 modifier 仍可折叠（能分类），`titleKey` 为 null。
4. **未知名字**不抛异常、不中断编译；进 `unknownModifiers`（去重、排序）——版本漂移的第一道警报。
5. **`Skill.tier` 恒 null**（它是技能点，不是格位行）；格位行来自 `SkillGrid`。
6. **`type==1` 升级品**（消耗品改型）也在 `modernizations[]`。
7. 天赋 / 条件触发 / 血量插值 / 消耗品增量的**激活计算**不在 shipdata 范围（数据源见 `triggers` / `specialAbilities` / `blueprint.consumables`）。
8. 公式读到的名字全部在 catalog 中（`ModifierCatalogTest` 锁定）；反过来的 catalog 名字不保证都会被公式读（含 hidden / 展示用）。

---

## 附录 A：参考实现

- Rust `wows-ship-stats` / `wowsunpack` 的选项提取与 modifier 分类仅作参考（Java 按 `wows-replay-wg` 的需要重新设计）。
- 客户端 `MODIFIER_SETTINGS`（build 11791718）→ `modifier-settings.json` 资源；`MODIFIER_SETTINGS` 共 555 条：`base_value` 1.0 有 376 条、0.0 有 174 条、∉{0,1} 5 条（`mgVisibilityTime=20`、`smokeVisibilityTime=20`、`aimRange=100`、`workRange=1000`、`planeVisibilityInSmoke=-1`，视为展示型 / 不可折叠）、`hidden=true` 12 条。
