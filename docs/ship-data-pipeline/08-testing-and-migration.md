# 08 · 验证、回归与迁移

> 状态：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅（24 个测试类 / 145 个单测 / 8 船 golden + 1246 船全量 golden）**；**P6 ⬜ 未开始** · 2026-12-23（SPI 的 by-bearing 真实 facings 留 TODO，见 09 §11；版本政策 05 §9）
> 配套：[03 TTX 引擎](./03-ttx-engine.md) · [04 修正规则](./04-modifiers-and-effects.md) · [05 产物契约](./05-output-contract.md) · [06 库 API 与文件 I/O](./06-library-api-and-io.md) · [07 前端改造](./07-frontend-refactor.md)
> 验证主线是 **Java 单测 + 金样本**；`wows-toolkit` 只是参考实现，对拍是回归手段，不是规范（见文末附录）。

---

## 0. 当前验证状态（2026-12-21）

最近一次实跑 `mvn -o -pl wows-replay-wg-shipdata test`（JDK 25，本机）：

```text
Tests run: 101, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

- **2026-12-25（当前）**：**24 个测试类 / 145 个用例**。技能 / 插件加成计算层已删：去 `build/BuildEffectsTest`（14）、`build/SkillTraitsTest`（4）、`ttx/P5BuildGoldenTest`（1）及 `golden/p5-builds.json.gz`；`build/OptionExtractorTest` 18→19（+`skillTraitsExposeTheNonNumericControlFields`）。见 09 §10.19。
- 2026-12-24 历史状态 **26 个测试类 / 163 个用例**：新增 `ttx/MountedComponentTest`（3）、`build/SkillTraitsTest`（4）、`view/ViewBuilderTest`（11），用手写的 `MiniGameParams`，不需要真实样本，缺 15.10 数据时也会跑。
- （历史）**23 个测试类 / 145 个 `@Test`**（2026-12-23 收尾）：P0/P1 27（6 类）+ P2 26（4 类）+ P3 48（5 类）+ P4/P5 42（8 类；新增 `ShipDataCompilerTest` 10、`ContractCheckTest` 6、`BearingTest` 6、`AircraftDetailsTest` 2、`SpecialAbilitiesTest` 3、`P5DerivedGoldenTest` 2、`P5FullStatsGoldenTest` 2、`P5DetailsGoldenTest` 2、`P5BuildGoldenTest` 1；另有 P2 类在 P5 补充的用例）。全量清单见 §3.1 表。
- **8 船 golden**：`src/test/resources/golden/*.json`；`GoldenSamplesTest` 8/8 通过（除 consumables 的全字段 + derived 核心 9 项）。
- **真实样本**：`temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data` → 24,496 实体 / 1,246 Ship；`ship map warnings: 0`。
- 测试总耗时约 15s（surefire 各类耗时合计，含真实样本解码；`OptionExtractorTest` ≈2.9s）。
- **已全部完成**：P4 产物 / ViewBuilder / 契约自检 / 库 API E2E、P5 扩展卡面（含全量 golden）。**还没开始**：P6 `calc` / 前端。
- 真实样本相关测试用 `Assumptions.assumeTrue(...)`：样本不在时被 **skip**、不 fail。「145 全绿」= **Tests run 145 / Failures 0 / Errors 0 / Skipped 0**；看到 Skipped > 0 先补样本，别把 skip 当通过。

**P2 的验证边界**（P2 守住这些）：

- ✅ 9 个卡面分区：durability、mobility、underwaterMobility、battery、armor、artillery、secondaries、torpedoes、visibility。
- ✅ derived 核心 9 项：`MainBatteryBarrels`、`MainBatterySalvoDamage`、`MainBatteryDamagePerMinute`、`MainBatteryDispersionAtStockRange`、`MainBatteryVerticalDispersionAtStockRange`、`MainBatterySigma`、`SecondaryDispersionAtStockRange`、`SecondaryVerticalDispersionAtStockRange`、`TorpedoTubes`。
- ⬜ P5 才做：consumables、anti-air（AA）、特殊能力、其余 42 项 derived、机组 / 空袭 / 深弹。
- 说明：`ShipStats.fireControl` 在 P2 恒为 null —— 火控不单独成段，只把 `maxDistCoef` / `sigmaCountCoef` 折进主炮射程与 σ。

**P3 的验证边界**（2026-12-21 已实现，48 个新测试 / 5 类）：

- ✅ `ModifierCatalog`：565 个 known 名（550 + 10 mul 缺口 + 3 add 缺口 + cap + `GMSigmaCount`）；63 个代码读取名 + 64 个 ledger distinct 名全部可分类。
- ✅ `OptionExtractor`：15.10 实测 137 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders；全量 `unknownModifiers` 17；`isModApplicable` 用 `AppliesTo.groups`。
- （曾实现，**2026-12-25 已删**）`BuildEffects`：stock 恒等（8 船）、PCM013 / DefenseHp / 混合 build 手算锚点、四种 op、缺列 / 坏值跳过、cap、`lastChanceReloadCoefficient*` 跳过、确定性、未知 key 忽略。
- ✅ `SkillGrid`：5 个布局（15.10 → 15.2.0）；`TechTree`：1246 ships / 66 (nation,species) / 14 nation + 1 条缺失 next 引用 warning。
- ⬜ 仍不做：条件 / 动态效果（P5）；`meta/*.json` 写出 / `view`（P4）。

---

## 1. 验证策略总览

```text
客户端反编译出处 + 常量（语义依据；FormulaLedger 33 条）
        │
        ▼
Java 单测（P0/P1/P2/P3 现状：15 类 / 101 个）
        ├─ 手算 / 边界 / 锚点（P0/P1 27 个 + P2 26 个 + P3 48 个）
        └─ 8 船 golden（回归快照，1e-4 相对容差）
        │
        ▼
（P4 ✅）库 API compile → out/ → 契约自检（05 §7）
        │
        ▼
（P6 ⬜）calc：空 selection 的 view == ships/<id>.json 的 view；前端 E2E（07 §9）
```

- 数值正确性 = 客户端公式出处 + 单测 / 金样本；参考实现的输出只用来发现偏差。
- 金样本不是规范：对不上先查客户端出处；确认是参考实现怪癖或我们有意设计差异 → 登记（§8），不盲目对齐；若我们错 → 改 Java 并重生成 golden。
- golden 冻结的是 15.10 的一次输出快照；改公式或升版本 → 重新生成并审阅差异。
- 分层：纯函数 / 实体 → 单测；整卡 → golden；契约 → 序列化单测 + P4 自检；接口 → P6 calc 集成；页面 → P6 E2E。

---

## 2. 基线导出（P6 迁移前一次性；尚未执行）

- 时机：**动前端之前**（P6 第一步，`ship-data.ts` 还能跑的最后一刻）。用本地 dev + CDP / 无头脚本，对旧列表里的全部可查舰船（约 1,246 艘）调用 `loadShip` + `buildShipStats`，导出旧结构快照：
  ```jsonc
  { "shipId": "3540956368", "index": "PZSC719", "sections": [
      { "key": "artillery", "blocks": [ { "key": "main", "title": "主炮", "rows": [
          { "label": "装填时间", "value": "12.5 秒" } ] } ] } ] }
  ```
- 存放：`wows-replays-web/.probe/baselines/`（项目内临时目录；不入库），生成脚本放 `.probe/`。
- 用途：① 新产物是否漏分区/漏行（结构对照）；② 数值差异抽查（单位/舍入/修正规则）；③ **不要求逐字相等** —— 旧 TS 口径可能有简化/误差。
- 差异先查客户端出处；确认后写入「差异登记表」（§8）：`旧值 / 新值 / 船样本 / 原因（旧 bug、口径修正、单位不同、缺数据）/ 审阅`。
- 状态：**⬜ 未执行**。若 P6 开工时旧前端已不可跑，至少保留 5 类船（DD/CA/BB/CV/SS）的旧 JSON 抽样，并在交付里说明。

---

## 3. 分层测试清单

### 3.1 Java 单元测试（现状 ✅：21 类 / 137 个，全绿；下表为 P0–P3 原表，P4/P5 新增行见下）

| 测试类（`com.shinoaki.wowsreplay.shipdata.*`） | 数 | 阶段 | 覆盖 |
|---|---:|---|---|
| `emit/ContractSerializationTest` | 4 | P0 | `isPaperShip` 键名（`@JsonProperty`）、null 字段省略、`modifier-meta` 带 schema 形态、`ShipVo` / `Manifest` 序列化样例、枚举 81/51 与首末名 |
| `pickle/GameParamsPickleReaderTest` | 9 | P0 | 手工 pickle：dict 标量、NEWOBJ+BUILD、TUPLE1–3 / MARK / APPEND、OBJ / REDUCE(`copy_reg._reconstructor`)、proto4（STACK_GLOBAL / MEMOIZE / FRAME / SHORT_BINUNICODE）、py2 bytes UTF-8→latin1、LONG1 负数、未知 GLOBAL / opcode / 截断、BUILD tuple state |
| `gameparams/GameParamsFileTest` | 3 | P0 | 真实样本大小 / 魔数（缺失则 skip）、缺失 / 空 / 非 zlib 拒绝、反转 + inflate 往返 |
| `gameparams/GameParamsRootTest` | 1 | P0 | `{"":…}` / 扁平 dict / list / tuple 4 种顶层形态 + 非法 |
| `gameparams/GameParamsRealDataTest` | 7 | P1 | 全量 24,496 实体与类型分布（Ship 1,246 / Unit 7,437 / Projectile 3,310 / Gun 2,469 / Aircraft 894 / Crew 670 / Ability 209 / Modernization 137…）、warnings 0；Tianjin 字段 / 噪声过滤 / 槽位 / stock / 组件 / 成本；航母空槽；Bogue 双 Hull + ATBA；鱼雷 prev 链；全部 1,246 Ship 映射无异常 |
| `model/FieldsAndIdsKeysTest` | 3 | P0/P1 | `Fields` 读取与类型不符告警；`RawParamMapper` 未知类型 + 噪声字段过滤；`IdsKeys` 规则 |
| `ttx/ComponentsFactoryTest` | 6 | P2 | Gearing 组件快照与 stock selection、floodProb 推导、Tuple ammoList、hasTraverse、armor 原始表、硬点字典序；Tianjin hull / ATBA；Bogue EngineDefault / 无 artillery / 两套 hull+secondaries；Nagato A/B_Hull；Balao 水下 / 电池 / depthSpeedCoefs；硬点谓词 |
| `ttx/FactoriesTest` | 10 | P2 | 六分区 factory 手算锚点；modifier 折叠（health、speed、uw 防护、burn、cap、大炮隐蔽系数）；散布 ×30 与 NC 271.43m；射程 cap；shell 伤害 / 穿深 / 起火 / 备弹；副炮分组 label；鱼雷；空分区 → null；`FormulaLedger` 与 `FormulaId` 一致 |
| `ttx/GoldenSamplesTest` | 8 | P2/P5 | 8 船 golden：`ShipStats` 全字段、derived 核心 9 项、consumables、modifier 折叠、mergesFireZones、结构锚点、15.10 无 Defensive AA Fire 锁定 |
| `derived/DerivedCoreTest` | 6 | P2 | Gearing 派生行序 / 手算值 / `toShipVo()`；modifier 缩放 σ 与散布；Bogue 只有副炮散布；Balao / Hindenburg 锚点；`mountSalvo` 语义；`StockRanges` 与无主炮边界 |
| `build/ModifierCatalogTest` | 4 | P3 | 565 名、op/base、gap/cap、unknown/toTable 排序、63 代码名 + 64 ledger 名全可分类 |
| `build/OptionExtractorTest` | 19 | P3 | 15.10 计数与稳定排序、PCM013 字段、skills 去重/points/triggers、signals、talents 归并、commanders、parseModifiers 归一、unknown 17、isModApplicable、**`skills[].traits` 数据源** |
| ~~`build/BuildEffectsTest`~~ | 14 | P3 | **2026-12-25 已删**（加成计算移出 shipdata） |
| `build/SkillGridTest` | 6 | P3 | 5 布局、6 舰种 4 行、15.2.0 抽查、minBuild 选择、跨舰种 tier 冲突、序列化形状 |
| `build/TechTreeTest` | 6 | P3 | 1246/66/14、Montana、多前任/缺失 next warning、cost、确定性、空 index |
| `api/ShipDataCompilerTest` | 10 | P4 | 真实 15.10 全量编译 E2E、契约、幂等/确定性、only、错误分类、崩溃恢复 |
| `compile/ContractCheckTest` | 6 | P4 | 契约自检：文本（原始 IDS key / 禁 @ 前缀）、view 格式、重复 row、NaN、新增 aircraft/specialAbilities 校验 |
| `derived/BearingTest` | 6 | P5 | by-bearing：360 舷角、tie 规则、假 SPI 注入、缺 facing → coverage null |
| `aircraft/AircraftDetailsTest` | 2 | P5 | 机组 / 空袭 / 深弹手算锚点（Bogue / Tianjin / Smaland） |
| `special/SpecialAbilitiesTest` | 3 | P5 | Combat Instructions（PVSD010）/ alternative fire（PJSD111）/ 无特殊能力 |
| `derived/P5DerivedGoldenTest` | 2 | P5 | **全量 1246 船对拍**：40650 行 derived + 1131 船 prioritySector == Rust golden |
| **合计** | **137** | | P0/P1 27 + P2 26 + P3 48 + P4/P5 35（surefire 137/0/0/0） |

**真实 15.10 测试锚点（节选）**

| 锚点 | 断言 |
|---|---|
| 全量解码 / 映射 | 24,496 实体；1,246 Ship；`warnings` 0；类型分布见 `GameParamsRealDataTest` |
| `PZSC719_Tianjin` | id 3540956368；tier 9 / special / Cruiser / Pan_Asia / paper；槽位 `[hull, engine, artillery, fireControl]`（无 torpedoes）；baseline `PZUH819_HULL_TIANJIN` / `PZUE819_ENG_TIANJIN` / `PZUA819_ART_TIANJIN` / `PZUS819_SUO_TIANJIN`；`health=50500`、`sigmaCount=2.05`、`maxDistCoef=1.0`、`costGold=18000` |
| `PASD013_Gearing_1945` | 3 座 × 2 管；2 具 × 5 管鱼雷；无副炮；主炮 H/V 散布 `98.400009` / `59.040005` m；HE/AP 齐射 10800 / 12600；DPM 216000 / 252000；σ 2.0；鱼雷管 10；主炮射程 11.12 km |
| `PASA002_Bogue_1942` | 只有 hull + engine 槽；engine 组件是 `EngineDefault`；A/B hull；`HP_AGS_1/2` 合成 1 个 mount（`127 mm`，2 mounts，1 barrel）；只有副炮散布 `258.000244` |
| `PJSB010_Nagato_1944` | A/B hull：`PJUH611_Nagato_1941` 49000 hp → `PJUH612_Nagato_1944` 65000 hp；rudderTime 19.8 → 17.88；两套 secondaries 都在 Components |
| `PASS210_Balao` | battery 240 / regen 1.2；periscopeSpeed 30.0；speed 26.01；buoyancySpeed 3.3；10 鱼雷管；2 种鱼雷 |
| `PGSC110_Hindenburg` | 12 管；HE/AP 齐射 30000 / 70800；DPM 183673.47 / 433469.375；σ 2.05；鱼雷管 16；105 mm 副炮散布 503.1005 |
| `PJSB018_Yamato_1944` | 副炮 label `155 mm` / `127 mm` / `127 mm (2)`；numMounts 2 / 6 / 6 |
| NC 散布锚点 | `DispersionCurve(2.0, 12.0, 1000.0, …)` 在 21.143 km → `271.43 m`；max range 处垂直 = 水平 × `radiusOnMax`(1.8) |
| `FormulaLedger` | 33 条 = `FormulaId.values().length`；无重复 id、无空 reference、无「待补」 |

- 其它锚点：`Gun.hasTraverse` 必须有合法 `horizSector` 二元组；`floodProb = (0.333 - floodNodes[0][0]) / 0.333`；`hasBigGun` 门槛 = 首炮 `barrelDiameter ≥ 0.149`（Gearing 127mm 不乘大炮隐蔽系数）；armor 无归类 → 6/6。详见 03、09 §4。
- 手造 modifier 覆盖（不是 P3 选项流水线）：`FactoriesTest` 用 `ModifierBundle.of/ofCoef` 测 `healthHullCoeff` / `healthPerLevel`、`uwCoeffMultiplier` / `uwCoeffBonus`、`speedCoef`、`burnChanceMultiplier` / `artilleryBurnChanceBonus`、`GMMaxDistAbsoluteCap`、`GMBigGunVisibilityCoeff`；`DerivedCoreTest.modifiersScaleSigmaAndDispersion` 测 `GMSigmaCount`、`GMIdealRadius`。
- **P3 实测锚点（15.10）**：`ModifierCatalog` 565 名；`OptionExtractor` 137 / 82 / 14 / 33 / 670，unknown 全量 17；`SkillGrid` 5 布局（15.10 → 15.2.0）；`TechTree` 1246 ships / 66 (nation,species) / 14 nation + 1 warning；（**已删 2026-12-25**）`BuildEffects`：PCM013 → Gearing reload 3.0→2.64 s、DPM_HE 216000→245454.545、rotSpeed 25→21.75；DefenseHp → Gearing health 19400→22900、Hindenburg 51900→56400；混合 build（PCM013+DefenseHp+GmReloadAaDamageConstant+PCEF005）→ reload 2.508 / health 22900 / speed 37.8；`GMMaxDistAbsoluteCap` 9000 → 射程 11.12→9.0 km；`lastChanceReloadCoefficient*` 已跳过；8 船 stock 恒等仍绿（09 §8.2）。

### 3.2 金样本（P2 ✅，8 船；与参考实现对拍）

**是什么**：一份 `wows-toolkit` 15.10 输出快照，用来发现「Java 算出来的数」与「客户端语义规定的数」是否一致。它是**回归快照**，不是规范。

- 位置：`wows-replay-wg-shipdata/src/test/resources/golden/*.json`
- 8 船：`PASD013_Gearing_1945`（DD）、`PZSC719_Tianjin`（金币/paper 巡洋）、`PASA002_Bogue_1942`（CV）、`PJSB010_Nagato_1944`（B_Hull 战列）、`PGSC110_Hindenburg`（重巡）、`PASS210_Balao`（潜艇）、`PASB210_Louisiana`（战列）、`PJSB018_Yamato_1944`（战列）。
- 每份：`{ "ship": "<name>", "stats": <wowsunpack ShipStats 全量，含 consumables>, "derived": [ {stat, qualifier, value, unit} … ] }`。`derived` 只含 CORE 9 类 stat，逐船按实际有值输出、副炮逐组展开 → Bogue 2 行、Balao 1 行、Gearing 9 行、Hindenburg 11 行、Nagato 12 行、Yamato 14 行。

`GoldenSamplesTest`（4 个 `@Test`）做什么：

| 用例 | 断言 |
|---|---|
| `goldenFilesCoverEightDistinctShips` | 8 份 golden 文件都在（`SHIPS` 名单） |
| `allEightSamplesMatchGoldenStatsFieldByField` | 8 船 `stats` 全字段：展平成 path→leaf 后**字段集合相等**、叶子相等；**跳过 `consumables` 子树**；数值 1e-4 相对；非数值精确 |
| `allEightSamplesMatchGoldenDerivedCore` | derived 按 `(stat, qualifier, unit)` 建 map，key 集合相等、无重复 key，数值 1e-4 |
| `structuralAnchors` | Gearing / Tianjin / Bogue / Nagato / Balao 的结构锚点 + `ShipStats.toBlueprint()` 同值 |

归一化（只在测试里，不进契约）：

- Java `Shell.ammo` ↔ golden `ammo_kind`（camelCase→snake_case 时映射）；`maxAmmo=-1` ↔ golden `"Infinite"`；golden `{ "Finite": n }` → `n`。
- 其余字段：Java record 字段 camelCase → snake_case 与 golden 对名（`camelToSnake`）；`golden` JSON 里 `fire_control` 也是 null。

**金样本怎么生成（历史快照，一次性）**

- 工具：`temp/golden-gen`（Rust，本地 scratch，不在模块里）。它调用 `wowsunpack::game_params::ttx::orchestration::ship_stats_stock`、`wows_ship_stats::derived::{Derivation, DerivedValue, StockRanges}`、`ModifierBundle`、`ShipUpgradeSelection::stock`；读 15.10 GameParams，`GameMetadataProvider::params_from_data` → `from_params_no_specs`；对每艘：
  `ship_stats_stock(param, &provider)` → `ShipUpgradeSelection::stock(param)` → `ModifierBundle::empty(species)` →
  `Derivation { ship, selection, stats, modifiers, merges_fire_zones: false, stock_ranges: StockRanges::from_stock_card(&stats), provider, coverage: None }`；
  从 `derivation.rows()` 只留 CORE 9 项，写 `{ship, stats, derived}`。
- 依赖：本机 cargo 离线缓存只有 `pickled 2.0.0-alpha9` → 用 `temp/wt-min`（wows-core / wowsunpack / wows-ship-stats 的最小 workspace 副本；`Cargo.toml` 的 pickled 改 alpha9）；**没改 wows-toolkit 本体**。
- 生成时机：P2 结束时一次性；结果进 `src/test/resources/golden/`（随测试走）。`GoldenSamplesTest` **不运行 Rust**，只读 JSON。
- 生成器与 wt-min 是本地 scratch；若被清理，按本节的配方重建。golden 对应 15.10.0.0.13533378 的 GameParams，不要当作「最新版」。
- 已补：consumables（8 船 + 全量 1246 船）、P5 全部 derived + prioritySector、全量 `ShipStats`、aircraft / specialAbilities 结构（**全 1246 船 golden**，§3.2.1–3.2.2）。带 modifier 的完整卡：8 个 build 场景全卡 golden（§3.2.3；Rust Build 无 signals/talents → 信号旗仍只用手算锚点）。

**3.2.1 P5 全量 golden（2026-12-23）**

- 文件：`src/test/resources/golden/p5-derived.json.gz`（≈160 KB gz / 2.23 MB JSON）：
  `{ "ships": { "<ship>": [[stat, qualifier, value, unit, consumable], …] }, "prioritySector": { "<ship>": [instantDamage, strength, duration, cooldown] } }`。
- 生成：`temp/wt-min/golden-gen`（wows-core / wowsunpack / wows-ship-stats 的最小 workspace 副本；`pickled` 用本机离线缓存的 alpha9；本机 rustc 1.94 → 把 workspace `rust-version` 从 1.100 降到 1.94）。
  `GameMetadataProvider::params_from_data` → `from_params_no_specs`；每船 `ship_stats_stock` + `ShipUpgradeSelection::stock` +
  `ModifierBundle::empty(species)` + `Derivation { …, merges_fire_zones: false, coverage: None }` → `rows()`；
  另 `anti_air(ship, selection, modifiers, None).priority_sector`。
- 范围：**1246 船 / 40650 行 derived**（coverage=None → 41 项有值，by-bearing 10 项不出）+ **1131 船 prioritySector**。
- 对拍：`derived/P5DerivedGoldenTest` 用 `ShipDataCompiler.compile` 真产物（`stats.stock.derived` / `ShipVo.prioritySector`）逐行比：
  key 集合相等、值相对容差 1e-4。**当前 40650/40650、1131/1131 全等**。
- 首跑抓出 3 个真 bug 并已修（09 §10.12）：① derived 侧选组件要 `component_on_hull`（不是升级列表第一个）；
  ② 机队 `moduleUpgrade` 标记没传（升级机队被算进 TotalAllMounts）；③ 多 `prev==''` 候选时 stock 要按 key 字典序（Rust BTreeMap 序）。

**3.2.2 全量 ShipStats / consumables / aircraft / specialAbilities golden（2026-12-23）**

- `p5-stats.json.gz`（≈244 KB gz / 4.34 MB）：`{ "stats": { "<ship>": <Rust ShipStats serde 全量> } }`，1246 船。
  `ttx/P5FullStatsGoldenTest`：逐字段 flatten 比（排除 consumables 子树；键集合相等 + 1e-4）；另遍历 1246 船的**全部 consumable 卡**（label / 14 个数值字段 / charges），复用 8 船 golden 的断言。
- `p5-details.json.gz`（≈50 KB gz / 569 KB）：
  - `aircraft`：`{ "<ship>": { "squadrons": [[slot, upgrade, stock, [plane…]], …], "airStrike": {planes, charges, reloadTime, maxDist} | null, "depthCharges": {maxPacks, reloadTime, numShots, launchers:[{bombs, ammo}]} | null } }`（来自 `ShipTtxComponents.squadrons / air_supports / depth_charges`）。
  - `planes`：399 架飞机的 `Aircraft` typed getter + `Projectile` accessor 明细（ordnance / hangar / cooldown / payloadPerPlane = attackCount × projectilesPerAttack）。
  - `specialAbilities`：`{ "combatInstructions": {name, hull, automatic, duration, preparation, decay, modifiers, triggers[…]}, "alternativeFireMode": {component, shotsCount, burstReloadTime, fullReloadTime, modifiers, secondaryAmmo[…]} }`。
  - `aircraft/P5DetailsGoldenTest`：1246 船结构 + 399 架飞机明细 + CI 48 船 / alt 36 船逐项比；`modifiers` 的 per-species 子表按舰种取值后比。
- 这轮抓到的 2 处偏差（已修，09 §10.13）：CI 的「扫所有组件」fallback（3 艘多 stock 候选船多出 CI）→ 去掉，只认 stock hull 的 specials[0]；armor 的 artillery mount armor 改用 hull 级 mount 表（hull option `components.artillery[0]` 里带 `model` 的 HP_* 的 armor）→ PXSB015 的 min 50 → 25。
- **已知偏差（3 艘测试船，测试里排除 armor 子树）**：PXSA001 / PXSA002 / PXSX033_Dyck 的 hull detection=0 且无 mounts → Rust `hull_upgrades` 为空 → `vehicle.armor()` 回退不存在的 "A_Hull" → armor=null；Java 用选中 hull 的 armor 表（全 0）→ 默认 6/6。保留 Java 值。

**3.2.3 build golden —— 带 modifier 的完整卡（2026-12-23；2026-12-25 已删）**

> ⚠ 2026-12-25：build 计算层移出 shipdata，`golden/p5-builds.json.gz` 与 `ttx/P5BuildGoldenTest` 已删除。以下仅作历史记录。

- `p5-builds.json.gz`（≈5 KB gz / 47 KB）：8 个真实 build 场景（golden 里带 `ship / modernizations / skills`）：
  - `gearing-pcm013`（PCM013_MainGun_Mod_III）、`gearing-defensehp`、`hindenburg-defensehp`（species 差）、`gearing-mixed`（PCM013 + DefenseHp + GmReloadAaDamageConstant）
  - `gearing-dd-build`（3 件现代化 + 10 个 DD 技能）、`midway-cv-build`（CV/飞机）、`yamato-bb-build`（BB）、`balao-sub-build`（潜艇电池/消耗品）
  - 每场景：`stats`（Rust `Build::effects()` → `EffectiveModifiers` → `stats()` 的完整 ShipStats serde）+ `derived`（同一 bundle 下的 `Derivation::rows()`）+ `mergesFireZones`。
- `ttx/P5BuildGoldenTest`：`BuildEffects.resolve` → `Orchestrator.shipStats(…, fx.bundle(), tier, index)` → `Derived.core(…, fx.bundle(), ranges, index, fx.mergesFireZones(), null)`；
  整张 ShipStats 逐字段（除 consumables 子树）+ **consumable 卡**（modifier 折叠后）+ derived 全行 == Rust golden；`unknownModifiers` / `activeConditions` 需空。
- **覆盖**：modernization / skill 的 mul/add/cap 折叠（含 per-species、多来源同名 mul）、modifier 作用到卡面（reload、health、speed、AA、visibility、aircraft、derived 等）与 consumables 折叠。
- **仍只用手算锚点的**：信号旗（Rust `Build` 没有 signals 模型）、talents、条件触发 / 血量插值（`allTriggersMet` / `healthPercent`，P3 占位）。
- 记：build golden 与其余 golden 一样只绑定 15.10 快照（05 §9：只向前兼容、不向后兼容）。

### 3.3 数值与容差

- 参考实现 f32、Java double → 对拍用**相对容差**：`abs(a-b) <= 1e-4 * max(1, |a|, |b|)`（`GoldenSamplesTest.REL = 1e-4`）。
- 只比模型数值，**不比显示格式**：`format` 舍入属 P4 的 `view` 层，不在 `ShipStats` 里，所以不会出现 12.4999 vs 12.5 的误报。
- 字段集合必须完全一致（不是「有值就比」）：多/少字段都失败（只排除 consumables 子树）。
- 数字统一用 double 比（整数也 `asDouble`）；字符串 / 布尔精确。
- derived 的 key = `stat|qualifier|unit`（qualifier null → 空串）；出现重复 key 直接失败。
- 不为了让 golden 过而放宽容差：对不上先按附录的流程查语义。当前 8/8 通过，容差未放宽过。
- f32 与 double 在末位可能不同；1e-4 是为「语义一致」设的门槛，不是 f32 仿真。

### 3.4 库 API / 输出层 E2E（P4 ✅）

实现后（06）的验收与测试：

- **成功路径**：`api.ShipDataCompiler.compile(new CompileOptions(file, out, ...))` 一次调用写出 `out/`（`manifest.json` + `ships/*.json` + `meta/*.json`），返回 `CompileReport`（version / counts / warnings / unknownModifiers / timings / outputBytes）。断言真实 15.10：`counts.ships == 1246`、`shipFiles == 1246`，抽样 `ships/3540956368.json` 结构完整。
- **失败路径**：坏输入 / 自检失败 / 写失败 → 抛 `ShipDataException`（`Kind.INPUT` / `COMPILE` / `OUTPUT`）；旧 `out/` 的 manifest 与 ships 原样可用，无残留 staging。错误用 `ShipDataException.Kind` 区分。
- **幂等 / 确定性**：同输入同代码重跑 → 除 `manifest.compiledAt` 外产物字节级一致（或哈希一致）；顺序固定。
- **参数**：`only`（局部产物，不覆盖完整 out）、`pretty` 等按 06。
- 状态：**P4 ✅ 已实现** —— 见 §3.1 `ShipDataCompilerTest` / `ContractCheckTest`（收尾后与 P5 新字段一起校验）。

### 3.5 契约自检（P4 ✅）

编译结束执行（05 §7；失败 → 不写 manifest，抛 `ShipDataException(Kind.COMPILE)`）：

1. 每个文本字段满足 `@` 规则（遍历已知文本字段路径：`name` / `description` / `title` / `label*` 等）。
2. `view.rows[]` 只含展示字段（`key/labelKey/labelArgs/value/format/unit/positive`），无公式/路径调试字段；`value` 与 `format` 合法；出现过的 modifier 名都在 `modifier-meta` 内。
3. `stats.stock.rows[].stat` / `stats.stock.derived[].stat` 都在枚举内。
4. 无 `NaN` / `Infinity`；无 `null` 值（缺失字段省略）。
5. `meta` 中引用的 key 都能在对应表里找到（如 `ships-index` 的 id 都有 `ships/<id>.json`）。

**目前未实现**：`view` 与 `stats.stock` 还没有生产者。05 §7 的自检代码要等 P4。

### 3.6 calc 接口集成（P6 ⬜）

- **环境**：`WowsToolsModule` 的 `web-api` + 同一次编译的 `out/` + 同一份 `GameParams.data` 建的 `GameParamsIndex`（见 07 §5.4）；真实 15.10 数据。
- **空 selection == stock `view`**：`selection` 省略（以及 5 槽 = baseline 两种写法）返回的 `view` 与 `ships/<id>.json` 的 `view` **逐行相等**（key / labelKey / value / format / unit / positive，顺序也一致）。
- **模块切换**：`PJSB010_Nagato_1944` 的 `hull` 从 A_Hull 切到 B_Hull（`PJUH612_Nagato_1944`）→ 受影响行变化（health 65000 等），未受影响的行不变。
- **错误**：`shipId` 缺失/非法 → 400 业务码；未知 ship → 404；`selection` 的 key 不属于该船选项 → 400；升级品/技能/信号旗/天赋的未知 key → 200 + `ignored[]`；`selection` 槽位之外的多余字段 → 400（未知 top-level 字段忽略）。
- **版本**：响应 `version == manifest.version`；不一致时前端刷新 manifest 重取（07 §5.3）。
- **稳定性**：同一请求两次结果一致；并发若干请求无串值（引擎无共享可变状态）。
- 状态：P6 还没开始，没有 `ShipCalcService` 或 controller 代码。

### 3.7 前端（P6 ⬜）

- **单测**（若仍不引入 vitest，则用现有工具 / 手测脚本）：`ship-calc-api` 的请求体组装 / 防抖 / 取消 / 结果缓存 / seq 只采纳最后响应；`resolveText` 命中 / 缺失 / 非 `@`；`ship-row-format` 17 种 `format` 输出。
- **calc 接口集成**（本地起服务 + 真/假产物）：见 §3.6。
- **E2E**（本地 dev + CDP，同既有 `.probe/probe_*.py` 风格；假数据优先，不打真实外网）：
  1. 页面网络请求：无 `/static/wows-info`、无旧 `public/config` 请求（外部 `armor-summary` 视 D10 保留）；
  2. 5 艘代表船（DD/CA/BB/CV/SS）渲染：`view` 行全出、格式正确；
  3. 切换模块 / 升级品 / 技能 → 发出 `POST …/ship/calc`，指定行变化、无关行不变；连点只采纳最后响应；失败保留旧值可重试；
  4. `@` 文本：切 5 语言断言关键文案（船名、消耗品名、技能名）；
  5. 深色模式 + 390px 手机宽度：无溢出 / 截断；
  6. 科技树悬浮、技能网格、弹道面板冒烟。
- **生产构建**：`npm run typecheck` + `npx vite build` 通过；构建体积对比（去掉 123MB+ 静态后应显著下降）。

---

## 4. 性能实测与预算

**实测（15.10，本机 Java 25，全量 1,246 船；临时全量 harness，不是单测）**

| 阶段 | 实测 | 备注 |
|---|---:|---|
| decode + index（24,496 实体 → `GameParamsIndex`） | 1.75s | 读文件 + 反转 + inflate + pickle + 映射 / 索引 |
| shipMap（1,246 船 `ShipMapper.toShip`） | 0.12s | 0.1ms/船量级 |
| `ComponentsFactory.build` | 0.16s | 全量 |
| `Orchestrator.shipStats` | 0.24s | 全量 |
| stats + derived | 0.19s | 全量；11,008 条 derived 行 |
| **合计** | **≈2.3s** | 远低于 30s 目标（余量约 13×） |
| （P3 另计）`OptionExtractor.extract` 全量 | ≈1.3s | 15.10：137 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders + unknown 17 |

- 这些数字是「decode → index → 建模 → Components → ShipStats → Derived」的合计；**不含** P4 的 JSON 写出 / `ViewBuilder` / meta 表，不含 P3 `OptionExtractor.extract`（≈1.3s）与 P5 扩展。
- 测量口径：一次全量运行（记录在 10 §5 / 03 §9）；`CompileReport.timings`（P4）实现后由库 API 报阶段耗时。
- 全量 145 个单测约 15s（surefire 各类耗时合计，含各类 `@BeforeAll` 解码真实样本；2026-12-25 起无 BuildEffectsTest）。
- 缓存：**没加**。`Orchestrator.shipStats` 与 `Derived.core` 各自 `ComponentsFactory.build` 一次（全量 0.16s），成本可接受 → 不加全局缓存、保持无状态；P4 真 batch 时再评估。
- `calc`：每次整卡重算（不做分区增量）。按全量均值单船 <1ms 估，加 JSON 往返应远低于 50ms；P6 实测。
- 内存峰值：**未测**（P4 用 `-Xmx2g` 跑全量确认）。单船算力不是瓶颈。

**预算（README 验收总览 / 06）**

| 项 | 目标 | 现状 |
|---|---|---|
| 解码（inflate + pickle + index） | ≤ 10s | 1.75s ✅ |
| 全量 1,246 船（P2 核心卡面 + 核心派生） | ≤ 60s（目标 30s） | ≈2.3s ✅（不含写出；P3 选项提取另 ≈1.3s） |
| 峰值堆 | ≤ 2GB | ⬜ 未测 |
| 产物体积 | ≤ 100MB | ⬜ P4 未产出 |
| 写出耗时 | ≤ 5s | ⬜ P4 |
| 前端首次加载 | 1–2MB、本地 300ms 内 | ⬜ P6 |
| calc 单次 | 用户可感知（目标 <50ms） | ⬜ P6 测 |

---

## 5. 阶段执行清单（可勾选）

### P0 契约与骨架 ✅
- [x] 评审并冻结本目录文档（D1/D9/D10/D11 已定）
- [x] `wows-replay-wg-shipdata` 模块骨架 + 包结构
- [x] `emit` 契约 record / `emit.View` / 枚举清单（`TtxStat` 81、`DerivedStat` 51、`DerivedUnit` 11、`ViewFormat` 17）
- [x] 内部公式台账（`FormulaLedger`，最终 33 条）+ TS 契约草案（`shipdata-contract.d.ts`）
- [x] `api/` 库入口骨架：`CompileOptions` / `CompileReport` / `ShipDataException`(Kind) / `ShipDataCompiler`（被其它项目依赖引入；`compile` 仍 stub）

### P1 解码与实体 ✅
- [x] `GameParamsPickleReader`（opcode 集合 + 类桩 + memo + 异常）
- [x] `GameParamsFile` / `GameParamsRoot` / `GameParamsIndex`
- [x] `Param` 外壳 + `Ship` / `ShipUpgradeInfo` / 组件解析（stock 选择）+ `ShipMapper` / `IdsKeys`
- [x] 单测：真实文件 24,496 实体 / 1,246 Ship；`PZSC719_Tianjin` 字段；异常路径；全量映射 0 warnings
- [x] 解码耗时已实测（decode+index 1.75s，见 §4；内存峰值待 P4）

### P2 卡面引擎（核心）✅
- [x] `Constants` + 公式出处注释（`FormulaLedger` 33 条）、`ArmorMaterials`、`Projectile`、`ModifierBundle`、`Components` 结构
- [x] `ComponentsFactory.build(Ship)`：按需组件快照（硬点排序、floodProb / hasTraverse / armor / depth 系数推导）
- [x] 卡面 9 分区 factories：durability、mobility、underwaterMobility、battery、armor、artillery（含 `ShellStatsFactory` / `WeaponTables`）、secondaries、torpedoes、visibility
- [x] `ttx.Selection` + `Orchestrator.shipStats(...)`（stock 与任意 Selection / ModifierBundle）+ `artilleryDispersion` / `artillerySigma`
- [x] `derived` 核心 9 项 + `DerivedRow.toShipVo()`
- [x] 26 个 P2 新单测 + 8 船 golden 全字段（除 consumables）1e-4 对拍
- [x] fireControl 不单独成段（系数折进主炮射程 / σ；`ShipStats.fireControl` 恒 null）
- [ ] consumables（→ P5）
- [ ] anti-air / 特殊能力 / 其余 42 derived（→ P5）

### P3 修正规则与全局表 ✅
- [x] `ModifierCatalog` / `ModifierMetaTable`（MODIFIER_SETTINGS 精简表，**565 名**）+ `toTable`（`modifier-meta.json` 写出属 P4）
- [x] `OptionExtractor`：Modernization / Crew skills / Exterior signals / talents / commanders
- ~~`Build` + `BuildEffects` + `EffectiveModifiers` 折叠（stock 恒等；PCM013 / DefenseHp / 混合 build 锚点）~~ → **2026-12-25 已删**：计算交外部实现（09 §10.19）
- [x] `equipment` / `signals` / `talents` 内存表；`commanders.json` 精简版（`skillInstances` / `icon` null）
- [x] `SkillGrid`：资源 `skill-grids.json` 的 5 个布局（支持 minBuild）+ `table()` / `layoutFor(build)` / `skillTierBySpecies(...)` + 与技能实体对齐
- [x] `TechTree.build(index[, warnings])`：从 Ship 的 `nextShips` / `level` / `nation` / `species` / `group` / 造价生成（1246 ships / 66 组 / 14 nation；1 warning）
- [x] 未知 modifier 审计（全量 17）与 warnings / `unknownModifiers`
- [x] **P3 实际验收（2026-12-21）**：101 tests / 0 failures / 0 errors / 0 skipped（15 类；P3 新增 48 / 5 类）；`ModifierCatalog` 565 名（63 代码名 + 64 ledger 名全可分类）；`OptionExtractor` 137 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders + unknown 17；`BuildEffects` 手算锚点（reload 3.0→2.64、DPM_HE 216000→245454.545、health 19400→22900、混合 build reload 2.508 / health 22900 / speed 37.8、cap 11.12→9.0 km）+ stock 8 船恒等；`SkillGrid` 5 布局；`TechTree` 1246 / 66 / 14 + 1 warning。`meta/*.json` 写出仍属 P4。

### P4 产物与库入口 ⬜
- [ ] `ShipVo` 写出（blueprint / modules / stats / view / extras）
- [ ] `ViewBuilder`：`view.sections → blocks → rows`（P5 分区不输出假数据）
- [ ] `manifest.json`、`ships-index.json`、`tech-tree.json` 等 meta 表
- [ ] 原子写（staging + swap + manifest 最后写）+ 失败回滚（见 06）
- [ ] 契约自检（05 §7）
- [ ] `api.ShipDataCompiler.compile(CompileOptions)` 实现（库入口）+ 库 API E2E 测试（06）
- [ ] 确定性 / 幂等（除 `compiledAt`）；`ShipDataException.Kind` 错误分类

### P5 扩展卡面 ✅（2026-12-23，部分按设计延后，见 09 §10.6）
- [x] anti-air（aura 段、flak）+ `Aa*` 12 项 + `ShipVo.prioritySector`（1131 船；与 Rust 全量对拍）
- [x] fires / resistance / flood 派生（41/51）；10 个 by-bearing 已实现，靠 `spi.HullHardpointFacings` 注入 facings（缺省 = coverage None，不出）
- [x] 机组 / 空袭 起火（AircraftFires → FiresPerMinuteAircraft / AircraftFireChance）+ P5 收尾 `ShipVo.aircraft` 明细（squadrons / airStrikes / depthCharges；05 §3.7）
- [x] 消耗品对卡面的影响（effective_consumable modifier 折叠）+ mergesFireZones + P5 收尾 `ShipVo.specialAbilities`（Combat Instructions / alternative fire mode；05 §3.7）
- [x] `ShipStats.consumables` 填充（19 字段）
- [x] 特殊船样本全绿（PASA002 等 8 船 golden 含 paper）
- [x] 137 tests 全绿 / 全量 compile 36.9 MB（P5 最终：by-bearing 靠 SPI；view spec 51/51；aircraft + special abilities 已出数据；全量 derived golden 40650 行 + prioritySector 1131 船 == Rust）

### P6 计算接口、前端切换与清理 ⬜
- [ ] `WowsToolsModule` 依赖 `wows-replay-wg-shipdata`；同一份 `out/` + 同一份 `GameParamsIndex`；暴露 `POST /public/wows/ship/calc`
- [ ] calc 集成测试：空 selection == stock `view`；选择变化正确；错误码 / 未知 key 行为（§3.6）
- [ ] `shipdata/` 服务层（types / ship-data-api / ship-calc-api / resolveText）
- [ ] `ShipDataPanel` + `ShipModifierPanel` + 格式器
- [ ] `ShipDetailPage` / `ShipSpecSheet` / `TechTreePanel` / `CaptainSkillGrid` 切换
- [ ] `ballistics.ts` 输入改 `blueprint` 弹种
- [ ] 删除清单执行（`ship-data.ts`、`/static/wows-info`、旧 config 表、生成脚本；语言包文件先迁出）
- [ ] 基线 diff 审阅 + 差异登记；E2E（网络 / 渲染 / 交互 / 5 语言 / 深色 / 窄屏）
- [ ] typecheck + 生产构建通过

---

## 6. 迁移步骤

**已完成（截至 2026-12-21）**

1. 文档从 `wows-replays-web/doc/` 迁入 `wows-replay-wg/docs/ship-data-pipeline/`；旧单文件方案废弃。`docs/` 在 `.gitignore` 内 → 文档不进 git，交接时单独传。
2. 根 `pom.xml` 的 `<modules>` 已含 `wows-replay-wg-shipdata`；旧 `wows-replay-wg-ship` 模块已删除；`wows-replay-wg-main` 不再依赖 shipdata（原 main 入口类已删除）。本模块是**被其它项目作为 Maven 依赖引入的库**（06 / 10）。
3. `wows-replay-wg-shipdata` 的 P0/P1/P2/P3 已落地、101 测全绿（`build/` 9 类 + 3 资源；P3 48 个新测试，09 §8）；`wows-replay-wg-core` 的 `PickleReader` 未动（回放链路不受影响）。

**待做（按依赖顺序；P3 ✅ 已完成，2026-12-21）**

1. **P4**：`ViewBuilder`、`ShipVo` 写出、`manifest`、原子写、契约自检；把 `api.ShipDataCompiler.compile(...)` 从 stub 实现为真正的库入口（05 / 06）；把 P3 已产出的 `equipment` / `signals` / `talents` / `commanders` / `skill-grid` / `tech-tree` / `modifier-meta` 内存表写成 `meta/*.json`（09 §8.4）。
2. **P5**：anti-air、fires / resistance / flood 等其余 42 项 derived、机组 / 空袭 / 深弹、消耗品 + 特殊能力。
3. **P6 前置**：在改前端之前导出旧前端基线（§2）；确认 `out/` 能产出且 `view` 稳定。
4. **P6**：`WowsToolsModule` 加 shipdata Maven 依赖 → 加载同一份 `out/` + 同一份 `GameParams.data`（建 `GameParamsIndex`，校验 sha256）→ `POST /public/wows/ship/calc`；前端按 07 的 `shipdata/` 服务层 + 两个面板切换。
5. **P6 切换顺序（建议）**：① 部署 `out/` 到 `/shipdata/`、服务端加载同源数据并自测 calc；② 前端先用 `ShipVo.view` 替换渲染（不接交互）；③ 再开 `ShipModifierPanel` + calc（P3 ✅ 已完成）；④ E2E + 基线 diff 通过；⑤ 执行 07 §1 删除清单（`ship-data.ts`、`/static/wows-info`、旧 config、生成脚本）；⑥ 全仓 grep 确认无残留引用，`npm run typecheck` + 生产构建。
6. 每次阶段完成后更新 09 的进度与「已实现文件」表；文档三处同步（05 契约 / Java record / TS type）。
7. 默认不 commit（用户约定）；工作区改动最后统一审阅。

---

## 7. 风险登记

| 风险 | 触发信号 | 应对 |
|---|---|---|
| 公式 / 常量偏差 | golden 对不上、同一数值多处不一致 | 先查客户端出处与 `FormulaLedger`；确认我们错 → 改 Java + 重生成 golden；确认参考怪癖 / 有意差异 → §8 登记；不放宽容差凑过 |
| calc 与 stock view 不一致 | 详情页 stock 与 calc 空 selection 结果不同 | P6 单测硬断言逐行相等；同一 `ViewBuilder`、同一 `out/`、同一 `GameParamsIndex` |
| calc 只读 out/ 算不了（旧稿与代码不符） | 服务端拿不到 `Ship` / `Components` / `GameParamsIndex` | 启动时加载同一份 `GameParams.data` 建 index 并校验 `manifest.source.sha256`；或日后补引擎快照（07 §5.4） |
| out 与 index 版本错位 | 静态 view 与 calc 值 / 行不同、version 不一致 | sha256 校验；同一次编译产物；失败拒绝加载；重载时整体换 index + out |
| 真实样本缺失导致测不到 | 101「绿」但 Skipped > 0 | CI / 本地断言 `Skipped: 0`；样本路径固定，缺样本先恢复数据 |
| 金样本过期 / 生成器丢失 | 公式改动后 golden 不代表新版本；temp 被清理 | golden 在 `src/test/resources` 随模块走；生成配方记在 §3.2；改公式必须重生成并审阅 diff |
| `ttx` 不覆盖载机 / 空袭 / 深弹 | 旧页面这些分区无数据 | P5 单独立 `aircraft/`；P4–P5 前页面不渲染这些分区（**不能**回退旧 wows-info 兜底） |
| 版本字段漂移 | warnings 激增 | `CompileReport.warnings` 阈值提示（P4）；关键缺字段 → 分区 null 不崩；未知类型有审计计数 |
| 产物体积超标 | 实测 > 100MB | 裁剪 extras、去重 `stats.stock` / `view`；P4 实测（当前未产出） |
| calc 不可用 / 超时 | 交互无响应 | 前端保留旧值 + 可重试提示；服务端检查数据目录与版本；P6 压测 |
| 旧静态资源残留引用 | 404 / 控制台报错 / 探针发现 | P6 全仓 grep + E2E 网络断言；语言包文件先迁出 `wows-info` |
| 语言包缺 key | 页面出现 `IDS_...` | `resolveText` 回退不崩；上线前统计 `@` 集合对语言包覆盖率（只报不阻塞） |
| 离线 Maven 依赖 | 新依赖解析失败 | 不新增第三方依赖（pickle 自研、Jackson 3、slf4j）；shipdata jar + core 需一并部署 |
| P3 已实现但 P4 的 meta / view 未就绪就开 calc 交互 | 技能 / 升级品无效或报错 | P6 分两步：先 selection-only（identity）；meta 写出后接外部折叠（`BuildEffects` 已删）再开选项，未支持项不展示 |
| 内存 / 性能未测 | P4 加入写出后超时 | P4 实测（`CompileReport.timings`、`-Xmx2g`）；需要时再引缓存 / 并行（当前 2.3s 余量大） |
| P5 范围蔓延（42 derived / AA / 机组） | P4 被拖住 | 按阶段推进；P2–P4 主链不依赖 P5；P5 单列里程碑 |

---

## 8. 差异登记表

> 登记对象：a）golden 对不上，且确认「参考实现怪癖 / 我们有意设计」的；b）P6 旧前端基线 diff 的「有意修正」。
> 规则：先查客户端出处 → 确认后再登记；**不能**用来掩盖待查 bug；审阅后生效。

**已登记（golden 8/8 通过；没有未决数值差异）**

| 编号 | 主题 | 参考 / 旧口径 | Java 采用 | 依据 | 状态 |
|---|---|---|---|---|---|
| D-01 | 浮点精度 | f32 | double；对拍容差 1e-4 相对 | 10 §2；8/8 golden | 已确认 |
| D-02 | 弹药字段 / 备弹形态 | `ammo_kind` + `AmmoCount::{Finite,Infinite}` | `Shell.ammo`；`maxAmmo=-1` 无限 | 05 契约；golden 归一化后比对 | 已确认 |
| D-03 | 主炮齐射求和顺序 | `aiming_mounts` 按 hardpoint 排序 | 按 `Components.Gun` 数组顺序（已按 key 字典序构建）；纯加法 | 结果等价，仅浮点末位；8/8 golden | 已确认 |
| D-04 | 组件快照 / provenance | parse-time 全量 model + Recorder | 按需 `ComponentsFactory` 快照，无 provenance | 10 §2 设计差异，无 golden 影响 | 已确认 |
| D-05 | 主炮 / 鱼雷组件 | 卡面取升级列表第一个 | 取选中船体挂的那个（`componentOnHull`） | 游戏数据里船体自己列出所挂组件；stock 受影响的只有 Phoenix（鱼雷 66 秒 6 管 → 44 秒 4 管）；全量 golden 按规则排除（`UpstreamFirstComponent`） | 已确认 |

**旧前端基线 diff（P6 待填）**：每条一行 `编号 | 旧值 | 新值 | 船样本 | 原因（旧 bug / 口径修正 / 单位不同 / 缺数据） | 审阅 | 状态`；对应 §2 的导出物。

---

## 附录：参考实现对照（非规范）

> `wows-toolkit`（Rust）只是**参考实现**，不是规范，也不是构建 / 测试依赖：模块 pom 不依赖它，测试也不跑 cargo。
> 它帮我们找客户端语义与出处、生成对拍金样本；**设计 / API / 结构由 Java 侧自己定**（10 §2）。

### 参考了什么

| 用途 | 参考物 | 用在哪 |
|---|---|---|
| 客户端公式语义 + 出处 | wowsunpack `ttx/{constants,factories,orchestration,provider,components}` 的注释（指向客户端反编译脚本行号） | `ttx/Constants`、`ttx/factories/*`、`FormulaLedger`（33 条） |
| 卡面字段集合 / 单位 | wowsunpack `ttx/model.rs` | `ttx/ShipStats` 的字段（命名 / 单位以 05 契约为准） |
| 9 项核心派生的语义与行序 | wows-ship-stats `derived.rs` | `derived/Derived`、`DerivedRow` |
| 金样本 | 15.10 的 `ship_stats_stock` + `Derivation` 输出（经 `temp/golden-gen`） | `src/test/resources/golden/*.json`（§3.2） |
| 已用于 P3 / 后续 P5 | `scripts/skill_grids.json`（P3 技能布局 → 资源 `skill-grids.json`）、`wows-query` aircraft / armament / special_abilities（P5） | P3 ✅ / P5 |

### 有意不采用的参考结构

newtype 单位包装、`Option` 类型树、`Recorder` / provenance、`MountPoint` 全量图、`EffectCoeff` / `ReloadCoeffs`、51 项 derived 全量、`ModifiersApply` 的 species 折叠（P3 已按 04 自行设计实现）。详见 10 §2。

### 对拍时确认过的参考细节（实为客户端语义）

- 散布换算 **×30**（`BW_TO_METERS`），不是 15。
- HP_* 硬点按 key 字典序（否则副炮分组 / label 错：Bogue `HP_AGS_1` 先于 `2`、Yamato `155 mm` 在前）。
- `MainBatteryBarrels` 的 `Option<u32>::sum` 语义：任一 `numBarrels == null` → 整行不产出（不是跳过）。
- `floodProb` 不是原始字段：`(0.333 - floodNodes[0][0]) / 0.333`。
- `Gun.hasTraverse` = 有合法 `horizSector` 二元组；`hasBigGun` 门槛 = 首炮 `barrelDiameter ≥ 0.149` m。
- `MainBatterySigma` = `sigmaCount × fc.sigmaCountCoef × GMSigmaCount`；无火控 → 系数 1.0。

### 对不上时怎么办（顺序固定）

1. **先查客户端出处**（`FormulaLedger.reference` 里的反编译脚本 / 行号）与公式语义；
2. 确认是参考实现怪癖 / 我们有意设计差异 → 写入 §8 差异登记（附依据），**不盲目对齐**；
3. 确认是我们错 → 改 Java（+ 补单测）→ 重生成 golden → 重跑 101 测；
4. 不确定就标「待核」并留 issue；不猜、不放宽容差。

Rust 源文件行号会随上游漂移；以 `FormulaLedger.reference` 的客户端脚本出处为准。金样本只是 15.10 的快照——换版本要重生成，不是「永远正确」的规范。

