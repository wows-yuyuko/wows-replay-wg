# 04 · 修正规则：modifier 折叠、来源与 BuildEffects（Java 设计）

> 归属：`wows-replay-wg-shipdata/build/`、`ttx/ModifierBundle`、`emit/` 的 meta 契约 · 状态：**P3 ✅ 已实现（2026-12-21）**
> 全库进度：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅**（145 单测 / 24 个测试类 / 8 船 golden + 1246 船全量 golden；P2 核心 = durability、mobility、underwater、battery、armor、artillery、secondaries、torpedoes、visibility + 9 个 derived 核心；P3 = 修正规则折叠 + 选项/全局表；P4 = out/ + view + 契约自检；P5 = consumables、AA、51 derived、特殊能力、机组明细、priority sector、全量 golden）；**P6 ⬜**。
> 已落码、本文依赖的地基：`ttx.ModifierBundle`（P2 ✅）、`emit.*` 的 meta / `ModifierValue` / `Trigger` / `AppliesTo` 契约 record（P0 ✅）、`ttx.FormulaLedger` 33 条（P2 ✅）。P3 当时实现：`build/` 9 个类 + 3 个资源、48 个新测试（5 类）。**2026-12-25 起计算层（Build / BuildEffects / EffectiveModifiers）已删，见文首变更框与 09 §10.19**。**实现结果与偏差见 [09 §8](./09-progress-and-handoff.md)**。
> 本文以 **Java 侧设计** 为主线；`wows-toolkit` 只作参考实现（不是规范），对照集中在文末「附录 A」。
> 相关：[05 产物契约](./05-output-contract.md) · [03 卡面引擎](./03-ttx-engine.md) · [06 库 API 与文件 I/O](./06-library-api-and-io.md) · [10 我们自己的设计](./10-our-design.md)

> ## ⚠ 2026-12-25 变更：技能 / 插件加成计算已移出 shipdata
>
> 按用户要求：**「怎么计算」（技能 / 插件加成的折叠与应用）交给外部实现，shipdata 仅提供数据源**。
> - **已删除**（计算层）：`build.Build`、`build.BuildEffects`、`build.EffectiveModifiers`；测试 `build/BuildEffectsTest`、`build/SkillTraitsTest`、`ttx/P5BuildGoldenTest`；golden `golden/p5-builds.json.gz`。
> - **保留（数据源）**：`equipment.json`（skills / modernizations 的 `modifiers`，skills 另有 `traits`）、`modifier-meta.json`（`op` / `base` 折叠规则 + 展示字段）、`signals.json`、`talents.json`、`commanders.json`、`skill-grid.json`、`tech-tree.json`，以及 stock `ships/<id>.json`（identity modifier 的 1246 船卡面）。
> - **新增数据源字段**：`equipment.skills[].traits` = `{reloadExcludedConsumables?, mergesFireZones?}`（原 `excludedConsumables` / `fireResistanceEnabled`，以前只供 `BuildEffects` 用、不下发，现在写进数据）。15.10 只有 2 个技能有：`ConsumablesReload` / `DefenceFireProbability`。
> - **下文 §0–§6 的折叠算法与 `Build` / `BuildEffects` 设计**是 P3 当时的设计记录（**已不再对应当前代码**），保留供外部实现参考；§5 所列类已删除。现状见 09 §10.19。

---

## 0. 范围与现状

P2 的 stock 卡 = `Selection.stock(ship)` + `ModifierBundle.identity()`：没有玩家选择，也没有修正值。
P3 要把「选择 → 生效 modifier → 现有卡面公式」这条链接上，并把选项与修饰符元数据写成 `meta/*`：

1. **modifier 目录与折叠**：每个 modifier 名的折叠方式、恒等值、展示字段；同名多来源折成一个 `ModifierBundle`。
2. **选项提取**：Modernization、Crew 技能、Exterior 信号旗、Crew 天赋 → `meta/equipment|signals|talents|commanders`；另有 `skill-grid`、`tech-tree`（§3.4）。
3. **选择求解**：`Build` → `BuildEffects` → `EffectiveModifiers` → `ModifierBundle` → `Orchestrator` / `Derived`。
4. **审计**：未登记的 modifier 名进 `unknownModifiers`，不静默丢。
5. **`meta/modifier-meta.json`**：名字 → 折叠 `op` / 恒等值 / 展示字段（05 §5.5）。

> **P3 已实现（2026-12-21）**：`build/` 9 个类已落码（09 §8.1）。本文以下保留设计原案；15.10 实测口径与设计偏差（`ModifierCatalog` 565 名、`unknownModifiers` 17 等）以 09 §8.2 为准。

**P3 不做**（不提前实现 P5 的语义）：

- 条件型技能的激活（`logicTrigger` 的判定）、层数 / 热量 / 血量插值、`lastChanceReloadCoefficient*` 的动态求值 → P5；
- 消耗品、特殊能力对卡面的影响 → P5；
- AA / 起火 / 进水等 42 项派生 → P5；`view` → P4；`calc` 服务与前端 → P6。

### 0.1 现状一览

| 项 | 状态 | 位置 / 说明 |
|---|---|---|
| `ttx.ModifierBundle` | ✅ P2 | 3 张不可变 Map：coef / bonus / cap；`identity()`；见 §1 |
| 公式读取侧（63 个 modifier 名） | ✅ P2 | factories / `Orchestrator` / `Derived` 已按名读取；stock 传 identity；见 §1.3 |
| `ttx.FormulaLedger`（33 条） | ✅ P2 | id / summary / modifiers / reference；见 03 §7、§2.4 |
| `emit.ModifierMetaTable`、`ModifierValue`、`Trigger`、`AppliesTo`、`EquipmentTable`、`SignalsTable`、`TalentsTable`、`CommandersTable`、`SkillGridTable`、`TechTreeTable` | ✅ P0 契约 record / ✅ P3 生产者 | P3 的 `build/` 已产出 7 张内存表（equipment / signals / talents / commanders / skill-grid / tech-tree / modifier-meta）；`meta/*.json` 写出属 P4。`ContractSerializationTest` 仍验序列化 |
| `api.CompileReport.unknownModifiers` / `Manifest.Report.unknownModifiers` | ✅ P0 字段 / ✅ P3 有数据源（P4 接入） | P3 的 `OptionExtractor.Result.unknownModifiers`（全量审计 17）与 `BuildEffects.unknownModifiers`（本次选择）已产出；P4 写进报告 / manifest |
| `build/` 包 | ✅ P3 → 2026-12-25 删计算层 | **现存**：`ModifierOp`、`ModifierMeta`、`ModifierCatalog`、`OptionExtractor`、`SkillGrid`、`TechTree`（数据源）；**已删**：`Build`、`BuildEffects`、`EffectiveModifiers` |
| modifier 分类表、选项提取、`meta` 产出 | ✅ P3 → 保留 | `build/` 数据源部分保留；`meta/*.json` 已由 P4 写出（含 `modifier-meta`）。**折叠 / 加成计算已移出** |
| 条件 / 动态效果、消耗品 / 特殊能力 | ⬜ P5 | §2.5、§4.5 |

> **类名约定**：`ttx.ModifierBundle`、`ttx.Selection`、`ttx.Orchestrator`、`ttx.FormulaLedger`、`emit.*`、`api.CompileReport` 是已落码现状；`build.*` 已按本文设计落码（9 个类，见 09 §8.1）。与设计原案的出入（如 `ModifierSpec` 未单列、`OptionExtractor.Result` 的 key 查找表等）以 **09 §8 与代码**为准。

---

## 1. 起点：已实现的 `ttx.ModifierBundle`

`ttx/ModifierBundle.java` 是 P2 已落码的「折叠结果壳」，也是 P3 唯一要填的数值容器：

```java
public final class ModifierBundle {
    private final Map<String, Double> coefficients; // 乘性，恒等 1.0
    private final Map<String, Double> bonuses;      // 加性，恒等 0.0
    private final Map<String, Double> caps;         // ABSOLUTE 极值，可空

    public static ModifierBundle identity();
    public static ModifierBundle of(Map<String, Double> coefficients,
                                    Map<String, Double> bonuses,
                                    Map<String, Double> caps);
    public static ModifierBundle ofCoef(Map<String, Double> coefficients);

    public double coef(String name);  // 未登记 → 1.0
    public double bonus(String name); // 未登记 → 0.0
    public Double cap(String name);   // 未登记 → null
}
```

行为与不变量（按代码）：

- **不可变**：构造私有；`of` 里 `Map.copyOf`（null key/value 直接拒绝）；`identity()` 是同一个单例。
- **三桶互查**：`coef` / `bonus` / `cap` 各自只看自己的 Map；`ModifierBundle` **不校验**名字该进哪个桶（读错桶静默得到恒等值）。→ **P3 的分类表（catalog）必须保证按 op 入桶**，并用测试锁住（§2.2、§6）。
- `cap` 是 `Double`（可空）：**没有 cap 就不限**，不用 9999999 冒充「没设」；`identity()` 的 cap 为空。
- 不做 `equals`；判断「stock 恒等」按行为断言（`coef==1.0`、`bonus==0.0`、`cap==null`），不是对象相等。
- 目前**没有** `unknown` / `op` 信息；名字与 op 的对应关系只存在于调用方硬编码的 `coef("…")` / `bonus("…")` / `cap("…")` 里。

### 1.1 谁在用（P2 的读取面）

- `Orchestrator.shipStats(Ship, Selection, ModifierBundle, int level, GameParamsIndex)` 把 bundle 传给 `ttx/factories/*` 的 11 个类；`artilleryDispersion` 读 `GMIdealRadius`，`artillerySigma` 读 `GMSigmaCount`，`rangeKm` 读 `GMMaxDist` + `GMMaxDistAbsoluteCap`。
- `Derived.core(...)` 读 `GMIdealRadius` / `GMSigmaCount` / `GSIdealRadius`。
- 两个 stock 入口 `Orchestrator.shipStats(ship, index)` / `Selection.stock(ship)` 都传 `ModifierBundle.identity()`；**P2 没有生产者**，只有单测手工构造非 identity bundle 验证公式会响应（见 §1.2）。
- `Orchestrator.shipStats(ship, selection, bundle, level, index)` 与 `Derived.core(...)` **已经接受任意 Selection / bundle** —— P3 不需要改公式层，只要把 bundle 算出来。

### 1.2 P2 已证明的「读取侧」锚点

这些证明 modifier 桶与公式是对的（都是手工 bundle，不是 P3 的折叠）：

| 测试 | 输入 | 结果 |
|---|---|---|
| `FactoriesTest.durabilityRoundsHealthAndFoldsModifiers` | `healthHullCoeff=1.1`, `healthPerLevel=1000`, level 10 | 19400 → `(19400+10000)*1.1=32340` → ceil50 = 32350 |
| 同上 | `uwCoeffMultiplier=2`, `uwCoeffBonus=5` | floodProb 0 → `0*2*100+5` = 5 |
| `FactoriesTest.mobilityClampsSpeedCoefAndScalesRudderTime` | `speedCoef=0.5` | 36 → 18 |
| `FactoriesTest.visibilityGearingGoldenAnchorAndBigGunCoef` | `GMBigGunVisibilityCoeff=0.9`（hasBigGun=true） | 7.33 → 6.597 |
| `FactoriesTest.dispersionEllipseAndRangeCap` | `GMMaxDistAbsoluteCap=9000` | range 11.12 → 9.0 km |
| `FactoriesTest.shellStatsStockAndWeaponTables` | `burnChanceMultiplier=0.5`, `artilleryBurnChanceBonus=0.01` | 起火概率 `(0.12+0.01)*0.5=0.065` |
| `DerivedCoreTest.modifiersScaleSigmaAndDispersion` | `GMSigmaCount=1.5` / `GMIdealRadius=0.5` | sigma 2.0 → 3.0；散布 98.4 → 49.2 m、59.04 → 29.52 m |

> 结论：**读的一方已经通了**。P3 的价值在于「按同样的名字、同样的桶」产出一个正确的 bundle，并且不把条件技能当作常驻。

### 1.3 已接线的 63 个 modifier 名（P3 分类表已全覆盖）

对 Java 源码里所有 `coef("…")` / `bonus("…")` / `cap("…")` 去重，共 **61 个**；另有 2 个是经变量传入的 `coef(penName)`（`ShellStatsFactory` 的 HE 穿深分支：`GMPenetrationCoeffHE` / `GSPenetrationCoeffHE`）→ 合计 **63 个名字**。按客户端 `MODIFIER_SETTINGS` + 缺口清单（§2.2）归类：

- **乘法 ×49**：`GMAPDamageCoeff`, `GMAlphaFactor`, `GMBigGunVisibilityCoeff`, `GMCSDamageCoeff`, `GMDamageCoeff`, `GMHECSDamageCoeff`, `GMHeavyCruiserCaliberDamageCoeff`, `GMIdealRadius`, `GMMaxDist`, `GMPenetrationCoeffHE`, `GMRotationSpeed`, `GMShotDelay`, `GSAPDamageCoeff`, `GSAlphaFactor`, `GSCSDamageCoeff`, `GSDamageCoeff`, `GSIdealRadius`, `GSMAlphaFactor`, `GSMaxDist`, `GSPenetrationCoeffHE`, `GSRotationSpeed`, `GSShotDelay`, `GTRotationSpeed`, `GTShotDelay`, `SGRudderTime`, `allAlphaMultiplier`, `batteryCapacityCoeff`, `batteryRegenCoeff`, `buoyancyRudderTimeCoeff`, `burnChanceFactorHighLevel`, `burnChanceFactorLowLevel`, `burnChanceGMGSMultiplier`, `burnChanceMultiplier`, `citadelDamageMultiplierCSAP`, `controllableWeaponDamageCoeff`, `healthHullCoeff`, `normalTorpedoSpeedMultiplier`, `penetrationCoeffHE`, `speedCoef`, `speedCoefBattery`, `speedCoefUW`, `switchAmmoReloadCoef`, `torpedoDamageCoeff`, `torpedoRangeCoefficient`, `torpedoSpeedMultiplier`, `torpedoVisibilityFactor`, `uwCoeffMultiplier`, `visibilityDistCoeff`, `visibilityForSubmarineCoeff`
- **加法 ×12**：`artilleryBurnChanceBonus`, `bombBurnChanceBonus`, `burnChanceBonus`, `burnChanceFactorBig`, `burnChanceFactorSmall`, `GMRotationSpeedBonus`, `GSRotationSpeedBonus`, `GTRotationSpeedBonus`, `healthPerLevel`, `rocketBurnChanceBonus`, `torpedoSpeedBonus`, `uwCoeffBonus`
- **cap ×1**：`GMMaxDistAbsoluteCap`（min，默认 9999999.0）
- **未分类 ×1**：`GMSigmaCount` —— 被 `Orchestrator.artillerySigma` / `Derived` 以乘法读取，但 **当前 `MODIFIER_SETTINGS` 快照（client build 11791718）没有它**，缺口清单也没有。P3 已在 catalog 里显式补一条 `mul`（Java 用法：`sigmaCount * fc.sigmaCountCoef * coef("GMSigmaCount")`；参考侧同用乘法，见附录），并记为「客户端表缺口」；这样带它的选项可正常折叠、不会成为未知名字。

> 63 个名字里有 **7 个不在 `MODIFIER_SETTINGS`**：`GMMaxDistAbsoluteCap`（cap）、`GMSigmaCount`（未分类）、`uwCoeffMultiplier` / `burnChanceFactorHighLevel` / `burnChanceGMGSMultiplier` / `burnChanceMultiplier` / `penetrationCoeffHE`（缺口清单，§2.2）。所以不能假设「表里查不到 = 不用管」。

---

## 2. 折叠语义：我们采用客户端的三类规则

### 2.1 三类 op

客户端把**同名** modifier 的多个来源混成一个值（`Modifiers.ModifierDef.mixImplementation`，`Components/ModifiersComponent.py:109`、`CrewModifiers.py:95`、`ma6320f36/ttx/TTXFactory.py:61`）：

| 类别 | 折叠 | 恒等值 | 例子（Java 已读） |
|---|---|---|---|
| `MULTIPLICATIVE` → 契约 `op:"mul"` | 连乘 | `1.0` | `speedCoef`, `GMShotDelay`, `GMMaxDist`, `GMSigmaCount`, `torpedoSpeedMultiplier` |
| `ADDITIVE` → `op:"add"` | 累加 | `0.0` | `torpedoSpeedBonus`, `healthPerLevel`, `artilleryBurnChanceBonus`, `burnChanceFactorSmall` |
| `ABSOLUTE` → `op:"min"`（`isPositive=false`）或 `op:"max"`（`isPositive=true`） | 取最小 / 取最大 | cap 的客户端默认值（如 `GMMaxDistAbsoluteCap`: 9999999.0） | `GMMaxDistAbsoluteCap`（min） |

- 同一个名字只会属于一类；多个来源各自按该类合并（`mul`: `1.1×0.9=0.99`；`add`: `0.1+0.05=0.15`；`min`: `min(...)`）。
- 没有贡献的名字保持恒等：`coef()`→1.0、`bonus()`→0.0、`cap()`→null（`ModifierBundle` 现有默认）。
- **`positive` 是客户端展示/红绿语义，不决定符号**；`ABSOLUTE` 的 `isPositive` 才决定取 max 还是 min。`ModifierMeta.positive` 只用于 UI 着色。
- P3 没有观测到 `max` 类的实际名字（`GMMaxDistAbsoluteCap` 是 `min`）；`op:"max"` 先在契约与枚举里留位，不硬编默认值。

### 2.2 怎么决定一个名字属于哪类：`MODIFIER_SETTINGS` 的 `baseValue`，不是名字后缀

- 客户端 `MODIFIER_SETTINGS`（`mbf4783af/ModifierSettings.py:359`）给每个名字一条设置：`base_value`、`measure`、`round_digits`、`positive`、`display_sign`、`hidden` 等。**`base_value == 1.0` → `MULTIPLICATIVE`；`== 0.0` → `ADDITIVE`**；`ABSOLUTE` 不进这张表，要单独列 caps（`ModifierValueType.py:163`；`GMMaxDistAbsoluteCap` 的默认 9999999.0 见 `m65e88a3f.py:1989`）。
- **不能按名字猜**（`…Coef` 大多乘、`…Bonus` 大多加，但 `healthPerLevel`、`burnChanceFactorSmall` 是加；`penetrationCoeffHE` 不在表里但它是乘）。我们采用「表 + 少量缺口清单」的分类：
  - **表**：客户端表快照（client build 11791718）共 555 条：`base_value` 1.0 有 376 条、0.0 有 174 条；另有 5 条 `base_value ∉ {0,1}`（`mgVisibilityTime=20`, `smokeVisibilityTime=20`, `aimRange=100`, `workRange=1000`, `planeVisibilityInSmoke=-1`）—— **不按 0/1 分类**，视为展示型 / 不可折叠；若它们出现在可折叠选项里 → 按未知名处理，不猜。`hidden=true` 有 12 条。
  - **乘法缺口清单**（表里没有、但 apply 站点证明是乘）：`reloadFactor`, `uwCoeffMultiplier`, `burnChanceFactorHighLevel`, `burnChanceGMGSMultiplier`, `burnChanceMultiplier`, `penetrationCoeffHE`, `engineForwardForsagePower`, `engineBackwardForsagePower`, `hydrophoneWaveSpeedCoeff`, `planeEmptyReturnSpeed`（出处：`ModifiersApply.py:44/48/57`、`FactoryDurability.py:8`、`FactoryArtillery.py:74`、`FactoryTorpedoes.py:78` 等）。
  - **加法缺口清单**：`yawSpeedBonus`（`FactoryArtillery.py:74`）、`buffsStartPool`（`ModifiersApply.py:521`）、`healthRegenPercent`。
  - **caps 清单**：`GMMaxDistAbsoluteCap`（min，9999999.0）。
  - **Java 额外补**：`GMSigmaCount` → `mul`（§1.3）。
- 这些缺口清单是**显式数据**（Java 常量 / 资源），每条带一行出处注释；新版本若名字漂移，未知名进 `unknownModifiers`，不猜。
- 不要用按名字名单的启发式折叠（例如把 `burnChance*` 全当乘）——分类只认 catalog。

### 2.3 按舰种取值、`excludedConsumables`、未知名字

- **按舰种**：GameParams 的 modifier 值有两种形状——「数值（全舰种同值）」或「dict：`AirCarrier/Auxiliary/Battleship/Cruiser/Destroyer/Submarine` 六列」。Java 的 `Ship.species()` 是字符串（如 `"Cruiser"`），直接按列名取值。
  - 六列全相等 → 归一成标量 `value`；否则 `speciesValues`（只写存在的列）。
  - 该舰种缺列 / 六类之外（活动舰种）→ **该条贡献对这条船跳过**，不拿 1.0/0.0 冒充（那会伪造加法结果）。
- **`excludedConsumables`**：它在 modifier dict 里是**同级控制键**（不是 modifier），作用域是同一个 dict 的所有 modifier（例如 Survival Expert：`reloadFactor:0.925, excludedConsumables:["crashCrew","regenCrew"]`）。`parseModifiers` 把它当同级控制键**跳过**（不进 modifier 名 / unknown / emit）；排除名单放在内部表 `OptionExtractor.Result.skillTraitsByKey`，由 `BuildEffects.spreadReloadFactor` 使用（§2.5）。
- **未知名字**：不抛异常、不中断编译；**不进入 bundle**（读取方自然回退到 1.0/0.0/null），同时收集进 `unknownModifiers`（去重、排序）。`api.CompileReport.unknownModifiers`（编译统计）与 `Manifest.Report.unknownModifiers` 都接；P6 calc 可用 07 §5.3 的 `ignored` 传回。**禁止静默丢弃**。
  - 编译期审计扫描**全部选项的 modifiers**（不只看某个玩家的选择），`BuildEffects` 再收集本次选择实际遇到的未知名。
  - 未知名字不写 `modifier-meta`；内置 catalog 的未用名字也不必全量下发（§3.2）。

### 2.4 和 `FormulaLedger` 的关系

- 公式台账（03 §7）的 `modifiers` 列是「这条公式读哪些名字」。P3 的 catalog 是「这些名字怎么折」；两边必须闭合：**台账里列的名字要在 catalog 可分类**。
- 现状核对（P3 完成，2026-12-21）：33 条 `Entry` 共 **64 个不同名字**；连同代码读取侧 **63 个名字**，全部可分类（`ModifierCatalogTest` 锁定，见 09 §8.2 / §8.3）。
- 台账小缺口已补：代码读取的 `GSMAlphaFactor`、`GMHECSDamageCoeff`、`rocketBurnChanceBonus`、`bombBurnChanceBonus` 四个名字已进相应 `Entry.modifiers`；`GMPenetrationCoeffHE` / `GSPenetrationCoeffHE` 是通过变量传入、列表里已有。

### 2.5 P3 不做的动态效果（P5 再接）

P3 的 `BuildEffects` 只折「常驻」贡献。以下只做描述（`triggers`），不参与 P3 数值：

| 客户端机制（语义参考） | 现状 / 计划 |
|---|---|
| `Binary` 条件技能（`logicTrigger.triggerType`，如 detected / within range / activeAirDefense…） | 港内默认 **Off**；`equipment.skills[].triggers` 描述；P5 才按条件开 |
| `StackingPerCount`（`activationOnBurnFlood`，`countToModifier` 累计档位） | 默认 0 层；P5 |
| `StackingRepeated`（`potentialDamageRatio`，按伤害/血量层数重复） | 默认 0；P5 |
| `Heat`（`atbaHeat`，`heatInterpolator` 1% 量化后插值） | 默认 0；P5 |
| `HealthScaledReload`（肾上腺素类 `lastChanceReloadCoefficient*`，按失血比例 `(1-lost*c).clamp(ε)`） | 默认满血；P5；名字本身在 `MODIFIER_SETTINGS` 里是加性，**不能直接当倍率乘** |
| `InnateAdrenaline`（舰体 `innateSkills` 的 HP 断点插值） | 默认满血；P5 |
| `Consumable`（`artilleryDistCoeff`、消耗品 modifiers、`reloadFactor` 展开） | P5；消耗品 P5 才进卡面 |
| `reloadFactor` 的展开 | `reloadFactor` 是乘性同名直接折；它**不改主炮/鱼雷/副炮装填**——客户端把它展开成 `otherConsumablesReloadTime` 和 `<type>ReloadCoeff`（按 `excludedConsumables` 排除；`CommonConsumables/ConsumableUtils.py:11-24`）。✅ 展开在 `BuildEffects.spreadReloadFactor`（09 §10.18）；主炮/鱼雷/副炮装填分别读 `GMShotDelay` / `GTShotDelay` / `GSShotDelay`。 |

> 这也是「为什么产物只给 `name+value` 而不是 `path+op`」的原因：一个 modifier 名作用到哪些公式由 Java 公式层决定（`reloadFactor` 的目标集合还会随版本 / 排除名单变），前端只显示，不算。**交互重算走 P6 的 `POST /public/wows/ship/calc`（D9 方案 B），前端不折叠 modifiers**。

---

## 3. 产物形态（与 05 对齐）

P3 只在既有 `emit.*` record 上填数据，不新造契约；字段与 `shipdata-contract.d.ts` 对齐、`@JsonInclude(NON_NULL)` 缺省省略。所有数组按 `key` 稳定排序；文本字段 `@` 前缀、内部 key / icon / 枚举不带 `@`。

### 3.1 选项对象（`meta/equipment.json`、`signals.json`、`talents.json`）

- `equipment.json` = `EquipmentTable(schema=1, modernizations[], skills[])`，record：`EquipmentTable.Modernization` / `EquipmentTable.Skill`（字段见 05 §5.2）。
- `signals.json` = `SignalsTable(schema, signals[])`；`talents.json` = `TalentsTable(schema, talents[])`。
- 每条 option 的 `modifiers[]` 用 `emit.ModifierValue(name, value, speciesValues)`：
  - 所有舰种同值 → `{"name":"GMShotDelay","value":0.88}`；
  - 按舰种不同 → `{"name":"GMRotationSpeed","speciesValues":{"AirCarrier":0.87,…,"Submarine":0.87}}`（缺的列不写；`value` 省略）；
  - 六列相同也归一成 `value`，避免同值两形态。
- `triggers[]` 用 `emit.Trigger(kind, key, descKey)`（§3.3）；没有触发 → 字段省略（不写 `null`）。
- 升级品另有 `appliesTo = emit.AppliesTo(ships, excludes, shipTypes, tiers, nations, groups)`（P3 已加第 6 字段 `groups`，§4.6）。
- 技能：`name` 用 `IdsKeys.skillName`（`@IDS_SKILL_<UPPER_SNAKE>`），`nameAlt` 用 `IdsKeys.skillNameAlt`（旧拼写 `@IDS_SKILL_<UPPERCASE>`，前端 fallback；05 §4.4）；`description` 用 `IdsKeys.skillDesc`。升级品：`IdsKeys.modernizationName/Desc`（`@IDS_TITLE_…` / `@IDS_DESC_…`）；信号旗：实体的 `title` 加 `@`；天赋：`IdsKeys.talent`（`@IDS_TALENT_<KEY>`）。`icon` 是内部键（旧数据形如 `PCM013_MainGun_Mod_III`，不带 `@`）。
- `commanders.json`：`CommandersTable.Commander`（`key,name,nation,unique,talents,skills,skillInstances,uniqueSkills,icon`）。P3 实现：670 条（含 5 个 isTemplate）、unique 68、有 talent 的 13；`skillInstances` / `icon` 无定死口径 → 留 null；`uniqueSkills` = 原始 48 条；`talents` = 33 个 token（09 §8.2）。

示意（`PCM013_MainGun_Mod_III`，值取自旧站点 15.10 数据；`appliesTo` 只列部分）：

```jsonc
{
  "key": "PCM013_MainGun_Mod_III", "name": "@IDS_TITLE_PCM013_MAINGUN_MOD_III",
  "description": "@IDS_DESC_PCM013_MAINGUN_MOD_III", "icon": "PCM013_MainGun_Mod_III",
  "slot": 5, "unique": false,
  "appliesTo": { "shipTypes": ["Battleship", "Cruiser", "Destroyer"], "tiers": [9, 10, 11], "nations": ["USA", "…"] },
  "modifiers": [
    { "name": "GMShotDelay", "value": 0.88 },
    { "name": "GMRotationSpeed", "speciesValues": { "AirCarrier": 0.87, "Auxiliary": 0.87, "Battleship": 0.87, "Cruiser": 0.87, "Destroyer": 0.87, "Submarine": 0.87 } }
  ]
}
```

### 3.2 修饰符元数据 `meta/modifier-meta.json`

**契约形态（P0 已冻结；05 §5.5）**：`{"schema":1,"modifiers":{name→{op,base,measure?,digits?,positive?,titleKey?}}}` —— 即 `emit.ModifierMetaTable(schema, Map<String, Meta>)` + `ModifierMetaTable.Meta(op, base, measure, digits, positive, titleKey)`。`ContractSerializationTest.modifierMetaWrappedWithSchema` 已有序列化锚点（其中的 `GMMaxDistCoeff` 仅作测试字符串；**真实名字是 `GMMaxDist`**，见 §7.1）。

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

- **`op` / `base` 是折叠规则**（§2）：`mul|add|min|max`，`base` 是该 op 的恒等值（乘法 1.0、加法 0.0、cap 的客户端默认值）。`op:"max"` 暂无实际名字。
- **`measure` / `digits` / `positive` / `titleKey` 是展示字段**，来自客户端 `MODIFIER_SETTINGS`：`digits` = `round_digits`；`positive` = `positive`（只染色）；`measure` 词表已与 05 §5.5 对齐（取客户端 measure 名的小驼峰：`percent / second / kilometer / knotsShort / degreeSecond / unitsSecond / meter / none / shipIcons`；新增值在 05 与 04 同步）；`titleKey` 可选（前端 i18n key，不带 `@`，沿用 `IDS_PARAMS_MODIFIER_<NAME>` 或 `modifier.xxx` 命名空间，未定前可空）。
- **产出集合**：本产物**出现过的** modifier 名（选项 modifiers 的并集 ∪ 公式读取的 63 名）。每个名字都必须能在 catalog 分类；不能分类的进 `unknownModifiers`，**不写 meta**。自检（05 §7）断言「出现过的名字都在 modifier-meta 内」。
- 客户端 `hidden=true` 的条目（快照里 12 条）不用于展示，但若被选项引用仍要能折叠；P3 的 `ModifierCatalog` 对 hidden 条照常收录（能分类），`titleKey` 暂为 null（`ModifierCatalog.toTable(names)` / `toTableAll()` 产出，P4 负责写出）。
- 未在 catalog 的名字：`unknownModifiers` 计数 + 样例（排序去重，不进 warnings 洪水）。这是版本漂移的第一道警报。

> 05 §5.5 的示例已按 15.10 catalog 换成真实名字（`GMMaxDist` 等）；`GMMaxDistCoeff` 不是真实名（只在 `ContractSerializationTest` 里作测试字符串）。`reloadFactor` 不在 `MODIFIER_SETTINGS` 表里（靠缺口清单分类），不进展示元数据示例。

### 3.3 触发 / 动态项（只描述，不计算）

- `emit.Trigger(kind, key?, descKey?)`，`kind ∈ binary|stacking|heat|healthScaled`（TS 侧已固定）。P3 只填 UI 描述，**不驱动数值**（数值是 P5/P6）。
- 从 `CrewSkill.logicTrigger` 映射：`triggerType` / `triggerDescIds` → `descKey`（`@` + key；缺省 `@IDS_SKILL_TRIGGER_<TRIGGER_TYPE>`）；`countToModifier` 非空 → `stacking`；`heatInterpolator` 非空 → `heat`；`healthFactor` / `lastChanceReloadCoefficient*` → `healthScaled`；其余 → `binary`。P3 实现：`key` = `triggerType`（没有则用 skill key）；15.10 有 21 个技能带 trigger（binary 16 / healthScaled 2 / heat 1 / stacking 2）。
- **`Skill.modifiers` 只放技能顶层的常驻 `modifiers`**（与旧站点一致）；`LogicTrigger.modifiers` / `countToModifier` / `heatInterpolator` 等**不进 `modifiers`**，只进 `triggers`。这样「`equipment.skills[].modifiers` = 选了就生效的静态项」的语义自洽，不会把条件技能误当常驻。
- `talents.json.triggers`：P3 实现为 `Trigger(kind="binary", key=activator type, descKey=null)`；完整 `descKey` 映射待核（§4.4）。

### 3.4 P3 的其它全局表（与 modifier 的关系较小）

- `skill-grid.json`：内置布局常量表（4×6 等，来源见 D11 / 05 §5.4）+ GameParams 技能对齐；`Cell(key,tier,column,group)`。布局**不来自 GameParams**（现代版）。
- `tech-tree.json`：由 Ship 的 `nextShips` / level / nation / species / group / 造价生成（05 §5.6）。
- 这两张与 `commanders` 一样，是 P3 交付但**不参与 modifier 折叠**；它们用 `emit` 的 record，不需要新契约。

---

## 4. 来源提取口径

所有提取都在 P3 做（✅ 已实现）；输入是 `GameParamsIndex`（P1）。**只做 `ParamType` 已有 / 可得的实体**（15.10：Modernization 136、Crew 670、Exterior 2381、Ability 209），**不新增解码**。实际 15.10 输出：**136 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders**，全量 `unknownModifiers` **17**（详见 09 §8.2；本节以下为设计口径，与实测的偏差以 09 §8.2 为准）。

### 4.1 升级品：Modernization → `equipment.modernizations[]`

| 契约字段 | 来源 / 规则 |
|---|---|
| `key` | Param 内部名，如 `PCM013_MainGun_Mod_III` |
| `name` / `description` | `@IDS_TITLE_<UPPER(key)>` / `@IDS_DESC_<UPPER(key)>`（`IdsKeys.modernizationName/Desc`） |
| `icon` | 内部名（不带 `@`） |
| `slot` | `slot` 原值（**0-based**）；`<0` → 省略（未装槽） |
| `unique` | `type == 3` → true；`type` 0 常规 / 1 消耗品改型 / 3 传奇；`type` 缺失 → false |
| `appliesTo` | `shiplevel→tiers`, `shiptype→shipTypes`, `nation→nations`, `ships`, `excludes`, **`groups`**（P3 已加第 6 字段，§4.6） |
| `modifiers` | `modifiers` dict → `ModifierValue[]`（按 §2.3 归一） |
| `triggers` | 省略（升级品常驻） |

- `costCR`（旧数据有）在 05 的 `Modernization` 契约没有对应字段 → 不输出；若要价目，走契约扩展（§7.2）。
- `type==1`（消耗品改型）也进 `modernizations[]`；其 modifier 主要作用于消耗品，P3 照常折（无消费者），P5 才生效。
- **`appliesTo` 只是摘要**；客户端真正的可用性判定是 `isModApplicable`（§4.6），前端过滤必须用同一套语义（或由服务端给可用列表）。

### 4.2 舰长技能：`Crew.skills` → `equipment.skills[]` + `skill-grid`

- 来源：`Crew` 实体的 `skills` 列表（`Crew` → `skills` → 每项 `internal_name` / `modifiers` / `logic_trigger` / `can_be_learned` / `is_epic` / `skill_type` / `tier` / `ui_treat_as_trigger`）。**去重**：同一技能被多舰长共享（15.10 有 670 个 Crew），按 `internal_name` 去重，按 key 排序。
- 映射：`key = internal_name`；`name = @IDS_SKILL_<UPPER_SNAKE>`（`IdsKeys.skillName`）；`nameAlt = @IDS_SKILL_<UPPERCASE>`（`skillNameAlt`）；`description = @IDS_SKILL_DESC_<UPPER_SNAKE>`（`skillDesc`）；`icon` 同 key；`epic = isEpic`；`species` 取该技能有值的舰种；`modifiers` = 顶层 `modifiers`（§3.3）；`triggers` 从 `LogicTrigger` 映射。
- `can_be_learned == false` 的技能（P3 已定）：仍按 key 去重进表；同 key 变异体的代表取「`canBeLearned=true` 且 `isEpic=false`」的标准版。全量审计会扫 `canBeLearned=false` / epic 变体（09 §8.2）。
- **`tier` / `points`（P3 已定，09 §8.2）**：05 说 `points` = 学习点数；GameParams 的 `CrewSkill.tier` 是**按舰种的技能点消耗**，不是格位行号；而 `skill-grid` 的 `Cell.tier` 是格位行。P3 实现：`Skill.tier` 固定 null（格位行 P4 用 `SkillGrid.skillTierBySpecies` 填）；`points` = 按舰种 tier 值（全相同 → 该值，不同 → max；15.10 为 1–4，13 个 key 跨舰种不同）；`species` 取 tier map 六键（82 条全六类）。
- 低版本（<0.10）的 `CrewSkill` 形状（flat 字段 / 标量 tier）不处理；P3 按 15.10 现代形状，老版本分支配 `CompileOptions.version` 的解析结果（06）留待核。

### 4.3 信号旗：`Exterior` → `signals.json`

- 选择规则沿用旧导出：`key`（Param 名）含 `SignalFlag`（`PCEF*_SignalFlag`）且非 `hidden`；**不把涂装等其它 Exterior 混进 signals**。排序 `(sortOrder, key)`。
- 映射：`key` = Param 名；`name` = `@` + 实体 `title`；**15.10 SignalFlag 没有 `title`** → 用 `IdsKeys.exteriorName`（`@IDS_<UPPER>`），`description` 用 `IdsKeys.exteriorDesc`（`@…_DESCRIPTION`）；`icon` = `key`（或 `flags` 第一项；按前端图标文件名 `gui/signal_flags/<PCEF…>.png`）；`sortOrder` = 实体 `sortOrder`（缺省 0）；`modifiers` = `Exterior.modifiers`（同 §2.3 归一）。
- 旧数据的 `flags[]`（这面信号旗由哪些旗组成）在新 `Signal` 契约没有字段 → 不输出；若要保留需扩展（§7.2）。

### 4.4 传奇舰长天赋：`Crew.UniqueSkills` → `talents.json`（P3 只做静态描述）

- 来源：`Crew` 实体的 `UniqueSkills` 字典（每条：`id`、`battleGroup`、`sortIndex`、`maxTriggerNum` / 无限、`triggerAllowedShips`、`activators`、`effects`），以及 `Crew` 的 `index`（如 `PAW002`）、实体名（如 `PAW002_Jenkins`）。
- key：`<crew.index>_<sortIndex>_<sorted uniqueType 拼接>`（客户端 `IDS_TALENT_<key>`）。`name = @IDS_TALENT_<KEY>`（`IdsKeys.talent`）；`description = @IDS_TALENT_<KEY>_DESCRIPTION`（语种 / 组后缀按实体；查不到就省略）。`commander` 用 `Crew` 实体名；`icon` 用 `gui/crew_commander/talents/<key>.png`（按实体，可空）。
- `modifiers`：把各 `effects[].values`（base 块）里的 `CrewSkillModifier` 归一成 `ModifierValue[]`；`level_N` 覆盖、多次激活叠加、激活条件（activators / battleGroup / maxTriggerNum）**P3 不展开**，留 P5。
- `triggers`：`activators` 的 type 放 `Trigger.key`，kind 固定 `binary`，`descKey` 为 null（待核）；`uniqueSkills[].trigger` 用 activator type（多个用 `+` 连接）。
- **P3 不把天赋折进 `BuildEffects`**（`Build.talents` 只随 build 传递，`BuildEffects` 不折；07 §5.3 的 `talents` 也可先空）：激活语义复杂，P3 只把表做出来。

### 4.5 消耗品 / 特殊能力（P5，P3 只留边界）

- **消耗品**：`Ability` 实体（15.10 有 209 个）+ Ship 的 `ShipAbilities` 槽位（`AbilitySpecial`、`AbilitySlot0..4`）。`Ability` 的 category `modifiers` 与 `effectFields.artilleryDistCoeff` 是「消耗品生效期间」的修正（如侦察机射程、防御型防空炮火）。**P3 不解析、不折叠**；`ShipStats.consumables` 仍是 null（P5）。
- **特殊能力**：15.10 **没有 `Special` 这个 ParamType**（`ParamType` 无该枚举，类型分布里也没有）。它们是组件内的段：`hull.specials.RageMode`（Combat Instructions）与主炮组件 `SwitchableModeArtilleryModule`（切换射击模式）。P5 按 special abilities 的语义建模。**不要把「Special 实体」写进实现计划。**
- P5 的状态机（语义参考）：`AlwaysOn` / `Binary` / `HealthScaledReload` / `Consumable` / `StackingPerCount` / `StackingRepeated` / `Heat` / `InnateAdrenaline`。P3 不建这个状态机；`BuildEffects` 只收常驻贡献，`Build` 里的 `allTriggersMet` / `healthPercent` 字段先占位（P3 只接受 false / 忽略）。

### 4.6 升级品适用范围：照客户端 `isModApplicable`，空列表不是「全匹配」

客户端语义（我们采用同一判定；`ship.name` 是内部名如 `PASB017_Montana_1945`，tier = `ship.tier()`，species/nation/group 来自 `Ship`）：

```text
if excludes contains ship.name            -> false
inShips = ships contains ship.name
if group     not in group       -> return inShips
if nation    not in nation      -> return inShips
if shiptype  not in shiptype    -> return inShips
return shiplevel contains tier || inShips
```

- **空列表 ≠ 匹配全部**：`group/nation/shiptype` 缺项（空）时成员判断为 false，会落到 `return inShips`；全部为空且不在 `ships` → 谁都不适用。这一点容易写反。
- 05 的 `AppliesTo` 原只有 `ships/excludes/shipTypes/tiers/nations`，**没有 `group`**；若前端仅凭 `appliesTo` 过滤，会与客户端语义不一致（`group` 参与判定）。**P3 已定**：给 `AppliesTo` 增第 6 个字段 `groups`（05 §5.2 + TS + Java 三处同步），`OptionExtractor.isModApplicable(Ship, Modernization)` 按上面的顺序判定；前端 07 §5.1 按 `appliesTo` 过滤。
- 判定结果只用于「这艘船能不能装」；`Orchestrator` 不校验 `appliesTo`（自动测试可绕过）。

---

## 5. Java 类设计（P3 已实现）

> `build/` 已按本文设计落码 9 个类 + 3 个资源（09 §8.1）；下面是最终落地的类型与职责。设计原案中未单列 / 调整的项已就地注明；以代码与 09 §8 为准。

### 5.1 已落码的新类型与职责

| 类（`build` 包） | 职责 / 形状 |
|---|---|
| `ModifierOp` (enum) | `MUL / ADD / MIN / MAX`；`wire()` → `mul/add/min/max` |
| `ModifierMeta` (record) | 一个名字的 `op`, `base`, `measure`, `digits`, `positive`, `titleKey`；`toEmit()` → `emit.ModifierMetaTable.Meta` |
| `ModifierCatalog` | 不可变 `name → ModifierMeta`；`standard()` 由资源 `modifier-settings.json` + 缺口 / caps 清单构建（**565 名**）；`meta(name)` 可空；`toTable(names)` / `toTableAll()` → `emit.ModifierMetaTable` |
| ~~`ModifierSpec`~~（未单列） | P3 直接用 `emit.ModifierValue` 作提取 / 折叠中间体（`OptionExtractor.parseModifiers` 的输出）；`excludedConsumables` 解析时当控制键跳过，另存 `SkillTraits` |
| `OptionExtractor` | `extract(index[, catalog[, warnings]])` → `Result`（`equipment` / `signals` / `talents` / `commanders` + `unknownModifiers` + 4 张 key 查找表）；`parseModifiers(...)`；`isModApplicable(Ship, Modernization)`；不含 `view` |
| `Build` (record) | `selection`, `modernizations`, `skills`, `signals`, `talents`, `allTriggersMet=false`, `healthPercent=100`；构造时去 null / 去重 / 按 key 排序；`Build.stock(ship)` |
| `BuildEffects` (record) | `EffectiveModifiers effective`, `List<String> activeConditions`, `boolean mergesFireZones`, `Set<String> unknownModifiers`；`resolve(ship, build, index[, catalog])`；`bundle()` |
| `EffectiveModifiers` (record) | 工厂消费形状：P3 仅 `ModifierBundle bundle`；`identity()`；P5 再预留 `spotterRangeCoef`、reload 通道倍率等 |
| `SkillGrid` | 资源 `skill-grids.json`（5 个布局）→ `table()` / `table(build)` / `layoutFor(build)` / `skillTierBySpecies(...)` / `tierOf(species, skillKey)` |
| `TechTree` | `build(index[, warnings])` → `TechTreeTable`（15.10：1246 ships / 66 (nation,species) / 14 nation，+1 warning） |

### 5.2 数据流

```text
GameParamsIndex ──OptionExtractor──▶ emit.EquipmentTable / SignalsTable / TalentsTable / CommandersTable
                     │                                      └─▶ meta/*.json（P4 写出）
                     ├──▶ ModifierValue（name + 按舰种值；exclusions 跳过） ← 也供折叠
                     └──▶ SkillGrid / TechTree（各自静态入口）
                                  ▲
Build（Selection + 选定 modernizations/skills/signals/talents）
        │ BuildEffects.resolve(ship, build, index)
        ▼
BuildEffects.effective() : EffectiveModifiers { ModifierBundle bundle }
        │  bundle() → Orchestrator.shipStats(ship, build.selection(), bundle, ship.tier(), index)
        ▼
ShipStats → Derived.core(...) → ViewBuilder（P4/P6）→ view

modifier-meta：ModifierCatalog → ModifierMetaTable（emit 契约，schema 1）
```

- `BuildEffects.resolve` 输入：`Ship`（species / tier / group / nation 判定）、`Build`、`GameParamsIndex`（按 key 找 Modernization / Crew / Exterior / 技能）。输出不可变 record。
- **`Build` 不装 `Ship` / `GameParamsIndex`**：大对象不进 record，resolve 时传参；便于缓存和单测（这是 Java 侧自己的取舍）。
- 现有 `Orchestrator.shipStats(ship, selection, bundle, level, index)` **签名不变**，P3 直接复用；P5 需要动态系数时再加接受 `EffectiveModifiers` 的重载（P3 不提前改）。
- 未做 `BuildEffects.stats(...)` 便捷方法；调用方用 `BuildEffects.resolve(ship, build, index).bundle()` 再传 `Orchestrator.shipStats(...)`（09 §8.4）。
- **不要**在 P3 引入 provenance / `Recorder` / `EffectCoeff` / `ReloadCoeffs` 那套结构（10 §4）；它们对 P3 没有消费方。P5 若需要动态系数，用什么 record 到那时定。
- 字段名对齐 07 §5.3 的 `CalcRequest`：`selection`, `modernizations`, `skills`, `signals`, `talents`；`triggers` / `health` 是 P5 才启用的可选输入（P3 已以 `Build.allTriggersMet=false` / `Build.healthPercent=100` 占位并忽略）。

### 5.3 已落码的签名（P3 ✅）

```java
public record Build(Selection selection, List<String> modernizations, List<String> skills,
                    List<String> signals, List<String> talents,
                    boolean allTriggersMet, Integer healthPercent) {
    public static Build stock(Ship ship) { ... }   // Selection.stock + 空列表 + false + 100
}

public record BuildEffects(EffectiveModifiers effective, List<String> activeConditions,
                           boolean mergesFireZones, Set<String> unknownModifiers) {
    public static BuildEffects resolve(Ship ship, Build build, GameParamsIndex index) { ... }
    public static BuildEffects resolve(Ship ship, Build build, GameParamsIndex index, ModifierCatalog catalog) { ... }
    public ModifierBundle bundle() { return effective.bundle(); }
}

public record EffectiveModifiers(ModifierBundle bundle) {
    public static EffectiveModifiers identity() { ... }
}
```

> 与设计原案一致；另加带 `ModifierCatalog` 的 `resolve` 重载（测试 / 自定义目录用）。`Build` 构造时去 null、去重、按 key 排序；`BuildEffects.resolve(..., index)` 内部走 `OptionExtractor.extract(index, catalog)`（09 §8.1）。

### 5.4 折叠算法（`BuildEffects.resolve` 的核心）

```java
// 1) 收集贡献（固定顺序：modernizations → skills → signals；各自按 key 排序）
List<Contribution> contribs = new ArrayList<>();
for (String key : sorted(build.modernizations())) contribs.addAll(modernization(key).modifiers());
for (String key : sorted(build.skills()))        contribs.addAll(alwaysOnSkillModifiers(key)); // 顶层 modifiers，排除 lastChance* 动态名
for (String key : sorted(build.signals()))       contribs.addAll(signal(key).modifiers());
// talents / consumables / specials：P3 不折（§4.4 / §4.5）

// 2) 按名字折叠（逐条：按 species 取标量；缺列 → 跳过）
for (Contribution c : contribs) {
    ModifierMeta m = catalog.meta(c.name());
    if (m == null) { unknown.add(c.name()); continue; }   // 不抛错、不静默
    Double v = c.valueFor(species);                        // 缺该舰种列 → null → 跳过
    if (v == null) continue;
    switch (m.op()) {
        case MUL -> coef.merge(c.name(), v, (a, b) -> a * b);   // 从 1.0 起
        case ADD -> bonus.merge(c.name(), v, Double::sum);       // 从 0.0 起
        case MIN -> caps.merge(c.name(), v, Math::min);
        case MAX -> caps.merge(c.name(), v, Math::max);
    }
}
ModifierBundle bundle = ModifierBundle.of(coef, bonus, caps);   // 无贡献可直接返回 identity()
```

- **初值**：`coef` 的每个名字从 `meta.base`（mul=1.0）起乘；`bonus` 从 `meta.base`（0.0）起加；`caps` 从 `meta.base`（cap 默认）起取 min/max（上面的 `merge` 初值同理用 `meta.base`）。即「没有来源的名字 → 恒等」。
- **空贡献**返回 `ModifierBundle.identity()` 或等价空 bundle；`Build.stock(ship)` 的结果必须与 `identity()` 行为一致。
- **顺序**：来源顺序固定、来源内按 key 排序。double 下乘 / 加虽近似可交换，但固定顺序保证重复编译字节稳定（05 §1 确定性要求）。
- **不要**在 P3 做「按 op 自动 apply」的 `ModifierBundle.apply(base,name)` 便利方法：P2 公式已按 `coef/bonus/cap` 显式读，保持只有一种读法。
- **不变量（写测试）**：
  1. `op==MUL ⇒ base==1.0`；`op==ADD ⇒ base==0.0`；`op==MIN/MAX ⇒ base` 是有限默认值（不 NaN / Infinity）。
  2. 同一名字的贡献只能进一个桶（由 op 决定）；`coef` / `bonus` / `cap` 的读法与 catalog 一致。
  3. `unknownModifiers` 去重、排序、不进入 bundle。
  4. `Build.stock(ship)` ⇒ `identity()` 行为；空列表 / 空选择不改变 stock 数值。
  5. 缺列 species → 不参与；不得用 1.0 / 0.0 补。
- **`EffectiveModifiers`**：P3 只 `record EffectiveModifiers(ModifierBundle bundle)`；`BuildEffects.effective()` 返回它。P5 的 `spotterRangeCoef` / reload 倍率作为预留，不落字段。`BuildEffects.mergesFireZones` 在所选技能带 `fireResistanceEnabled: true`（防火专家）时为 true。

### 5.5 边界约定

- 解析单个 modifier 失败（类型不符、空名、非数值、非 dict）→ 跳过该条 + warning（不要整船失败）。
- 同一个名字出现多次、来源重复（如同一槽给了两个升级品）→ P3 不做槽位校验；`Build` 是调用方给的 key 列表，去重后按 key 处理；非法 / 未知 key → 忽略并记入（P6 的 `ignored`）而不是崩。
- 任何异常都不能让全量编译中断：unknown modifier / 未知 key 都是审计，不是错误。
- 数值精度：双精度，和 P2 一致；不模拟 f32。fold 后数值仍由 1e-4 相对容差与 golden 对比（stock 无变化；build golden 另说，见 §6）。

---

## 6. 测试与验收（P3 ✅ 已实现：48 个新测试 / 5 类；总 101 tests / 15 类全绿）

P3 已新增 48 个测试（5 类）：`build/ModifierCatalogTest` 4、`build/OptionExtractorTest` 18→19、`build/BuildEffectsTest` 14（2026-12-25 删）、`build/SkillGridTest` 6、`build/TechTreeTest` 6（实际覆盖见 09 §8.3）。以下是设计时的用例清单（均已落地）：

1. **Catalog 覆盖**：63 个已接线的名字全部可分类（其中 `GMSigmaCount` 补 mul）；`FormulaLedger.ENTRIES[].modifiers` 的 **64 个名字**全部可分类；每个 `op/base` 不变式；`GMMaxDistAbsoluteCap` min/base 9999999；未知名字 → `meta(name)==null`。
2. **折叠**：`mul` 1.1×0.9 → 0.99；`add` 0.1+0.05 → 0.15；`min` 取小；空列表 → identity；同来源 / 多来源同名按 op 折；重复 + 排序 → 结果稳定。
3. **按舰种**：per-species 值在 Cruiser / Battleship 下不同；缺列 → 跳过；统一标量 → `value`；species → speciesValues 的归一形态（全相等时是 value）。
4. **未知名字**：虚构未登记名 → 不抛、不进 bundle、`unknownModifiers` 非空（去重排序）；`api.CompileReport` 字段可接。15.10 全量审计实测 **17** 个（09 §8.2）。
5. **提取**：Modernization 的 `slot/unique/appliesTo/modifiers`；技能 key / nameAlt / description 与 `LogicTrigger` 映射；信号旗只含 PCEF SignalFlag 且按 sortOrder；天赋 key；`appliesTo` 的 `isModApplicable` 边界（空列表、ships 覆盖、excludes、group）。
6. **Stock 恒等**：`BuildEffects.resolve` 的 stock build → bundle 行为等于 identity；`Orchestrator.shipStats` stock 结果不变（P2 的 8 船 golden 仍全绿）。
7. **非 stock 手算锚点**（P3 已锁）：Gearing stock `reload 3.0 s`、`DPM_HE 216000`、`range 11.12 km`、`sigma 2.0`。`PCM013`（`GMShotDelay=0.88`）→ `reload 2.64 s`、`DPM_HE 245454.545`；`DefenseHp` → Gearing health 19400→22900、Hindenburg 51900→56400；混合 build（PCM013+DefenseHp+GmReloadAaDamageConstant+PCEF005）→ reload 2.508 / health 22900 / speed 37.8；`GMMaxDistAbsoluteCap=9000` → 射程 11.12→9.0 km。build golden：8 个真实 build 场景全卡对拍（08 §3.2.3 / 09 §10.15，P5 补）；信号旗 / talents / 条件触发仍只有手算锚点。
8. **`modifier-meta` 契约**：形状 `{schema:1, modifiers:{...}}`（已有 `ContractSerializationTest` 锚点）；`ModifierCatalog.toTable(names)` 已产出表（`titleKey` 暂 null）；覆盖闭合（出现过的名都在表内）在 P4 写出 / 契约自检时断言；`op` 枚举合法、`base` 有限；`measure` 词表与 05 §5.5 一致。
9. **确定性**：同一输入重复 build → 同字节（除 manifest 时间）；数组按 key 排序。

> 验收口径：P3 以「折叠语义正确 + 选项提取完整 + 未知名审计 + stock 不变」为完成；不要求实现条件技能 / 动态效果（P5）。

> **实际验收（2026-12-21）**：101 tests / 15 个测试类全绿（P3 48 新 / 5 类）；`ModifierCatalog` 565 名；`OptionExtractor` 136 / 82 / 14 / 33 / 670 + unknown 17；`BuildEffects` 锚点见上；`SkillGrid` 5 布局；`TechTree` 1246 / 66 / 14 + 1 warning。结果与偏差详见 09 §8。

---

## 7. 风险、待定与待办

### 7.1 风险 / 坑（已核对）

| # | 事 | 影响 / 处置 |
|---|---|---|
| 1 | **`GMSigmaCount` 不在 `MODIFIER_SETTINGS`**，也不在缺口清单；Java 以 coef 读它 | ✅ P3 已显式补 `mul`（565 名之一）；带它的选项可正常折叠 |
| 2 | `MODIFIER_SETTINGS` 缺 7 个 Java 已读名（5 靠缺口清单、1 cap、1 见上） | catalog = 表 + 缺口 / caps 常量；每条带出处；不要只查表 |
| 3 | `base_value ∉ {0,1}` 的 5 条是展示型 | 不参与折叠分类；出现在选项中 → unknown，不猜 |
| 4 | `reloadFactor` 语义易写错（旧稿曾以为改主炮 / 鱼雷装填） | 它只展开为消耗品 reload 目标（✅ 09 §10.18）；主炮 / 鱼雷 / 副炮读 `GMShotDelay` / `GTShotDelay` / `GSShotDelay` |
| 5 | `GMMaxDistCoeff` 不是真实名（旧稿曾用） | 真实名 `GMMaxDist`；`ContractSerializationTest` 里的仅测试字符串，可留 |
| 6 | `AppliesTo` 缺 `groups`，而 `isModApplicable` 用 group；空列表不是全匹配 | ✅ P3 已加第 6 个字段 `groups`（05 + TS + Java 同步）；判定照 §4.6 |
| 7 | `ModifierValue` 没有 `excludedConsumables` | ✅ 不扩契约，另放内部表 `skillTraitsByKey`（`parseModifiers` 仍跳过该控制键） |
| 8 | `Skill.tier` / `points` 语义未定（GameParams 的 `tier` 是技能点消耗，网格行是另一回事） | ✅ P3 已定：`Skill.tier=null`；`points` = tier 按舰种值（不同 → max）；`species` 取 tier map 六键。见 09 §8.2 |
| 9 | 技能触发项与常驻项混写 | `equipment.skills[].modifiers` 只放顶层 `modifiers`；`LogicTrigger.*` 只进 `triggers`；`BuildEffects` 不折触发项 |
| 10 | 缺列 / 活动舰种用 1.0 填会伪造加法结果 | 缺列 → 跳过（§2.3） |
| 11 | 版本 / 设置漂移 | catalog 绑定当前快照；`CompileOptions.version` 只是标签或技能键分支提示，不用于 settings 切换；新版本重生成表 + `unknownModifiers` 报警 |
| 12 | `FormulaLedger` 缺 4 个已读名字 | ✅ 已补 `GSMAlphaFactor` / `GMHECSDamageCoeff` / `rocketBurnChanceBonus` / `bombBurnChanceBonus`（64 distinct 全可分类） |
| 13 | 没有 P3 golden | P5 已补 8 个 build 场景全卡 golden（09 §10.15）；信号旗 / talents / 条件触发仍手算锚点 |
| 14 | 确定性 | 排序 / 固定来源顺序；不要 HashMap 迭代顺序直接出数组 |

### 7.2 契约待定（P3 已落地：已定 / 仍待定）

- ✅ `AppliesTo.groups`（§4.6）：已加第 6 个字段（05 §5.2、TS、Java）；`isModApplicable` 使用它。
- ✅ `excludedConsumables`（§2.3）：不进 emit；内部走 `OptionExtractor.SkillTraits`，消耗品 reload 展开已使用（09 §10.18）。
- ⬜ `modifier-meta.titleKey` 命名空间（`IDS_PARAMS_MODIFIER_<NAME>`）与是否下发（`measure` 词表已按 05 §5.5 对齐）；P3 `ModifierCatalog` 的 `titleKey` 统一为 null。
- ✅ `Skill.tier` / `Skill.points`：`tier=null`；`points` = tier 按舰种值（不同 → max）；`Trigger.key` = `triggerType`（没有则 skill key）、`descKey` 按 §3.3；`Signal.flags` / `Modernization.cost` 未做（不扩契约，旧字段不输出）。
- ✅ `CommandersTable.skillInstances` / `icon`：P3 置 null；`uniqueSkills` = 原始 48 条；`talents` = 33 个 token（09 §8.2）。
- ✅ `AppliesTo` 的 `ships` / `excludes`：已统一用**内部名字**（客户端语义；旧站点数据用了数字 id）。

### 7.3 待办（P3 阶段项已完成；余下归 P4 / P6）

**P3 已完成（2026-12-21，09 §8）**：

1. [x] `ModifierCatalog`：15.10 `MODIFIER_SETTINGS` 快照（资源 `modifier-settings.json`）+ 缺口 / caps 常量 + `GMSigmaCount` → **565 名**；`FormulaLedger` 4 名已补（64 distinct）。
2. [x] `OptionExtractor`：Modernization / Skill / Signal / Talent / Commander；`unknownModifiers` 审计（全量 17）；`isModApplicable`；稳定排序。`SkillGrid` / `TechTree` 各自独立类（未放进 `OptionExtractor`）。
3. [x] `Build` / `BuildEffects` / `EffectiveModifiers`：常驻折叠 + species + 未知名收集 + stock 恒等；未改 `Orchestrator`。
4. [x] `modifier-meta` 的 `ModifierCatalog.toTable(names)` / `toTableAll()`（`ModifierMetaTable`）；覆盖闭合留给 P4 写出时自检。
5. [x] 单测（§6）已完成（48 个新测试 / 5 类）；05 / TS 已扩 `AppliesTo.groups`。`excludedConsumables` 留 P5，P4 `view` / `meta` 接线未做。
6. [ ] P4 写 `meta/*`；P6 `calc` 用 `BuildEffects` 组装 `Build`（空选择 == stock）。

---

## 附录 A：参考实现对照（非规范）

> `wows-toolkit` 是参考实现，不是规范；下列只说明「我们参考了它的什么、出处是哪」。Rust 行号会随上游变，以注释里的客户端脚本出行为准。结构 / 类名按 Java 自己决定（10 §4 / §6）。

| 参考（wows-toolkit / 客户端） | 参考了什么 | Java 对应 / 我们的取舍 |
|---|---|---|
| `ttx/modifiers.rs` 的 `Combine` / `ModifierBundle::from_modifiers` / `fold_modifier_values` | 按 `MODIFIER_SETTINGS.baseValue` 分 mul/add、ABSOLUTE 取极值；`KNOWN_ADDITIVE` / `KNOWN_MULTIPLICATIVE` / `KNOWN_CAPS` 缺口清单 | `build.ModifierCatalog` + 折叠算法（§2.2、§5.4）；`ttx.ModifierBundle` 三桶已落码。**不采用**：`ModifierError` 抛错（改 `unknownModifiers` 报告）、species 默认 1.0、provenance `sources` |
| `ttx/modifiers.rs` 的 `reload_factor_targets` / `RELOAD_FACTOR` | `reloadFactor` 展开成 `otherConsumablesReloadTime` + `<type>ReloadCoeff`，受 `excludedConsumables` 约束（`CommonConsumables/ConsumableUtils.py:11-24`、`ConsumableConstants.py`） | P5（消耗品）；P3 只折原值；`excludedConsumables` 解析时跳过（§2.5 / 09 §8.1）。先按 15.10，不引版本化目标表 |
| `ttx/effects.rs` 的 `Effect` / `EffectKind` / `EffectsState` / `EffectActivation` / `SituationFacts` / `EffectiveModifiers` | 效果种类与默认激活（`AlwaysOn` 默认 On；`Binary` / `Consumable` 默认 Off；`HealthScaled*` 默认满血；stacking / heat 默认 0）；技能顶层 modifiers 常驻、`LogicTrigger` 单独条件 | **P3 不建状态机**：只折常驻；`BuildEffects` / `EffectiveModifiers` 保留接口位置；条件 / dynamic 在 P5（§2.5） |
| `wows-ship-stats/src/build.rs` 的 `Build` / `BuildEffects` / `Triggers{Unmet,All,Skills}` / `health` / `active_conditions` / `merges_fire_zones` | 输入输出形状与 stock 默认（`Triggers::Unmet` → 条件全关）；`Build` 有 ship / skills / upgrades / triggers / health | `build.Build` / `BuildEffects`（§5.1）按 calc 请求字段简化：`allTriggersMet`、`healthPercent`；P3 只折常驻（`allTriggersMet=false`）；`mergesFireZones` 占位；不引生命周期参数 / `BuildError` 细节 |
| `wows-query/src/loadout.rs`、`upgrades.rs`、`skills.rs`、`commanders.rs` | 从 GameParams 提 Modernization / Skill / Commander / Talent 的口径：去重、键、`isModApplicable`、unique commander（`personality.isUnique`）、`skillInstances` | `build.OptionExtractor`（§4）；契约按 05；别名 / 模糊搜索（query 的解析层）不引入 |
| `scripts/gen_modifier_settings.py` → `modifier_settings_data.rs`（client build 11791718） | 客户端 `MODIFIER_SETTINGS` 转写（`measure / base_value / round_digits / positive / hidden / …`）+ 版本覆盖结构 | P3 的 catalog 数据源；先取当前一张表，版本 gating 后续（`CompileOptions.version` 只是标签 / 技能键分支提示） |
| `scripts/skill_grids.json` / `skill_grid_data.rs` | 4×6 技能格布局（D11 / 05 §5.4） | `skill-grid.json` 的内置布局常量（**不是 modifier 折叠**） |
| `wows-replay-insights/src/build/modifiers.rs` 的 `ModifierSet` | （**反面参考**）按名字名单的启发式折叠，注释自认 burn-chance 名字会错 | 不采用；分类必须以 catalog 为准（§2.2） |
| `ttx/orchestration.rs:112`（`GMSigmaCount`） | `sigma * fc_coef * modifiers.coef("GMSigmaCount")`：乘法用法 | catalog 补 `mul` 的旁证（§1.3） |

**客户端语义出处（正文引用，wows-toolkit 注释转引的客户端反编译脚本）**：

- 同名折叠：`Components/ModifiersComponent.py:109`、`CrewModifiers.py:95`、`ma6320f36/ttx/TTXFactory.py:61`。
- `MODIFIER_SETTINGS` 表：`mbf4783af/ModifierSettings.py:359`；ABSOLUTE / cap：`ModifierValueType.py:163`、`m65e88a3f.py:1989`（`GMMaxDistAbsoluteCap` 默认 9999999.0）。
- 缺口清单来源：`ModifiersApply.py:44/48/57/498/499/509/521/529`（burn 系数、torpedoSpeed、speedCoef、buffs*）、`FactoryDurability.py:8`（`uwCoeffMultiplier`）、`FactoryArtillery.py:74` / `FactoryTorpedoes.py:78`（`yawSpeedBonus`）。
- 动态 reload：`ModifiersApply.py:580-607`、`Artillery.py:200`、`TorpedoesReloadManagers.py:262`、`ATBA/m41dd1280.py:93`（`lastChanceReloadCoefficient*` 通道）。
- `reloadFactor` 展开：`CommonConsumables/ConsumableUtils.py:11-24`。

**没有引入的（详见 10 §4）**：newtype 单位、Option 类型树、`Recorder` / provenance、`EffectCoeff` / `ReloadCoeffs`、`MountPoint` 全量图、51 项派生、parse-time 组件图。我们只有 `ModifierBundle` 三桶 + 自己的 `build` 模型。
