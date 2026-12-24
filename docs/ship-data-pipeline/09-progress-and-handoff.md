# 09 · 实施进度与交接（P0~P3 已完成）

> 更新：2026-12-25 · 模块：`wows-replay-wg-shipdata` · 接手上一位的人/AI 先读本文件再看 01~10。
> **收尾状态以 §11 为准**（145 单测 / 24 类 / 全量 golden），之后的修正见 §10.18（2026-12-24）、§10.19（2026-12-25，删计算层 → **145 用例 / 24 类**）；§1–§10 是按阶段的历史记录，里面「未做 / 101 测」等字样是当时时点。
> 状态：**P0 ✅ P1 ✅ P2 ✅ P3 ✅ P4 ✅ P5 ✅（145 单测全绿 / 24 个测试类 / 8 船 golden + 1246 船全量 golden；P5 = 消耗品 / AA / 51 derived（by-bearing 10 项走 SPI，留 TODO）/ view 51 项 / 特殊能力 / 机组明细 / priority sector / modifier 折叠 / mergesFireZones）** · P6 未开始。
> P2 仅剩「消耗品 / 防空 / 特殊能力」等扩展卡面（原计划 P2 末或 P5），不挡 P5 主链。
>
> **版本政策（2026-12-23）：只向前兼容，不考虑向后兼容（05 §9）—— 不为旧 out / 旧字段 / 旧 schema 留兼容分支。**
>
> **参考实现定位（重要）**：`wows-toolkit`（Rust）只是**参考实现**，不是规范，也**不要求 1:1 复刻**；Java 侧是按 `wows-replay-wg` 的需要重新设计的（详见 README「参考实现定位」与 03 文档）；Java 侧的实际设计、逐项差异与优化候选见 [10-our-design.md](./10-our-design.md)。P2 的 golden 对拍是回归手段，不改变这一原则。

---

## 0. 进度总览

| 阶段 | 状态 | 产物 |
|---|---|---|
| P0 契约与骨架 | ✅ | `wows-replay-wg-shipdata` 模块 + 契约 record/枚举/公式台账 + `api/` 库入口空壳 + TS 契约草案 |
| P1 解码与实体 | ✅ | pickle 解码器 + 文件/根/索引 + `Param`/`Ship`/`ShipUpgradeInfo`/组件解析 + `IdsKeys`；真实 15.10 文件跑通 |
| P2 卡面引擎（核心） | ✅ | `ComponentsFactory` + `ShipStats` + `factories/*` + `Orchestrator` + `derived` 核心 + 26 个 P2 新单测（8 船金样本对拍）|
| P3 修正规则与全局表 | ✅ | `build/`：ModifierCatalog + OptionExtractor + Build/BuildEffects + SkillGrid + TechTree（+48 新单测，总 101 全绿）|
| P4 产物与库入口 | ✅ | `compile` 写出 out/（manifest + 1246 ship 文件 + 8 meta）；ViewBuilder / rows() / 契约自检 / staging 原子写 |
| P5 扩展卡面 | ✅ | 消耗品 / AA + prioritySector / 51 derived（by-bearing 10 项走 SPI，TODO）/ view 51 项 / 特殊能力 / 机组·空袭·深弹 / 全量 golden 对拍（40650 derived 行、1246 船 ShipStats、aircraft/CI/alt、8 build）|
| P6 calc 接口与前端切换 | ⬜ | — |

---

## 1. 环境与命令（本机）

| 项 | 值 |
|---|---|
| JDK 25 | `C:\Users\uuz\.jdks\openjdk-25.0.2` |
| Maven Wrapper（离线） | `~/.m2/wrapper/dists/apache-maven-3.9.9/977a63e90f436cd6ade95b4c0e10c20c/bin/mvn` |
| 真实样本（15.10） | `temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data`（缺失时真实数据测试自动 skip） |
| PT 样本 | `D:/mod_ships/_cache/World_of_Warships_PT/GameParams.data` |
| 参考实现（Rust，**仅参考，不要求 1:1 复刻**） | `C:/Users/uuz/Documents/GitHub/wows-toolkit`（`crates/wowsunpack/.../ttx`、`crates/wows-ship-stats`、`scripts/skill_grids.json`；cargo 1.94 可用） |

```bash
export JAVA_HOME="C:/Users/uuz/.jdks/openjdk-25.0.2"
export PATH="$JAVA_HOME/bin:$PATH"
MVN="$HOME/.m2/wrapper/dists/apache-maven-3.9.9/977a63e90f436cd6ade95b4c0e10c20c/bin/mvn"

# 编译 + 单测（143 个）
"$MVN" -o -pl wows-replay-wg-shipdata test

# 打包（模块 jar;本模块是依赖库，不挂 main）
"$MVN" -o -DskipTests -pl wows-replay-wg-shipdata package
```

> 根 `pom.xml` 本次补了 `maven-surefire-plugin` 的 `pluginManagement`（3.5.2，本地仓库已有）——
> 修掉此前 Maven 默认 surefire 3.2.5 离线缺 provider、`mvn -o test` 跑不了的问题。

**本模块是依赖库（Maven jar），不提供 CLI、不挂 `wows-replay-wg-main`**：其它项目加依赖后直接用 Java API
（`api.ShipDataCompiler.compile(...)` / `ttx.Orchestrator.shipStats(...)` / `derived.Derived.core(...)`）。
`api.ShipDataCompiler.compile` 目前仍是 P0 stub（抛 `ShipDataException(Kind.COMPILE)`，P4 实现）。

---

## 2. 已实现文件（包 `com.shinoaki.wowsreplay.shipdata`）

### P0 · 契约与骨架

| 文件 | 说明 |
|---|---|
| `emit/ShipVo` | 单船 VO（含 `Blueprint`/`Modules`/`Stats`/`Extras` 全部嵌套 record，字段对齐 05 §3.1） |
| `emit/Manifest` | `schema/version/compiledAt/source/counts/meta/warnings/report/partial/partialOnly` |
| `emit/ShipsIndex` `EquipmentTable` `SignalsTable` `TalentsTable` `CommandersTable` `SkillGridTable` `ModifierMetaTable` `TechTreeTable` | `meta/*.json` 契约 |
| `emit/View` | `sections→blocks→rows`（row：key/labelKey/labelArgs/value/format/unit/positive） |
| `emit/Cost` `ModifierValue` `Trigger` `AppliesTo` | 共用值类型 |
| `ttx/TtxStat`(81) `ttx/Unit`(18) `ttx/Direction` | 卡面枚举清单（声明顺序 = 将来 rows 的输出顺序；**没有 `ALL` 常量**，用 `values()`） |
| `ttx/FormulaId`(33) `ttx/FormulaLedger` | 公式台账（P0 的 19 条 + P2 新增 14 条；出处行号已补） |
| `derived/DerivedStat`(51) `derived/DerivedUnit`(11) | 派生枚举清单（声明顺序 = 输出顺序；用 `values()`，没有 `ALL`） |
| `view/ViewFormat`(17) | `format` 合法集合 |
| `api/CompileOptions` `CompileReport` `ShipDataException`(Kind) `ShipDataCompiler` | 库入口（**无 CLI**；compile 仍 P0 stub，抛 `Kind.COMPILE`）；原 `cli/` 已改名为 `api/`、`ExitCode` 已删 |
| `docs/ship-data-pipeline/shipdata-contract.d.ts` | TS 契约草案（P6 移到 `wows-replays-web/src/services/shipdata/types.ts`） |

### P1 · 解码与实体

| 文件 | 说明 |
|---|---|
| `pickle/GameParamsPickleReader` | 协议 2 全集 + 4/5 常见 opcode；`read(byte[]) → Decoded(value, protocol, opcodeCounts, maxMemoIndex, globals)`、`decode(byte[])` |
| `pickle/RawObject` `pickle/Tuple` `pickle/PickleException` | 类实例（`className` + `fields`）/ 元组 / 带 offset+opcode 的异常 |
| `gameparams/GameParamsFile` | 读文件 → 字节逆序 → zlib inflate → `Content(pickle, fileBytes, inflatedBytes)` |
| `gameparams/GameParamsRoot` | `baseDict(root)`：`{"":{...}}` / 扁平 dict / list、tuple 首元素 |
| `gameparams/ParamType` | `fromTypeInfo(type)`；未识别 → `OTHER` |
| `gameparams/RawParamMapper` | GPData → `Param`（id/index/name/typeinfo、`NOISE_FIELDS` 过滤、`rawTypeName`） |
| `gameparams/GameParamsIndex` | `build(baseDict, warnings)`；`byId/byIndex/byName`、`all()`、`typeCounts()`、`unmappedTypeCounts()` |
| `gameparams/GameParamsFormatException` | 文件/格式异常（库调用方按 `ShipDataException.Kind.INPUT` 处理） |
| `model/Param` | 统一实体外壳 record（9 个字段同 02 §1） |
| `model/Fields` | 字段取值工具（`str/l64/i32/f64/bool/map/list/strList` + 默认值；类型不符记 warnings；`RawObject`/`Tuple` 自动当 dict/list） |
| `model/Ship` | `id,index,name,species,nation,tier,group,isPaperShip,originShipName,upgradeInfo,fields,components` + `component(name)`/`slot(name)` |
| `model/ShipUpgradeInfo` `UpgradeSlot` `UpgradeOption` | 5 槽模型（`SLOT_ORDER`、`UC_TYPE_TO_SLOT`）；slot 只含有数据的槽位，缺槽 `slot(x)==null` |
| `model/ComponentUnit` | 组件按需视图（`name` + `fields`） |
| `model/ShipMapper` | `Param(SHIP) → Ship`：槽位/stock/选项链排序/组件解析（内嵌 GPData → 字符串引用 → `byName` 回退） |
| `model/IdsKeys` | 02 §5 的 IDS key 规则（原始值，无 `@`；ship/unit/modernization/consumable/skill+`upperSnake`/commander/talent/exterior） |

### P2 · 卡面引擎（✅ 核心完成）

| 文件 | 说明 |
|---|---|
| `ttx/Components` | 组件快照（Hull/Engine/Gun/Artillery/SecondaryGun/Secondaries/TorpedoLauncher/FireControl）。P2 扩：burnNodes/floodNodes/depthSpeedCoefs/buoyancyRudderTime/maxBuoyancySpeed、Gun.armor/ Gun.hasTraverse / sameGunStats() |
| `ttx/ComponentsFactory` | 从 `Ship` 构建 `Components`（遍历 5 槽所有 UpgradeOption；键 = 升级项 key；secondaries 以 hull 升级名索引；HP_* 硬点按 key 字典序） |
| `ttx/ShipStats` | 卡面全量 model（15 个嵌套 record，与 `ShipVo.Blueprint` 一一对应；`toBlueprint()` 直接映射）。consumables 暂 null（P5） |
| `ttx/Selection` | 5 槽选择 + `stock(Ship)`（用 UpgradeSlot.baseline） |
| `ttx/Constants` | 常量 + dispersionHorizontal/clampedDispersionCoeff/lerp + DispersionCurve/DispersionEllipse/dispersionEllipse（×BW_TO_METERS=30 米） |
| `ttx/ModifierBundle` `ttx/Projectile` `ttx/ArmorMaterials` | P2 地基（原样，已被 factories 引用） |
| `ttx/Orchestrator` | `shipStats(Ship, GameParamsIndex)`（stock）/ `shipStats(Ship, Selection, ModifierBundle, int level, GameParamsIndex)`；`artilleryDispersion()` / `artillerySigma()` |
| `ttx/factories/*` | Durability、Mobility、Battery、UnderwaterMobility、Armor、Visibility、Artillery、ShellStats、WeaponTables、Secondaries、Torpedoes 共 11 个类 |
| `ttx/FormulaLedger` `FormulaId` | 19 条旧公式补出处行号 + 14 条 P2 新公式（共 33 条；AA_* 两条标 P5） |
| `derived/Derived` `DerivedRow` | 核心派生：MainBatteryBarrels/SalvoDamage/DamagePerMinute/主炮 H+V 散布/Sigma/副炮 H+V 散布/TorpedoTubes + `mountSalvo` |

### 测试（P0/P1/P2：53 个）

| 测试类 | 数 | 覆盖 |
|---|---:|---|
| `emit/ContractSerializationTest` | 4 | `isPaperShip` 键名、null 省略、modifier-meta 形态、枚举数量 81/51 |
| `pickle/GameParamsPickleReaderTest` | 9 | 手工 pickle：dict 标量、NEWOBJ+BUILD、TUPLE1-3/MARK/APPEND、OBJ、REDUCE(`copy_reg._reconstructor`)、proto4(STACK_GLOBAL/MEMOIZE/FRAME/SHORT_BINUNICODE)、latin1 回退、LONG1 负数、未知 GLOBAL/opcode/截断 |
| `gameparams/GameParamsFileTest` | 3 | 真实样本大小/魔数（缺失则 skip）、缺失/空/非 zlib、反转+zlib 往返 |
| `gameparams/GameParamsRootTest` | 1 | 4 种顶层形态 + 非法 |
| `gameparams/GameParamsRealDataTest` | 7 | 见 §4 锚点；含「1,246 艘 Ship 全部映射无异常/0 告警」 |
| `model/FieldsAndIdsKeysTest` | 3 | Fields 取值/告警、RawParamMapper 未知类型+噪声过滤、IdsKeys 规则 |
| `ttx/ComponentsFactoryTest` | 6 | Gearing 组件快照、floodProb 推导、Tuple ammoList、hasTraverse、armor、Bogue EngineDefault/无 artillery、Nagato A/B_Hull、Balao 水下/电池、硬点谓词 |
| `ttx/FactoriesTest` | 10 | 六分区 factory 手算锚点、modifier 折叠、散布 ×30/NC 271m、射程 cap、shell 伤害/穿深/起火、副炮分组/label、鱼雷、空分区 null、FormulaLedger 覆盖 |
| `ttx/GoldenSamplesTest` | 4 | 8 船金样本：ShipStats 全字段（除 consumables）逐字段 1e-4 相对；derived 核心；结构锚点 |
| `derived/DerivedCoreTest` | 6 | Gearing 手算派生子、modifier 缩放、Bogue 仅副炮散布、潜艇/重巡锚点、mountSalvo 语义、StockRanges |

---

## 3. P0 契约决策（已同步进 05 文档；后续别改）

1. `modifier-meta.json` = `{"schema":1,"modifiers":{name→{op,base,measure,digits,positive,titleKey?}}}`（05 §1 顶层 schema 约定 vs 04 §3.2 裸 map 的冲突，已按带 schema 定）。
2. `consumables[]` 字段**平铺**（不套 `extra`）；`charges`/`maxAmmo` 的 `-1` = 无限；`shells[].name`/`torpedoes[].name` 是 Projectile 内部名（无 `@`）。
3. `blueprint` 字段集按 ttx `ShipStats` 全量（见 `ShipVo` 嵌套 record / TS `ShipBlueprint`）。
4. `Cost = {xp?, gold?, cr?}`（`gold` 仅舰船造价有；`nextShips[].requires` 只用 xp/cr）。
5. record 里 `isPaperShip` / `isDamageIncreasing` 用 `@JsonProperty` 固定键名（否则 Jackson 可能按 is-getter 改名）。
6. 所有产物 `schema = 1`；缺失值省略（`@JsonInclude(NON_NULL)`）。

---

## 4. 实测数据事实（15.10，已验证）

**文件**：17,424,739 B → 反转 + inflate 91,641,227 B；`80 02`（proto 2）；memo 最大 1,306,729；
`GLOBAL` 仅 `GameParams.GPData`、`GameParams.TypeInfo`。解码耗时（本机 Java 25，`-Xmx6g`）：inflate ≈ 0.36s，pickle ≈ 2.0s。

**顶层**：dict 13 键 `""、RU、CN、PT、LOC、NA、ASIA、ST、PS、EU、CLANST、TST、XBOX`；取 `""` → **24,496** 实体。

**类型分布（15.10）**：`Ability 209, Achievement 437, Aircraft 894, BattleCard 403, BattleScript 85, Building 99,
Campaign 347, Catapult 104, ClanSupply 93, Collection 1409, Component 16, Crew 670, Director 546, DogTag 634,
Exterior 2381, Finder 324, Gun 2469, Modernization 137, Other 771, Projectile 3310, Radar 357, Reward 109,
Sfx 10, Ship 1246, Unit 7437`。

**实体形态**：值为 `RawObject(GPData)`；`typeinfo` 为 `RawObject(TypeInfo){type,species,nation}`。
Ship 的顶层 `nation` 字段为 null，**nation 要取 `typeinfo.nation`**。

**噪声字段（已剔除）**：`Cameras`、`DockCamera`、`UnderwaterCamera`、`damageDistribution`、`salvoParams`。

**ShipUpgradeInfo**（`RawObject(GPData)`，混合键）：

- 元数据：`costXP`、`costCR`、`costSaleGold`、`costGold`、`lockedConfig`、`requiredShip`、`value`
- 升级项（`RawObject(GPData)`）：`canBuy`、`nextShips`(list)、`branchId`、`ucType`、`components`(dict)、`prev`(str)
- 5 槽 `ucType`：`_Hull`→hull、`_Engine`→engine、`_Artillery`→artillery、`_Torpedoes`→torpedoes、`_Suo`→fireControl。
  其他 ucType 不进 5 槽模型：`_Fighter/_DiveBomber/_TorpedoBomber/_SkipBomber/_FlightControl/_Abilities/_PrimaryWeapons/_SecondaryWeapons/_Shield/_Sonar…`
- **stock = `prev == ""`**（缺 `prev` 也视为 stock）；选项按 `prev` 链排序（stock 在前，链外按原序补尾）。
  ⚠️ 名字带 `_STOCK` 的不一定是 stock：Gearing 的 `_Torpedoes` stock 是 `PAUT902_D10_NEW_STOCK`，`PAUT901_D10_TORP_STOCK` 的 `prev` 指向它。
- `components` 常见键：`hull/engine/artillery/atba/torpedoes/airDefense/airSupport/fireControl/depthCharges/pinger/finders/directors/radars/airArmament/visualCustomizations/specials/abilities/innateSkills…`
- ⚠️ **组件名不固定**：Bogue 的引擎组件叫 `EngineDefault`（不是 `A_Engine`）。P2 取组件务必走 `UpgradeOption.components()` 的名字，不要硬编码 `A_Hull`/`A_Engine`。
- 组件本体是 Ship 字段上的内嵌 `RawObject(GPData)`；个别版本是字符串引用（→ `byName` 查独立 `Unit`）。两种形态 `ShipMapper` 都已兼容。

**测试锚点**（真实 15.10）：

| 船 | 断言 |
|---|---|
| `PZSC719_Tianjin` | id 3540956368 / index PZSC719 / tier 9 / group special / species Cruiser / nation Pan_Asia / isPaperShip true；槽位 `[hull, engine, artillery, fireControl]`（无 torpedoes）；baseline `PZUH819_HULL_TIANJIN` / `PZUE819_ENG_TIANJIN` / `PZUA819_ART_TIANJIN` / `PZUS819_SUO_TIANJIN`；`costGold=18000`；`A_Hull.health=50500.0`、`A_Artillery.sigmaCount=2.05`、`A_FireControl.maxDistCoef=1.0`；hull 项 `components.hull=[A_Hull]`、`atba=[A_ATBA]` |
| `PASA002_Bogue_1942`（航母） | 槽位 `[hull, engine]`（artillery/torpedoes/fireControl 均 null）；hull 选项 `[PAUH431_Bogue_1942, PAUH432_Bogue_1943]`；前者 `A_Hull/A_ATBA`，后者 `B_Hull/B_ATBA` |
| `PASD013_Gearing_1945` | torpedoes 选项 `[PAUT902_D10_NEW_STOCK, PAUT901_D10_TORP_STOCK]`（`A_Torpedoes`→`B_Torpedoes`）；`nextShips` 含 `PASD111_Joshua_Humphreys` |
| `B_Hull` 样本 | `PASA002_Bogue_1942`、`PWSD907_Pirate_Grom`、`PGSD105_T_22` |

### §4.1 P2 探查：15.10 Gearing（`PASD013_Gearing_1945`）真实字段（已实测）

**组件名**（`Ship.components().keySet()`）：`A_AirDefense, A_Hull, A_Artillery, A_Torpedoes, B_Torpedoes, A_Directors, A_Radars, A_DepthChargeGuns, A_Engine, A_FireControl`。
→ 引擎组件本版本就叫 **`A_Engine`**（没有 `EngineDefault`，那是 Bogue 个例）；一律走 `UpgradeOption.components()`。

**`A_Hull`**（字段极多，卡面只用这些）：

| 字段 | 值 | 说明 |
|---|---|---|
| `health` | 19400.0 | Double |
| `maxSpeed` / `speedCoef` | 36.0 / 1.0 | |
| `turningRadius` / `rudderTime` | 640.0 / 4.25 | |
| `visibilityFactor` / `visibilityFactorByPlane` | 7.33 / 3.41 | 水面 / 对空隐蔽 |
| `visibilityCoefFire` / `visibilityCoefFireByPlane` | 2.0 / 2.0 | 开火惩罚系数 |
| `visibilityCoefGKInSmoke` | 2.83 | 烟中隐蔽系数 |
| `floodNodes` | `[[0.333, 0.25, 40.0], [0.333, 0.25, 40.0]]` | `[伤害系数, 每秒伤害, 持续秒]` × 区段 |
| `burnNodes` | `[[0.5005, 0.3, 30.0] ×4]` | `[起火概率, 每秒伤害, 持续秒]` × 区段 |
| `armor` | `{1=0.0, 65617=19.0, 65692=19.0, 65583=20.0, …}` | **Map<Long,Double>**：key = 装甲块 id（位图索引），value = 厚度 mm。解析后由 `ArmorMaterials.collisionMaterialName(id)` 映射材质名，再按 `armorTypeClassifies` 归类 |
| `floodProb` | **不存在**（null） | ⚠️ 不是原始字段！参考实现 `provider.rs:1491 read_flood_prob` 由 `floodNodes[0][0]` 推导：`(0.333 - floodNodes[0][0]) / 0.333`（`DEFAULT_UW_DAMAGE_COEFF`）。`Components.Hull.floodProb` 需用此式填，别用 `f64(f,"floodProb")` |

**`A_Artillery`**：非硬点字段 `maxDist=11120.0`（BigWorld 单位，非 km）、`sigmaCount=2.0`、`minDistH=50.0`、`minDistV=110.0`、`taperDist=4000.0`、`artificialOffset=0`、`ammoPool={AP=99999,HE=99999,…}`、`AuraFar`/`AuraFar_Bubbles`（GPData 62 字段，AA 用，P5）；硬点 `HP_AGM_1/2/3`。

**Gun（`HP_AGM_1` 等）**：`shotDelay=3.0`、`rotationSpeed=[25.0, 15.0]`（**数组**，取 `[0]` 为炮塔转速、`[1]` 通常为俯仰/切换）、`numBarrels=2`（整数）、`barrelDiameter=0.127`（**米**）、`ammoSwitchCoeff=1.0`、散布七字段 `minRadius=0.5, idealRadius=8, idealDistance=1000.0, radiusOnZero=0.2, radiusOnDelim=0.5, radiusOnMax=0.6, delim=0.5`、`ammoList=[PAPA044_Main_127mm_HE_C_Mk_32, PAPA004_Shell_127mm_AP_SC_Mk_38]`（**可能是 `Tuple` 而非 list**，用 `Fields.list`/`strList` 兼容读取）、另有 `horizSector=[-146.0,146.0]`、`vertSector=[-1.0,85.0]`、`armor={65580=20.0}`、`smallGun`(此炮为 null)、`id/index/typeinfo` 等。
⚠️ `traverse` **不是**原始键（null）；参考实现 `MountPoint::traverse`（`wowsunpack/.../types.rs`）由 `horizSector`/`vertSector` 推导，Java 侧同样由这两个字段推导（按我们的模型实现，不必照搬 Rust 结构）。
弹药名（`ammoList[]`）→ `GameParamsIndex.byName()` → `ParamType.PROJECTILE`（如 `PAPT027_Mk_16_mod_1` type=PROJECTILE species=Torpedo）。

**`A_FireControl`**：只有 `{sigmaCountCoef=1.0, maxDistCoef=1.0}` 两项（Double）。

**`A_Torpedoes`**（`HP_AGT_1` 等）：`shotDelay=103.0`（整轮装填）、`rotationSpeed=[25.0, 25.0]`、`numBarrels=5.0`（**Double**，不是 int）、`ammoSwitchCoeff=0.2`、`ammoList=[PAPT027_Mk_16_mod_1]`（单元素）；非硬点键：`loaders/useGroups/useOneShot/groups/ignoreGroups`；硬点还有 `torpedoAngles/timeBetweenShots/numAmmos/timeToChangeAngle/timeToChangeSpeed/shootSector/availableBuoyancyStates` 等。

**`ShipAbilities`**（消耗品来源）：Ship 顶层字段，`RawObject` 字典，键 = `AbilitySpecial, AbilitySlot0..AbilitySlot4`，每项 `RawObject`。消耗品详细解析参考 `ttx/consumables.rs`，P2 末或 P5 再做。

**`Projectile`**（`PAPT027_Mk_16_mod_1`，species=Torpedo）：`alphaDamage=53500.0, damage=1200.0, speed=66.0, maxDist=350.0, visibilityFactor=1.4, burnProb=0.0, uwCritical=3.23, torpedoType=0, bulletDiametr=0.533, maneuverDist=0.0, armingTime=1, distanceOfDamage=[]`。
注意 `PAPA127_127mm_HE` 这个**名字不存在**（返回 `type=null`）；真实名字是 `PAPA044_Main_127mm_HE_C_Mk_32`，查弹药用 ammoList 里的名字，别猜。

---

## 5. P1 实现要点 / 坑

- 全量解码（不按类型过滤）；`Param` 映射后原始树可丢（P2 起只持有 `GameParamsIndex` 的 `Param`/`Ship`）。
- 字符串：`SHORT_BINSTRING`/`BINSTRING` 按「UTF-8 严格 → latin1 回退」；ASCII 走快路径。
- 数值：`BINFLOAT` 大端 IEEE754；`BININT` 小端有符号 4 字节；`LONG1/4` 小端补码（超出 long 用 `BigInteger`）；`BININT1/2` 无符号。
- memo：`ArrayList` 稀疏下标直接访问；越界/负 index 抛 `PickleException`。
- 未知 opcode / 不在白名单的 GLOBAL → `PickleException(offset, opcode)`，白名单：`GameParams.GPData`、`GameParams.TypeInfo`、`copy_reg._reconstructor`、`__builtin__.object`（含 py3 拼写）。
- `ShipUpgradeInfo` 里 `costXP` 等标量项与非 5 槽 ucType 都被跳过，不报错。
- 设计稿 02 §6 没列、P1 额外加的：`model/IdsKeys`（02 §5 的 key 规则）、`model/ShipMapper`、`gameparams/ParamType` 的 `typeInfoName()`。
- `ShipUpgradeInfo.nextShips` = 所有升级项（含非 5 槽）`nextShips` 的并集（排序去重，值是船内部名，不是 id）。
- 告警字符串（`warnings`，供 P4 写 manifest.report）：`字段 'x' 类型不符：期望 …，实际 …`、`stockFallback: …`、`missingComponent: …`。
- P1 没做的：解码耗时/内存统计尚未暴露（P4 由 `CompileReport.timings` 返回）；实测数字见 §4。

---

## 6. P2 卡面引擎：已完成（2026-12-21）

### 6.1 完成清单（§6.1 第 1~7 步）

| 步 | 状态 | 产出 |
|---|---|---|
| 1 ComponentsFactory | ✅ | `ttx/ComponentsFactory`；`Components` 扩字段；HP_* 硬点按 key 字典序（Rust pickled::Dict 顺序） |
| 2 ShipStats | ✅ | `ttx/ShipStats`（全子结构 record + `toBlueprint()`）；`ttx/Selection`（stock baseline） |
| 3 factories | ✅ | `ttx/factories/*`：Durability/Mobility/Battery/UnderwaterMobility/Armor/Visibility/Artillery/ShellStats/WeaponTables/Secondaries/Torpedoes |
| 4 Orchestrator | ✅ | `ttx/Orchestrator.shipStats(...)` 总装配 + `artilleryDispersion` / `artillerySigma` |
| 5 derived 核心 | ✅ | `derived/Derived` + `DerivedRow`：Barrels/Salvo/DPM/主炮 H+V 散布/Sigma/副炮 H+V 散布/TorpedoTubes |
| 6 消耗品 | ✅ P5 | 已在 P5 完成（§10.1：`ShipStats.consumables` 19 字段 + 14 TtxStat 行；8 船 31 卡 golden 对拍）。 |
| 7 单测 + 金样本 | ✅ | 26 个 P2 新单测（见 §2 测试表；P2 结束时 53 全绿） |

### 6.2 金样本与对拍

- 生成器：`temp/golden-gen`（Rust；path 依赖本地 wows-toolkit 的 wowsunpack `ship_stats_stock` + wows-ship-stats `Derivation`，15.10 GameParams）。
  - 本机 cargo 离线缓存只有 pickled 2.0.0-alpha9：生成器改用 `temp/wt-min`（wows-core/wowsunpack/wows-ship-stats 的最小 workspace 副本，Cargo.toml 的 pickled 改 alpha9）；**未改 wows-toolkit 本体**。
  - 产物：`wows-replay-wg-shipdata/src/test/resources/golden/*.json`（8 船：Gearing / Tianjin / Bogue / Nagato / Louisiana / Hindenburg / Balao / Yamato）。
  - 每份 JSON：`{ship, stats: wowsunpack ShipStats 全量（含 consumables）, derived: 核心 9 类 stat 过滤后的实际行（逐船 1–14 行；Bogue 2 / Balao 1 / Gearing 9 / Hindenburg 11 / Nagato 12 / Yamato 14 / Tianjin 10 / Louisiana 10）}`。
- `GoldenSamplesTest`：`ShipStats` 全字段（除 consumables）逐字段比，数值容差 1e-4 相对；derived 按 (stat,qualifier,unit) 比；8/8 全绿。
  - golden `ammo_kind` ↔ Java `Shell.ammo`；golden `max_ammo: "Infinite"` ↔ Java `-1`。
  - `B_Hull` 样本用 **Nagato（PJSB010_Nagato_1944）**：hull 槽 `PJUH611_Nagato_1941`→A_Hull / `PJUH612_Nagato_1944`→B_Hull，两条 Hull+Secondaries 都在 Components 中。
- 未对拍：consumables（P5）、AA/特殊能力/着火进水等派生（P5）。

### 6.3 P2 实测坑（已踩）

- 散布 `to_meters()` 是 **×BW_TO_METERS=30**（不是 BW_TO_SHIP=15）→ `Constants.DispersionEllipse.*Meters()` 用 30。
- Rust `pickled::Dict` 遍历顺序是 **key 字典序**：HP_* 硬点必须按 hardpoint 排序，否则副炮分组/label 错（Bogue HP_AGS_1 先于 2；Yamato "155 mm" 在前）。
- `floodProb` 由 `floodNodes[0][0]` 推导：`(0.333 - v)/0.333`（v==0.333 → 0.0）。
- `Gun.hasTraverse` = 有合法 `horizSector` 二元组；derived 的 salvo 只算 hasTraverse 的炮。
- `MainBatteryBarrels` 用 Rust `Option<u32>::sum` 语义：任一 `numBarrels==null` → 整行不产出（不是跳过）。
- stock 选择下 derived 的 dispersion at stock range == `artillery.dispersion`（/vertical）。
- Visibility 的 has_big_gun 门槛 = first gun barrelDiameter ≥ 0.149；Gearing 127mm 是 small → 不乘 GMBigGunVisibilityCoeff。
- 主炮 shell 的 qualifier = Projectile `ammoType`（null 时用 projectile name）。
- armor 极值：`materialId=(rawKey & 0xFF)` → collisionMaterialName → armorTypeClassifies；无归类 → 6/6；并集主炮硬点 armor（Gun.armor）。

### 6.4 下一步（P4 接口；P3 已接上）

- `Orchestrator.shipStats(ship, selection, modifiers, level, index)` 已接受非 identity bundle；P3 的 `BuildEffects.resolve(...).bundle()` 已能喂给它（见 §8）。
- 未接：`ShipStats.rows()`（TtxStat 展平）、consumables、view、derived 其余 42 项（fires / torpedo rates / AA 等，依赖 bearing/coverage；P5）。
- `ShipStats.toBlueprint()` 可直接产出 P4 的 `ShipVo.Blueprint`。

---

## 7. 交接备忘

- **改动文件**（P0~P2 + 无 CLI 改动已在 `fbe00db`；P3 在其后未 commit）：
  - `pom.xml`（module 换 shipdata、dependencyManagement、surefire pluginManagement）
  - `README.md`（模块表 + 依赖图）
  - 新增 `wows-replay-wg-shipdata/**`（其中 `api/` 是库入口；**无 CLI**；`wows-replay-wg-main` 未挂依赖）
  - 删除 `wows-replay-wg-ship/**`（含 `temp/ship_cp.txt`）
- **文档**：`docs/` 在 `.gitignore` 第 564 行 → `docs/ship-data-pipeline/**` 不进 git；交接给别的环境时要单独传。
- **任务看板**：P0/P1/P2/P3 completed（P2 核心完成；消耗品/防空等扩展未做）；P4~P6 pending。
- 本地 scratch 新增：`temp/golden-gen/` + `temp/wt-min/`（Rust 金样本生成 + 离线最小 toolkit 副本）、`temp/p2-golden/`（8 份 golden，副本在 shipdata/src/test/resources/golden）。
- 本地 scratch：`temp/p2-inspect/` 为 P2 探查脚本（可删，事实已收录 §4.1）；真实样本 `temp/wows-data/data-15.10.*` 未入 git。


---

## 8. P3 已实现（2026-12-21）：修正规则 + 全局表

**结果：101 tests / 0 failures / 0 errors / 0 skipped（15 个测试类；53 旧 + 48 新）。** 新增 9 个 main 类（86 个 main java）、3 个资源、5 个测试类。

### 8.1 新增类（`build/`）与 API

| 类 | 作用 / 关键 API |
|---|---|
| `ModifierOp` · `ModifierMeta` | 折叠方式（MUL/ADD/MIN/MAX，wire=mul/add/min/max）与展示元数据（base/measure/digits/positive/titleKey）+ `toEmit()` |
| `ModifierCatalog` | 目录：MODIFIER_SETTINGS 快照 555 条 → **565 个 known 名**：550（base∈{1,0}）+ 10 mul 缺口 + 3 add 缺口 + `GMMaxDistAbsoluteCap`(min,9999999) + `GMSigmaCount`(mul)。`standard()` / `meta(name)` / `unknown(Collection)` / `toTable(names)` / `toTableAll()`。资源 `src/main/resources/.../build/modifier-settings.json`（72 KB，build 11791718） |
| `OptionExtractor` | `extract(index[, catalog[, warnings]]) → Result`：`equipment` / `signals` / `talents` / `commanders` + `unknownModifiers` + 4 张 key 查找表；`parseModifiers(raw, catalog, unknownSink)`（scalar / speciesValues 归一等）；`isModApplicable(Ship, Modernization)`（用 `AppliesTo.groups`）。15.10：**137 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders** |
| `Build` | 选配 record：`selection` + `modernizations`/`skills`/`signals`/`talents` + P5 占位 `allTriggersMet`/`healthPercent`（null→100）；列表构造时去 null/去重/**按 key 排序**；`Build.stock(ship)` |
| `BuildEffects` | `resolve(ship, build, index[, catalog])` → `bundle()` / `activeConditions()`（P3 空）/ `mergesFireZones()`（false）/ `unknownModifiers()`（**只收本次选择遇到的未知名**）；折叠顺序 modernizations → skills → signals；skills 跳过 `lastChanceReloadCoefficient*`；按 catalog op 从 `meta.base` 起折，缺 species 列 skip、未知名不折；空贡献 → identity |
| `EffectiveModifiers` | 工厂消费的生效值壳（P3 只有 `ModifierBundle bundle`；null → identity） |
| `SkillGrid` | 技能网格：资源 `skill-grids.json`（wows-toolkit 5 个布局，MIT 归属另文件）；`table()`（15.10 → 15.2.0 布局）/ `table(build)` / `layoutFor(build)` / `skillTierBySpecies(...)` / `tierOf(species,skill)`。rows = 按 tier 的 4 行（非潜艇 4×6，潜艇 4×5），group 归一 `Attack/Defence/Support/Acumen` |
| `TechTree` | `build(index[, warnings])` → 1246 ships / 66 (nation,species) / 14 nation；`(nation,species)` 升序、组内 `(tier,id)`、`next` id 升序；Cost 三字段 15.10 全非空；**1 条 warning**：`PRSD108_Pr_20i_Tashkent` 的 nextShips 引用 `PRSD309_Pr_48` 不存在 → 忽略并警告（next 非空 392 艘） |

契约扩展：`emit.AppliesTo` 增加第 6 个字段 `groups`（+ `shipdata-contract.d.ts`、05 §5.2 同步）；`isModApplicable` 按 04 §4.6 使用（空列表 ≠ 全匹配）。`ModifierValue.excludedConsumables`：P3 的 `parseModifiers` 把该控制键直接跳过（不保留、不进 modifier / unknown / emit）；P5 消耗品 reload 展开前再扩契约。

### 8.2 15.10 实测与 P3 决定（与 04 的偏差以此为准）

- **ModifierCatalog**：555 = 376 base1 + 174 base0 + 5 非 0/1（mgVisibilityTime/smokeVisibilityTime/aimRange/workRange/planeVisibilityInSmoke → 不分类）→ 550；加 10 mul 缺口、3 add 缺口、cap、GMSigmaCount → **565**。`FormulaLedger` 64 个 distinct 名称 + 63 个代码读取名全可分类。
- **unknownModifiers（全量审计）= 17**：11 个输出 modifier 未登记（`GLShieldFactor, GMShieldFactor, GSShieldFactor, allyShieldRegenerationReloadCoeff, auxTorpBoosterReloadCoeff, missileBurnChanceBonus, missileReloadCoeff, shieldMaxHpCoeff, shieldRegenCoeff, shieldRegenerationDelayCoeff, shieldRegenerationReloadCoeff`——PXM 活动模式 + PCM040 + PCEF029）+ 6 个只在 LogicTrigger.modifiers 出现（`artilleryAlertEnabled, fireResistanceEnabled, nearEnemyIntuitionEnabled, nearRLSEnabled, priorityTargetEnabled, softCriticalEnabled`）。**P4 manifest 的 unknownModifiers 用这份；BuildEffects.unknownModifiers 只收本次选择**。
- **Skill**：670 Crew → 82 distinct key（48 个 Crew Skills 为空；每 key 出现 622 次）。同 key 变异体按「canBeLearned=true 且 isEpic=false」标准版为代表；**tier=null**（格位行待 P4 用 SkillGrid 填），**points=max(GameParams tier map)**（1–4；13 个 key 跨舰种不同），species = tier map 六键 → 82 条全六类（真正可学性看 skill-grid）。21 个技能有 trigger：binary 16 / healthScaled 2 / heat 1 / stacking 2；LogicTrigger 的 modifiers 不进 Skill.modifiers。
- **Signal**：SignalFlag 15 个 → hidden 1 个 → 14 个，sortOrder 1..14。**15.10 SignalFlag 没有 title 字段** → name/description 用 `IdsKeys.exteriorName`/`exteriorDesc`（`IDS_<UPPER>` / `_DESCRIPTION`）。PCEF028 等 6 列同值 dict 归一为 value。
- **Talent**：13 Crew / 48 UniqueSkills 条目 → **33 token**（key=`<crew.index>_<sortIndex>_<sorted uniqueType>`，与旧站 33 个 token 一致）；15 个 token 有 REGULAR+OPERATIONS 两变体 → 每 token 一条，代表取 REGULAR（OPERATIONS 差异值 P3 不表达）；description 用 `IDS_TALENT_<token>_DESCRIPTION_BATTLE_GROUP_REGULAR|OPERATIONS`；triggers=binary（activator type）；modifiers=effect 的 base 值（level_N 不展开，P5）；48 条 raw 条目也进 Commander.uniqueSkills。
- **Commander**：670 条（含 5 个 isTemplate，不筛）；unique 68；有 talent 的 13；skills 82 或空；**skillInstances=null、icon=null**（没有定死的来源，05 待定）。
- **TechTree**：全收 1246 艘（含 Events 等）；cost 三字段 15.10 全非空；唯一缺失 next 引用 → 1 warning（见 8.1）。
- **SkillGrid**：5 个布局 10.0.0→15.2.0（min_build 3343484→12116141），15.10 build 13533378 → 15.2.0；82 distinct skill key，10 个跨舰种 tier 冲突（GmTurn 等），所以只提供 species→skill→tier。
- **BuildEffects 锚点**：PCM013 → Gearing reload 3.0→2.64、DPM_HE 216000→245454.545、rotSpeed 25→21.75；DefenseHp → Gearing health 19400→22900（DD 350）/ Hindenburg 51900→56400（CA 450）；混合 build（PCM013+DefenseHp+GmReloadAaDamageConstant+PCEF005）→ reload 2.508 / health 22900 / speed 37.8；`GMMaxDistAbsoluteCap` 9000 夹射程 11.12→9.0 km；`lastChanceReloadCoefficient*`（ArmamentReloadAaDamage / ArmamentReloadSubmarine）已跳过；8 船 stock 恒等仍绿。

### 8.3 P3 测试（48 新 / 5 类）

| 测试类 | 数 | 覆盖 |
|---|---:|---|
| `build/ModifierCatalogTest` | 4 | 565 名、op/base、gap/cap、unknown/toTable 排序、63 代码名 + 64 ledger 名全可分类 |
| `build/OptionExtractorTest` | 18 | 15.10 计数与稳定排序、PCM013 字段、skills 去重/points/triggers、signals、talents 归并、commanders、parseModifiers 归一、unknown 17、isModApplicable |
| `build/BuildEffectsTest` | 14 | stock 恒等（8 船）、PCM013/DefenseHp 手算、fold 四 op、缺列/坏值 skip、cap、lastChance 跳过、确定性、未知 key 忽略 |
| `build/SkillGridTest` | 6 | 5 布局、6 舰种 4 行、15.2.0 抽查、minBuild 选择、跨舰种 tier 冲突、序列化形状 |
| `build/TechTreeTest` | 6 | 1246/66/14、Montana、多前任/缺失 next warning、cost、确定性、空 index |

### 8.4 P4 直接可用 / 待接

- `OptionExtractor.extract(index)` → `equipment.json` / `signals.json` / `talents.json` / `commanders.json`；`SkillGrid.table()` → `skill-grid.json`；`TechTree.build(index, warnings)` → `tech-tree.json`；`ModifierCatalog.toTable(names)` → `modifier-meta.json`（names 需 = 选项 modifier 并集 ∪ 公式读取 63 名）。
- `BuildEffects.resolve(ship, build, index).bundle()` 可直接传 `Orchestrator.shipStats(ship, build.selection(), bundle, ship.tier(), index)`；`ShipStats.rows()` / `view` / `manifest` / `ShipDataCompiler.compile` 仍 P4。
- P4 可顺手：用 `SkillGrid.skillTierBySpecies(species)` 填 `Skill.tier`；确定 `Commander.skillInstances` / `icon`；处理 17 个 unknown（P5？）；`excludedConsumables` 进 P5 中间体。

---

## 9. P4 已实现（2026-12-23）

**结果：117 tests / 0 failures / 0 errors / 0 skipped（17 个测试类）。** 新增 `view/ViewBuilder` + `compile/` 4 个类，修改 `api/ShipDataCompiler`、`ttx/ShipStats`（rows()）。

### 9.1 新增 / 修改类

| 类 | 作用 |
|---|---|
| `view/ViewBuilder` | `build(ShipStats, List<DerivedRow>) → View`：sections/blocks/rows（stock 与 P6 calc 共用）。9 个 section；block = main/gun/shells/mounts/derived；row key = TtxStat 名（带 qualifier 时 `.<qualifier>`；derived 前缀 `derived.`）；labelKey = `datatools.ship.labels.<camel>`；titleKey = `datatools.ship.blocks.<...>`；带 qualifier 的行 `labelArgs = {"qualifier": ...}`。 |
| `ttx/ShipStats.rows()` | 81 个 TtxStat 展平（按枚举声明顺序稳定排序）；布尔 1/0（StatRow.value 是 Number）；consumables 为空时不出 consumable 行。 |
| `compile/ShipVoAssembler` | Ship + ShipStats + Derived → ShipVo：cost / nextShips / modules / stats / view / extras（hull：tonnage + size[3] → length/width/height）。 |
| `compile/MetaBundle` | P3 的 7 张内存表 + unknownModifiers。 |
| `compile/ContractCheck` | 05 §7 契约自检（文本原始 IDS key / view / 枚举闭合 / 有限值 / 引用完整 / 计数一致）；`checkShip` 公开给负面用例。 |
| `compile/OutputWriter` | staging 写入 → ships/meta 目录切换 → manifest 最后 atomic move；失败回滚；`recover(out)` 清理 `.staging-*` / `.old-*` 崩溃残留。 |
| `api/ShipDataCompiler` | P4 实现：validate → decode → index → 选船(only) → 逐船 stats/derived/view/ShipVo → meta 7 表 + ships-index → manifest → 契约自检 → 写盘 → CompileReport。 |

### 9.2 15.10 实测（`ShipDataCompiler.compile(new CompileOptions(SAMPLE, out))`）

- 6.4 s（decode 1763ms / index 135 / ships 619 / meta 1231 / write 2373）
- counts：entities 24496、ships 1246、shipFiles 1246、metaTables 8、warnings 1（TechTree 的 PRSD309 悬空引用）
- outputBytes 23,107,842（≈22 MB < 100 MB 预算）；unknownModifiers 17；stockFallbacks 0 / missingComponents 0
- out/ = manifest.json + ships/1246 + meta/8（ships-index / equipment / signals / talents / commanders / skill-grid / modifier-meta / tech-tree）
- manifest.version 缺省 = gp-<sha256 前12>；compiledAt UTC；source.sha256/bytes/pickleProtocol 与输入一致
- only → `<out>/.partial-<selector>/`（manifest partial:true / partialOnly；不改正式 out）
- 幂等：同输入再编 → 除 manifest.compiledAt 外逐文件 sha256 一致；pretty 只改缩进
- 错误分类：缺文件/坏数据 → INPUT；out 是普通文件 → OUTPUT；契约自检 → COMPILE（写 manifest 前）
- 失败不动旧 manifest；.staging-*/.old-* 清理（含崩溃残留恢复）

### 9.3 测试

| 测试类 | 数 | 覆盖 |
|---|---:|---|
| `api/ShipDataCompilerTest` | 10 | 全量 compile 契约/计数/manifest、抽样 ShipVo（blueprint/modules/stats/view/extras）、幂等（除 compiledAt）、only 局部产物、未匹配 selector、pretty、缺/坏输入 → INPUT、out 是文件 → OUTPUT、崩溃残留清理 |
| `compile/ContractCheckTest` | 6 | 合法样本通过；坏文本（空 / `@` 前缀）、坏 format、NaN、重复 view key、重复 derived key → Violation |

### 9.4 剩余（P5 / P6）

- P5：consumables（ShipStats.consumables 仍 null → view 不出 consumables section）、AA / 其余 42 derived、机组。
- P6：`WowsToolsModule` calc 接口 + 前端；ViewBuilder 共用（`ViewBuilder.build(stats, derived)`）。
- view 的 labelKey/titleKey 是新命名的 `datatools.ship.labels.*` / `datatools.ship.blocks.*`（P6 前端需补 i18n key）；`labelArgs.qualifier` 约定同理。


---

## 10. P5 进度（第一步，2026-12-23，未提交）

已做：
- `ttx/ConsumablesBuilder`：`Ship.ShipAbilities` 槽位（slot 升序 → abils）→ Ability Param 变体 → `ShipVo.Consumable`（19 字段，stock/base 值）；按 consumableType 去重（Rust seen）→ `ShipStats.consumables` → `blueprint.consumables`。
- `ShipStats.rows()`：14 个 Consumable* TtxStat 行（qualifier = consumable type）。
- `ViewBuilder`：consumables 分区（main + derived），fires / flood 分区。
- `Derived.core` 新增 10 项：ConsumableAllChargesTime、BatteryRechargeTime、FireChanceReduction、FireZones、FireDuration、FireDamagePerSecond、FireDamage、FloodDuration、FloodDamagePerSecond、FloodDamage（resistance.rs 语义，mergesFireZones 仍 false）。
- GoldenSamplesTest 新增 consumables 对拍（8 船 31 卡全字段，charges Infinite↔-1）；118 tests 全绿；全量 15.10 compile 5.5s / 32.25MB。

未做（P5 其余）：
- AA 派生 12 项 + A_AirDefense 解析
- FiresPerMinute* 8 项（fires.rs）
- Torpedo rate 12 项（torpedoes.rs + reload booster/buff）
- aircraft / airstrike / depth charge（新 aircraft/）
- 特殊能力（special_abilities）
- 消耗品 modifier 折叠（当前 stock/base 值；BuildEffects 的 gated 系数未接）
- mergesFireZones（Fire Prevention Expert）切换


### 10.1 P5 第二步（2026-12-23，未提交）

已做：
- `ttx/AntiAirDefense`：从 hull 的 airDefense + atba + artillery 组件解析 AuraNear/Medium/Far（areaDps=round(areaDamage/period)、hitChance、min/maxDistance、flak、guns 硬点），按 modifier 折叠 → BandDefense / FlakDefense → `AntiAirDefense.rating`；
- derived 新增 12 项 `Aa*`：Short/Medium/Long Dps（round）、Range（round2 km）、Mounts、AaFlakCount、AaFlakDamage、AaRating；
- derived 新增 2 项 fires-per-minute（all-mounts 口径）：`FiresPerMinuteTotalAllMounts`、`FiresPerMinuteSecondaryAllMounts`（main battery best ammo + 各副炮组）；
- ViewBuilder 新增 antiAir 分区 + fires 每分钟 specs；
- DerivedCoreTest 加 AA 手算锚点（Gearing 3708 hp rating 等）；119 tests 全绿。

仍未做（P5 余下）：
- `FiresPerMinuteTotal` / `MainBattery` / `Secondary` / `SecondaryGroup`（需 MountCoverage 的 by-bearing 几何）；
- `FiresPerMinuteAircraft`、`AircraftFireChance` 与 aircraft / airstrike / depth charge（无 aircraft 解析）；
- Torpedo rate 12 项（TorpedoLayout loader groups + ReloadBooster / ReloadBuff）；
- 特殊能力（special_abilities）；
- 消耗品 modifier 折叠（当前 stock/base 值）与 mergesFireZones。


### 10.2 P5 第三步（2026-12-23，未提交）

- `ttx/TorpedoLayout`：选中的 torpedo 组件硬点（HP_*GT_*）+ groups/loaders → launchers / tubes / loader groups / tubesPerReload。
- 派生新增 2 项（all-launchers，on-reload）：`TorpedoesPerMinuteAllLaunchers`、`TorpedoDamagePerMinuteAllLaunchers`（qualifier=鱼雷名）。
- ViewBuilder 加 specs（torpedoes/derived）。
- 119 tests 全绿（Gearing 期望列表更新）。

仍缺：WithReloadBooster / WithReloadBuff 以及 one-target 的 torpedo rates（需 coverage）、aircraft 相关、special abilities、consumable modifier 折叠、mergesFireZones。


### 10.3 P5 第四步（2026-12-23，未提交）

- `ConsumablesBuilder.facts()`：暴露 effectFields / buff（logic.buff|buffOnSelf）/ targetTeam（tacticalParams），与 build() 同序同去重。
- `Derived.core(..., GameParamsIndex)` 新重载（ShipDataCompiler 传入）；`addTorpedoRateRows` 支持三种 cadence：
  - on-reload（已有）
  - WithReloadBoosterAllLaunchers：consumableType=torpedoReloader + torpedoReloadTime → ReloadBooster.cycle；loaderLimited 时不出
  - WithReloadBuffAllLaunchers：buff → Modifier param（restrictions.subtype 适用性 + 首 level 的 GTShotDelay < 1）→ 60*(cooldown+work/factor)/((work+cooldown)*reload)
  - 行带 consumable 字段（card type label）
- 全量编译：50 船有 booster 行、227 船有 buff 行；119 tests 全绿。
- ViewBuilder 加 4 个 torpedo cadence specs。

仍缺：aircraft（FiresPerMinuteAircraft / AircraftFireChance）、special abilities、消耗品 modifier 折叠、mergesFireZones。
by-bearing 派生仍未做——需要 hull model 的 hardpoint facing（GameParams 无，golden 生成时 coverage=None）。


### 10.4 P5 第五步：aircraft 起火（2026-12-23，未提交）

- 新 `derived/AircraftFires`：`ShipUpgradeInfo` 的 4 个机队槽（_Fighter/_DiveBomber/_TorpedoBomber/_SkipBomber）→ 组件 planes 列表（组件字段在 ship 顶层 `ship.fields()`，不是 ship.components()）+ hull 的 airSupport ammoList → aircraft param（numPlanesInSquadron/attackerSize/attackCount/projectilesPerAttack/attackCooldown/hangarSettings/bombName）→ ordnance burnProb → sortie 频率（attacks>1 用 attackCooldown；否则 hangar restore 时间）。
- derived 新增：FiresPerMinuteAircraft（每个 aircraft source）、AircraftFireChance（burnProb×100）；FiresPerMinuteTotalAllMounts 加入 best stock squadron + best air strike。
- 全量：41/51 个 DerivedStat 有产出；缺的 10 个恰好是 by-bearing 的（coverage 需要 hull model facing，GameParams 不可得；Rust golden 生成时 coverage=None 也会缺这 10 个）。
- 119 → 121 tests：torpedoCadenceAnchors（PGSB989 booster、PBSB998 buff）、aircraftFireAnchors（PASA002 两个机队：SBD2 600 / Langley 10.08，chance 100 / 7，总 601.03）。
- ViewBuilder 加 fires/aircraft block。

下一步候选（P5 收尾）：消耗品 modifier 折叠、mergesFireZones、special abilities、机组/空袭/深弹明细（contract 未定）。


### 10.5 P5 第六步：消耗品 modifier 折叠 + mergesFireZones（2026-12-23，未提交）

- `ModifierBundle.apply(base, name)`：按 coefficients / bonuses 桶自动选乘或加（对齐 Rust ModifierBundle::apply）。
- `ConsumablesBuilder.build/facts(ship, index, modifiers)` 重载：`effective_consumable` 全部系数折叠——
  reload/preparation（allConsumableReloadTime → ConsumableReloadTime / planeConsumableReloadTime → <type>ReloadCoeff）、
  workTime（ConsumablesWorkTime / planeConsumablesWorkTime → <type>WorkTimeCoeff）、charges（+<type>AdditionalConsumables + additionalConsumables / planeAdditionalConsumables）、
  time-based capacity/minWorkTime/capacityRegen、regenCrew regenerationHPSpeed、smoke lifetime/radius、planeSmoke、fighter extraFighterCount、callFighters 3 项、regenerateHealth。
- `Orchestrator.shipStats` 把 modifiers 传给 ConsumablesBuilder；Derived facts 也带 modifiers。
- `Derived.core(..., GameParamsIndex, boolean mergesFireZones)`：Fire Prevention Expert 时 FireZones = nodes-1（nodes>2）。
- 新测试：consumableModifiersFoldIntoTheCard（合成 bundle 手算）；firePreventionExpertMergesOneFireZone。**123 tests 全绿**。
- 全量 compile identity 不变：36,105,137 bytes / 1246 ships；identity 下与上轮完全一致。


### 10.6 P5 收官（2026-12-23，未提交）

**已交付（123 tests 全绿，15 类；全量 compile 36,105,137 bytes / 1246 ships / 1 warning）**

| 项 | 状态 |
|---|---|
| ShipStats.consumables / blueprint.consumables（19 字段） | ✅ 8 船 golden 31 卡 496 字段对拍 |
| TtxStat Consumable* 14 行 + consumables view 分区 | ✅ |
| AA：aura/flak/mount 解析 + Aa* 12 项 + antiAir view 分区 | ✅ Gearing rating 3708 |
| fires：TotalAllMounts / SecondaryAllMounts / Aircraft / AircraftFireChance | ✅ |
| torpedo rates：on-reload + ReloadBooster + ReloadBuff（all-launchers 口径） | ✅ 50 / 227 船 |
| fire/flood 8 项 + BatteryRechargeTime + ConsumableAllChargesTime | ✅ |
| aircraft 起火：4 个机队槽 + hull airSupport | ✅ 659 船 |
| 消耗品 modifier 折叠（effective_consumable 全系数） | ✅ 合成 bundle 单测 |
| mergesFireZones（Fire Prevention Expert） | ✅ overload 参数 |
| derived 覆盖 | **41 / 51** DerivedStat 有产出 |

**按设计不出（非缺陷）**
- 10 个 by-bearing derived：FiresPerMinuteTotal / MainBattery / Secondary / SecondaryGroup，TorpedoesPerMinute、WithReloadBooster、WithReloadBuff，TorpedoDamagePerMinute、WithReloadBooster、WithReloadBuff。
  需要 hull model 的 hardpoint facing（来自装甲/模型导出，GameParams 无此数据）；Rust golden 生成时 `coverage: None` 同样跳过这 10 项。等 P6 接入模型数据后再开 `MountCoverage`。

**延后（05 契约未定义输出形状，不能凭空造字段）**
- 机组 / 空袭 / 深弹明细（wows-query aircraft.rs 风格）：数据已在 AircraftFires 用到起火；明细分区未定契约。
- special abilities（Combat Instructions / alternative fire mode，wows-query special_abilities.rs 是查询层的描述生成）：51 船有 RageMode、可解析；05 契约没有对应字段/分区定义。
- priority sector（AA 已解析 phases/cooldown，无 derived 行消费它）。

**后续若要继续 P5+**：先补 05 契约（specialAbilities / aircraft 分区）+ Java record + TS 类型，再搬 wows-query 的 special_abilities / aircraft 查询层。


### 10.7 P5：by-bearing 全部 10 项 + `spi.HullHardpointFacings`（2026-12-23，未提交）

- 新包 `spi`：`HullHardpointFacings`（@FunctionalInterface，`NONE` 默认）+ `HullGeometryQuery(shipId, shipIndex, shipName, hullUpgrade)`。
  其它项目实现：返回 `HP_*` → yaw 度（0=船头、右舷正，armor extract `hull_models[].hardpoints[].yaw()`）。
- `CompileOptions` 加第 6 组件 `hardpointFacings`（5 参构造保留 = NONE）+ `withHardpointFacings`；`ShipDataCompiler` 传给 `Derived.core(..., facings)`。
- `derived/PerBearing`（360 舷角数组、best 取离正横最近、plus/max）、`derived/MountCoverage`（aiming mount 解析：horizSector/ deadZone / additionalAimSector / numBarrels / ammoList；facing 来自 SPI；`canFireAt` 对齐 Rust）。
- `Derived` fires 改 `FireSource` 模型（per mount fires）→ 空 coverage 时照旧 41 项；有 coverage 时补：
  FiresPerMinuteTotal / MainBattery / Secondary / SecondaryGroup；鱼雷 one-target 的 TorpedoesPerMinute(+booster/buff) / TorpedoDamagePerMinute(+booster/buff)。
- `TorpedoLayout` 加 per-launcher list + `tubesPerReloadByBearing`。
- Rust 的 aircraft-only fallback（`coverage.or_else(all aircraft → empty)`）同样实现（空 coverage → 只出 aircraft uniform）。
- 测试 **123 → 128**（新 `derived/BearingTest` 5 个）：PerBearing.best tie-break、canFireAt（traverse/deadZone/aimOffsets）、
  假 SPI 全 0 朝向 → Hindenburg 出 by-bearing 行、缺 facing / SPI 抛异常 → 回退 coverage=None、CompileOptions SPI 端到端（partial 输出）。
- 默认（无 SPI）全量编译保持 41/51；有 SPI 时最多 51/51。


### 10.8 P5：by-bearing 的 view spec + 台账更新（2026-12-23，未提交）

- `ViewBuilder.derivedSpec` 补上最后 10 个 by-bearing 派生：FiresPerMinuteTotal / MainBattery / Secondary / SecondaryGroup → fires/main dec1 fires/min；
  one-target 的 TorpedoesPerMinute(+booster/buff) → torpedoes/derived dec1；TorpedoDamagePerMinute(+booster/buff) → torpedoes/derived dec0 hp/min。
  至此 51 个 DerivedStat 全部有 view 规格（default null 仅兜底）。
- `FormulaLedger`：AA_DAMAGE / AA_RANGE 从 "P5 未搬" 占位改为实际公式 + 引用；AA_DAMAGE modifiers 列表加 AABubbleDamage / AAExtraBubbles
  （AAAuraDamageAbsolute 不在 MODIFIER_SETTINGS，stock=1，只写进 summary；台账 distinct 60→66，ModifierCatalogTest 期望更新）。
- 刷新主代码里过期的 P5 注释（ConsumablesBuilder / Orchestrator / ViewBuilder / Derived / ShipStats / FormulaLedger）。
- 测试 **129**（新 `byBearingDerivedRowsReachTheView`：有 SPI → view 出现 derived.FiresPerMinuteTotal / .HE 等；无 SPI → 不出）。
- 05 契约 §6.2 把 “P5 待实现（42）” 改为已实现 + SPI 备注。


### 10.9 简单预览界面（preview/）+ 可用版（2026-12-23）

范围调整（用户）：**WowsToolsModule / 旧前端 wows-replays-web 不再管**；本项目交付「可用的解析数据 + 简单本地 web 查看页」。
special abilities、机组/空袭/深弹明细 05 契约未定义 → 记为后续可选，不阻塞。

- 新目录 `preview/`（纯静态，无 npm/无构建）：
  - `index.html` / `app.js` / `style.css`：左栏 1246 船搜索+舰种/国家/等级筛选；右侧按船 6 个 tab —— view 行 / derived / stats rows / blueprint / modules·extras / raw JSON；
    链接指向 `out/ships/<id>.json`；`#ship=<id>&tab=view` 深链。
  - `serve.py`：仓库根目录 127.0.0.1 http.server（`python preview/serve.py` → http://127.0.0.1:8000/preview/）。
  - `compile.ps1` + `tools/CompileOut.java`：mvn compile → dependency classpath → 调 `ShipDataCompiler.compile` 写 `out/`（默认读 temp 的 15.10 GameParams）。
  - `README.md`：用法说明。`.gitignore` 加 `preview/tools/classes/`。
- 已生成 `out/`（1246 ships / 36,110,749 bytes / 1 warning / version gp-8b813205dfcf）；preview server 后台跑在 8000 端口。
- 用 DOM-stub 对 `app.js` 做过烟测：列表 1246 / 搜索过滤 / selectShip / 6 个 tab 都能渲染（view pane 23926 chars；derived 17 行等）。


### 10.10 preview 中文化（2026-12-23）

- 用户反馈界面英文 → 预览页全面中文化：UI 文案/表头/tab 中文；舰名、部件、消耗品名用 `preview/i18n/ids-zh_sg.json`（从 15.10 游戏 `lang.json` 的 zh_sg 抽 7464 个 IDS 键，缺 33 个回退原 key）；`preview/i18n.js` 提供 116 个 labelKey + 22 个 block titleKey + 舰种/国家/群组/单位的中文词表（preview 本地，不是正式 i18n 包）。
- 英文原值保留在 title 提示与原始 labelKey 小字；raw JSON tab 仍是原样。
- 用 DOM-stub 复测：列表中文（基林/驱逐舰/美国）、view 行 labelKey→中文、derived/stats 中文名、搜索“基林”命中 3 艘。


### 10.11 P5 收尾：机组 / 空袭 / 深弹明细 + 特殊能力（2026-12-23，未提交）

- 新包 `aircraft.AircraftDetails` → `ShipVo.aircraft`：squadrons（4 机队槽全部 upgrade，planes 含 ordnance）/ airStrikes（hull airSupport）/ depthCharges（hull depthCharges：maxPacks/reloadTime/numShots + HP_*）。
- 新包 `special.SpecialAbilitiesBuilder` → `ShipVo.specialAbilities`：combatInstructions（RageMode：name/titleKey/automatic/duration/preparation/decay/modifiers/triggers）与 alternativeFireMode（SwitchableModeArtilleryModule：shotsCount/burstReloadTime/fullReloadTime/modifiers/secondaryAmmo）。
- 覆盖：RageMode 51 船、Switchable 36 船、airSupport 624 船、depthCharges 321 船。
- `ShipVo` 顶部字段追加 `aircraft`、`specialAbilities`（null 省略）；ShipVoAssembler 装配；05 §3.7 契约。
- 测试：+5（AircraftDetailsTest 2、SpecialAbilitiesTest 3）→ **134 tests 全绿**；测试里直接 new ShipVo 的地方补了两个 null 参数。
- preview 新增 2 个 tab：**机组 / 空袭 / 深弹**、**特殊能力**；i18n ids 重抽（7520 键，含 RageMode titleKey → 「穿甲弹幕」）；DOM-stub 烟测通过（Bogue 5 组机队、PVSD010 战斗指令、PJSD111 备选模式、PWSD907 深弹）。
- out/ 重编译：36,945,124 bytes（+~1MB）。


### 10.12 P5 收尾（二）：全量 Rust 对拍 + 3 个真 bug 修复 + priority sector + ContractCheck（2026-12-23）

**全量对拍**（`derived/P5DerivedGoldenTest`，137 tests）
- 重建 `temp/wt-min`（wows-core/wowsunpack/wows-ship-stats 最小 workspace；pickled 降 alpha9；rust-version 降 1.94）→ `golden-gen` 对 1246 船跑 Rust `Derivation::rows()`（coverage=None）→ 40650 行 + 1131 船 `anti_air().priority_sector`。
- 金样本 `src/test/resources/golden/p5-derived.json.gz`（160 KB）；测试用 `ShipDataCompiler.compile` 真产物逐行比，**40650/40650 行 + 1131/1131 船全等**（1e-4）。

**首跑抓到的 3 个真 bug（已修）**
1. **component_on_hull**：derived 侧（AA 组件、aimingMounts、TorpedoLayout）要用 `hull 认领的那个组件`，不是升级列表第一个。原实现：AA 把升级列表里所有 artillery 组件都加进去（PJSD708 等 12 船 AA 虚高）；TorpedoLayout 取 get(0)（PASC024 用错 B1_Torpedoes → 鱼雷速率错）；MountCoverage 同。新增 `ttx.ComponentResolution`（componentOnHull / hullComponent），改 AntiAirDefense / TorpedoLayout / MountCoverage / SpecialAbilitiesBuilder.alternativeFire。
2. **机队 moduleUpgrade 标记**：AircraftFires.sources 的机队 Source 恒为 moduleUpgrade=false → TotalAllMounts 把升级机队算进 best（19 船虚高，如 PASA915 65.988 vs 55.948）。`!up.stock()` → moduleUpgrade=true。
3. **多 prev=='' 候选的 stock 选择**：Rust pickled::Dict = BTreeMap，stock_selection 取字典序首个；Java 按 pickle 顺序（PXSB027 选了 PXUH052 而 Rust 选 PXUH047 → 副炮 128mm vs 460mm，fires/FireDamage 全错）。ShipMapper 改为按 key 排序后再取 prev=='' 首个（仅影响 PXSB027 等 4 船）。

**priority sector**（`ShipVo.prioritySector`，1131/1246 船）
- `AntiAirDefense.prioritySector(ship, sel, mods)`：components 第一个带 phases 的组件，且要有 ≥1 aura（Rust anti_air 的 auras.is_empty() → None）。
- `{instantDamage, strength, duration, cooldown}`；ShipVoAssembler 装配；preview 新 tab「防空扇区」。
- 对拍：1131/1131 全等（PXSC007 有 phases 无 aura：Rust 无 → 修 gate 后一致）。

**ContractCheck 扩展**
- 新字段 `aircraft` / `specialAbilities` 数值有限、字符串不得 @、结构非空（squadron slot/upgrade 非空、airStrike planes/aircraft 数量一致、combatInstructions.titleKey 前綴、alt.shotsCount>0 等）。`checkDetailTree` 走 JsonNode 递归。
- `prioritySector` 同样校验（+ ContractCheckTest.prioritySectorMustBeFiniteAndNonNegative：NaN / 负值拒绝，cooldown 可空）→ 137 tests。

**其它**
- 测试构造 ShipVo 处补 prioritySector 参数；137 tests 全绿。
- `out/` 重编译（含 prioritySector）；preview tab 共 9 个：view / 派生 / 统计行 / 机组·空袭·深弹 / 特殊能力 / 防空扇区 / 蓝图 / 模块·扩展 / 原始 JSON。
- SPI by-bearing 真实 facings 仍 TODO（不计入本次）。


### 10.13 P5 收尾（三）：全量 ShipStats / consumables / aircraft / specialAbilities 结构对拍（2026-12-23）

**golden-gen 扩展（temp/wt-min，scratch）**
- `stats`：1246 船完整 `ShipStats` 的 serde 输出（4.34 MB → gz 244 KB）。
- `aircraft`（`ShipTtxComponents.squadrons / air_supports / depth_charges`）+ `planes`（399 架：`Aircraft` getters + `Projectile` accessors）+ `specialAbilities`（`combat_instructions` 48 船、`alternative_fire` 36 船）→ p5-details.json.gz（50 KB）。
- 新金样本：`p5-stats.json.gz`、`p5-details.json.gz`；`p5-derived.json.gz` 由完整 dump 重新切出（内容不变）。

**新测试（+4 → 141 tests）**
- `ttx/P5FullStatsGoldenTest`（2）：全量 1246 船 ShipStats 逐字段（除 consumables 子树；键集合 + 1e-4）+ 全量 1246 船所有 consumable 卡（复用 8 船断言）。
- `aircraft/P5DetailsGoldenTest`（2）：全量 aircraft 结构 + 399 架飞机明细 + CI/alt 结构。
- 全量对拍命中 100%：stats 1246/1246（除 3 船 armor 例外）、consumables 全卡、aircraft 1246、planes 399、CI 48、alt 36。

**首跑发现 2 处偏差（已修）**
1. **Combat Instructions fallback**：Java 之前 hull 的 specials 为空时还会「扫所有 ship.components() 找 RageMode」→ 3 艘多 stock 候选船（PXSD027 / PXSC027 / PXSB027）在 stock hull 无 specials 时也出了 CI。Rust 只认选中 hull 的 `components.specials[0]`（read_first_string）。去掉 fallback、只取 first → 48 船一致（之前 51）。
2. **armor 的 artillery mount 装甲来源**：Rust `artillery_armor_maps` 用 hull 配置的 mounts —— hull option 的 `components.artillery[0]` 里带 `model` 的 HP_* 挂载点的 `armor`（与 artillery 卡是否解析成功无关）。Java 之前只用「解析成功的 gun.armor()」→ PXSB015_Crab_Battleship（artillery 卡为 null，但 mount 装甲仍在）少 25mm（50→25）。`Orchestrator` 改 `hullArtilleryArmorMaps(ship, hull)`；`ComponentsFactory.armorMap` 提为包内可见。
   - A/B：改后 1246 船 armor 全部与 Rust 一致，除下述 3 船例外。

**已知偏差（3 艘测试船，测试排除 armor 子树，保留 Java 值）**
- PXSA001_Invisible_Air_Enemy_1 / PXSA002_Invisible_Air_Ally_1 / PXSX033_Dyck：hull detection=0 且无 mounts → Rust `hull_upgrades` 为空 → `vehicle.armor()` 回退到不存在的 "A_Hull" → armor=null；Java 用选中 hull 的 armor 表（全 0 → 默认 6/6）。按「选中 hull 的装甲」语义保留 Java 的 6/6。


### 10.14 Defensive AA Fire（barrage）结论：15.10 无数据，不建模（2026-12-23）

- 探查 1246 船 `ShipAbilities` 的 4470 条 ability 引用：`consumableType=airDefenseDisp`（Defensive AA Fire）**0 条**。相关 ability 参数存在（PCY025_AirDefenseDispSuper / PCY011_AirDefenseDispPremium 等）但无船挂载。
- → wows-query 的 `defensive_aa_fire(ship)` 在 15.10 对所有船都是空，`with_barrage` 分支不会触发；「开防空弹幕」的 AA 数值无从对拍。
- Java `AntiAirDefense.defense(..., DefensiveAaFire)` 的 barrage 数学（areaDamage / bubble 乘数、enableBarrage 门）已在，仅 barrage≠null 时生效；stock 产物不输出 barrage 字段（无数据）。
- 新增 `GoldenSamplesTest.noShipCarriesDefensiveAaFireIn1510` 锁定（0 艘）→ **142 tests**。未来版本若挂上会失败提醒，再补。


### 10.15 补「带 modifier 的完整卡」golden（P3 缺口，2026-12-23；2026-12-25 已删，见 §10.19）

**版本政策（重点，用户明确）**：本项目**不考虑版本兼容性 —— 只向前兼容，不向后兼容**。已写入 05 §9（总则）、docs README D12、09 顶部；golden 一律绑定 15.10 快照，换版本重生成覆盖。

**build golden**（`ttx/P5BuildGoldenTest`，+1 → **145 tests**）
- golden-gen：用 wows-ship-stats `Build { skills, modernizations, triggers: Unmet, health: None }`.effects() → EffectModifiers → `stats()` + `Derivation`（modifiers=bundle, mergesFireZones）→ 每场景 {ship, modernizations, skills, mergesFireZones, stats, derived}。
  - skills 用 wows-query 的 `standard_skills`（按指针去重取最多那张表）；modernizations 的 modifiers 来自 `param.modernization().modifiers()`；version = `Version::base(15,10,0)`。
  - 新资源 `p5-builds.json.gz`（5 KB，8 场景）。
- 场景（真实 GameParams key）：gearing-pcm013 / gearing-defensehp / hindenburg-defensehp / gearing-mixed / **gearing-dd-build**（3 modernization + 10 DD 技能）/ **midway-cv-build** / **yamato-bb-build** / **balao-sub-build**。
- 对拍：`BuildEffects.resolve` → `Orchestrator.shipStats(…, fx.bundle(), tier, index)` → `Derived.core(…, fx.bundle(), ranges, index, fx.mergesFireZones(), null)`；
  整张 ShipStats 逐字段（除 consumables 子树）+ **consumable 卡**（modifier 折叠后）+ derived 全行 == Rust；unknownModifiers / activeConditions 需空。
- 首次运行即全绿（无新 bug）。覆盖 modernization/skill 的 mul/add 折叠（含 per-species、多来源同名 mul）作用到全卡 & derived & consumables。
- 仍未 golden：**信号旗**（Rust Build 没有 signals 模型）、talents、条件触发 / 血量插值（P3 占位）—— 仍靠 P3 手算锚点。

---

## 11. 收尾状态（2026-12-23，以本节为准）

- **阶段**：P0–P5 ✅；P6 ⬜ 未开始（已 re-scope，不做）。
- **测试**：**145 单测全绿 / 24 个测试类**（2026-12-25 移出 build 计算层后：删 BuildEffectsTest 14 / SkillTraitsTest 4 / P5BuildGoldenTest 1，OptionExtractorTest +1）；`out/` 已按 15.10 重编译（1246 船，36.9 MB）。
- **版本政策**：**只向前兼容，不考虑向后兼容**（05 §9、docs README D12、根 README）。
- **提交**：P5 全部已提交（§11.3）；`docs/` / `out/` / `temp/` 按 .gitignore 不入库。

### 11.1 golden（全部 15.10 快照；1e-4 相对容差）

| golden | 内容 | 对拍测试 |
|---|---|---|
| `golden/<ship>.json` ×8 | P2 8 船 ShipStats + derived core 9 + P5 consumables | `GoldenSamplesTest` 8 |
| `golden/p5-derived.json.gz`（158 KB gz） | 1246 船 × 40650 行 derived + 1131 船 prioritySector | `P5DerivedGoldenTest` 2 |
| `golden/p5-stats.json.gz`（244 KB gz） | 1246 船完整 ShipStats；1246 船全部 consumable 卡 | `P5FullStatsGoldenTest` 2 |
| `golden/p5-details.json.gz`（50 KB gz） | aircraft 结构 1246 船 + 399 架飞机明细 + CI 48 / alt 36 | `P5DetailsGoldenTest` 2 |
| ~~`golden/p5-builds.json.gz`~~ | **2026-12-25 已删**：build 计算层移出 shipdata（`P5BuildGoldenTest` 一并删） | — |

### 11.2 已知偏差 / 例外（全部有文档）

- **3 艘测试船 armor**（PXSA001 / PXSA002 / PXSX033_Dyck）：Rust `vehicle.armor()`=None（hull detection=0 且无 mounts → `hull_upgrades` 空 → 回退不存在的 A_Hull），Java 用选中 hull 的 armor 表 → 默认 6/6；测试里排除 armor 子树（09 §10.13）。
- **主炮 / 鱼雷组件**：Rust 卡面取升级列表第一个组件，换船体后读错；Java 取选中船体挂的那个（§10.18）。stock 只影响 Phoenix 的鱼雷，全量 golden 按 `UpstreamFirstComponent` 的规则排除。
- **by-bearing 10 项**：`spi.HullHardpointFacings` 无实现者 → 默认 41/51；只有假 SPI 结构测试（**留 TODO**）。
- **信号旗 / talents / 条件触发 / 血量插值**：仍只有 P3 手算锚点（Rust `Build` 无 signals 模型）。
- **Defensive AA Fire**：15.10 无船挂载（`airDefenseDisp` 0 条）→ 不建模，测试锁定（09 §10.14）。

### 11.3 P5 提交（git log）

| commit | 内容 |
|---|---|
| `46d822a` | P5 主批：消耗品 / AA / 51 derived / 特殊能力 / 机组明细 / preview / SPI |
| `0b78084` | 全量 derived + prioritySector 对拍；修 component_on_hull / moduleUpgrade / 多 stock 候选 |
| `815fad0` | ContractCheck 补 prioritySector 校验 |
| `9ee505f` | 全量 ShipStats / consumables / aircraft / specialAbilities 对拍；修 CI fallback 与 armor mount |
| `8cee456` | Defensive AA Fire 无数据锁定 |
| `d4b336f` | 8 个 build 全卡 golden（带 modifier 的完整卡） |
| `65da881` | README 版本兼容政策 |
| `74ecfb4` | 替代射击替代弹药参数 + 特殊指令 tab |
| `5f33046` | 换船体读错主炮/鱼雷、三个技能不生效、展示层单位方向 |

> 2026-12-25 的变更（删计算层）见 §10.19。

### 11.4 仍 TODO

1. **SPI by-bearing 真实 facings**（用户：留 TODO，未来再说）—— 10 项 by-bearing + 真实数值对拍。
2. 信号旗 / talents / 条件触发的 golden（可选加深）。
3. P6（WowsToolsModule calc / 旧前端）—— 已 re-scope，不做。
4. preview 无真浏览器截图验证 / 无 CI（可选项）。


### 10.16 预览页界面按「船体 → 主炮 → 鱼雷 → 飞机 → 副炮 → 空袭 → 防空 → 声纳 → 消耗品」分组（2026-12-23）

- 用户要求：界面数据显示按 9 组重排（顺序固定）：**船体 · 主炮 · 鱼雷 · 飞机 · 副炮 · 空袭(含反潜空袭) · 防空 · 声纳 · 消耗品(含替代设计 / 战斗指令)**。
- 只改 preview（展示层）；数据契约 / view.sections / 145 tests 不变。
- preview 默认 tab 从 `view` 改为 `hull`；tab 栏 = 9 个分组 + 「数据源 / 原始 JSON」。
  - 分组内聚合：view 行（按 section 归属）+ 相关 derived 行（`derivedGroupOf`）+ 结构数据：
    - 船体：extras.hull + durability/mobility/underwaterMobility/armor/battery/visibility + Fire*/Flood*/BatteryRechargeTime
    - 主炮 / 鱼雷 / 副炮：对应 view section + derived（MainBattery* / Torpedo* / Secondary* + FiresPerMinuteTotalAllMounts / SecondaryAllMounts）
    - 飞机：aircraft.squadrons + 机队飞机起火派生；空袭：airStrikes（`*_ASW_*` 标「反潜空袭」）+ depthCharges（深弹）+ 空袭飞机起火派生
    - 防空：view.antiAir + Aa* + prioritySector
    - 声纳：检测类消耗品 sonar / hydrophone / rls / submarineLocator（detectionRadius、work/reload/charges）+ ConsumableDetectionRadius view 行 + 该类 ConsumableAllChargesTime
    - 消耗品：view.consumables + blueprint.consumables 全字段卡 + alternativeFireMode（替代设计）+ combatInstructions（战斗指令）+ 消耗品派生
  - 旧数据源视图（view 行 / 派生 / 统计行 / 机组·空袭·深弹 / 特殊能力 / 防空扇区 / 蓝图 / 模块·扩展 / 原始 JSON）收进「数据源 / 原始 JSON」tab。
- 新增 CSS `.datalinks` / `.dlink`；DOM-stub 烟测：9 船 × 9 组 + 9 个旧 tab 全渲染无错。


### 10.17 替代射击的替代弹药参数（ship 契约）+ 「特殊指令」独立 tab（2026-12-23）

**问题**：替代射击（SwitchableModeArtilleryModule）会改主炮参数（例 Victoria：AP 12000→9000、HE 5100→3825），但原输出只有 secondaryAmmo 的 name/limit，界面看不到替代弹的伤害/穿深等。

**数据（契约扩展）**
- `ShipVo.AlternativeAmmo` 从 `(name, limit)` → **`(name, limit, Shell shell)`**（Shell 同 blueprint.artillery.shells）。
- `SpecialAbilitiesBuilder.alternativeFire(ship, index)`：对 secondaryAmmoList 里每个替代弹名 → `index.byName` → `Projectile.of` → `ShellStatsFactory.shellStats(name, proj, ship.tier(), false, identity)` → `ShipStats.toVoShell`（改 public）。
- `SpecialAbilitiesBuilder.build(ship)` → `build(ship, index)`；ShipVoAssembler / 测试同步改。
- 实测：36 艘有替代射击，17 艘带 secondaryAmmo（共 35 条）全部解析出 Shell；Victoria 的 AP 9000 / HE 3825、口径 381、初速 850/880、HE 穿深 64、起火 24（标准 AP 12000 / HE 5100）。
- 测试：SpecialAbilitiesTest +2（Victoria 替代弹字段 + 36/17/35 全局覆盖）→ **145 tests**。

**界面（preview）**
- 新增独立 tab **「特殊指令」**（分组顺序最后，key=`special`）：替代射击（burst 参数 + 替代弹药表：类型/伤害/口径/初速/穿深/起火率/进水率/备弹，带「对比标准弹：伤害 12000 → 9000」列 + 标准弹折叠表）+ 作战指令（Combat Instructions）。
- 「消耗品」分组不再含替代射击/作战指令（只留 pointer 提示）；主炮分组在有替代射击时提示「→ 见特殊指令」。
- DOM-stub 烟测：Victoria 特殊指令 tab 显示 9000/3825 与对比列；PVSD010 显示作战指令；Gearing 显示「无特殊指令」。


### 10.18 换船体、三个技能和展示层的修正（2026-12-24）

| 问题 | 例子 | 修正 |
|---|---|---|
| 主炮 / 鱼雷卡面取升级列表第一个组件，换船体后读错 | Udaloy B 船体鱼雷 77 秒，应为 134 秒 | `ComponentsFactory.build(ship, selection)` 取选中船体挂的组件 |
| 同一问题影响 stock 卡 | Phoenix 鱼雷 66 秒 6 管，应为 44 秒 4 管 | 同上；其它船的 stock 卡不变 |
| 技能 `ConsumablesReload` 不起作用 | 雷达 120 秒，应为 111 秒 | `BuildEffects.spreadReloadFactor` 摊到 `<type>ReloadCoeff`，跳过 `excludedConsumables` |
| 防火专家不减起火点（`mergesFireZones` 恒 false） | 4 处，应为 3 处 | 所选技能带 `fireResistanceEnabled: true` 时为 true |
| 飞机起火率不算技能加成 | Langley 火箭弹 7%，应为 8% | `AircraftFires` 走 `WeaponTables.calculateBurnChance` |
| 展示层单位、精度、方向 | 烟雾半径 0.45 km 显示成 `0 m` | `ViewBuilder.specOf`；回血速度改为百分数（0.005 → 0.5，`%/s`） |

- **`view` 的值有变化**：`ConsumableRegenerationHpSpeed` 从比例变成百分数，单位 `%/s`；`stats` / `blueprint` 里仍是比例。
- 对拍（15.6 / 15.7 / 15.8）：把参考实现改成同样按船体取组件后，换模块的卡只剩两类差异：3 艘测试船的 armor，和装不上该船体的炮 / 鱼雷组合（游戏里选不出来）。带技能 / 升级件的卡除测试船 armor 外只剩 f32 / f64 舍入差：全部技能三个版本都比了，单个技能 / 升级件只比了 15.8，全部升级件只比了 15.6（参考实现在 15.7 / 15.8 不认识 `auxTorpBoosterReloadCoeff`，直接报错）。
- 装不上该船体的升级项仍退回列表第一个组件，行为没有变。
- 15.10 样本不在这台机器上，真实样本测试没有在 15.10 上重跑。


### 10.19 shipdata 只提供数据源：技能 / 插件加成计算移出（2026-12-25）

- **用户要求**：shipdata 关于技能和插件加成的「怎么计算」交给外部实现，**shipdata 仅提供数据源**。
- **删除（计算层）**：`build.Build` / `build.BuildEffects` / `build.EffectiveModifiers` 三个类；测试 `build/BuildEffectsTest`(14) / `build/SkillTraitsTest`(4) / `ttx/P5BuildGoldenTest`(1)；golden `p5-builds.json.gz`。
- **保留（数据源）**：`equipment.json`（skills / modernizations 的 modifiers）、`modifier-meta.json`（op/base 折叠规则 + 展示字段）、`signals.json` / `talents.json` / `commanders.json` / `skill-grid.json` / `tech-tree.json`；stock `ships/<id>.json` 不变（仍为 identity modifier 的 1246 船卡面）。
- **新增数据源字段 `equipment.skills[].traits`**（`EquipmentTable.SkillTraits(reloadExcludedConsumables, mergesFireZones)`）：
  - 原 `excludedConsumables` → `reloadExcludedConsumables`（`reloadFactor` 不作用的消耗品类型）；原 `fireResistanceEnabled` → `mergesFireZones`（防火专家：起火点减 1）。以前只在 `OptionExtractor.SkillTraits` 内部给 `BuildEffects` 用、不下发；现在写进数据源。
  - 15.10 仅 2 个技能带 traits：`ConsumablesReload` → `{"reloadExcludedConsumables":["crashCrew","regenCrew"]}`；`DefenceFireProbability` → `{"mergesFireZones":true}`；其余 80 个省略。
  - `OptionExtractor.Result.skillTraitsByKey` 删除（不再需要）；`OptionExtractorTest` +1（`skillTraitsExposeTheNonNumericControlFields`）→ **145 tests / 24 测试类**。
- **API**：`ttx.Orchestrator.shipStats(ship, selection, ModifierBundle, tier, index)`、`Derived.core(..., modifiers, ...)` 等「带 bundle 的引擎重载」保留（stock 仍用 identity）；**选项 → ModifierBundle 的折叠与「加成 → 卡面」的应用归外部实现**。`MiniGameParams` 去掉 BuildEffects 便捷方法。
- **文档**：04 文首加「计算移出」变更框（§5 类已删，折叠算法留作外部实现参考）；05 §5.2 补 `Skill.traits`；`shipdata-contract.d.ts` 补 `SkillTraits`；08 §0 / §3.1 / §3.2.3 标删；01–04/README 状态行去掉「8 build golden」、测试类 24。


### 10.20 文本字段改为原始 IDS key，不再加 `@` 前缀（2026-12-25）

- **用户要求**：前缀 `@` 不用管了，直接原始值。
- **`model.IdsKeys`** 全部方法去掉 `"@"` 前缀：`ship/unit/modernizationName/Desc/consumableName/Desc/skillName/NameAlt/Desc/DescAlt/commander/talent/exteriorName/Desc` → 返回 `IDS_...` 原值。
- **`OptionExtractor` 的 `Trigger.descKey`**：`triggerDescIds` 原样（若带 `@` 去掉）；缺省 `IDS_SKILL_TRIGGER_<TYPE>`（去 `@`）。
- **`ContractCheck.text()`**：不再要求 `@` 开头 → 要求非空且**不得**以 `@` 开头（原始 IDS key）；`plain()` / `checkDetailTree()` 仍禁止 `@` 前缀。
- **测试**：`FieldsAndIdsKeysTest` / `OptionExtractorTest` / `TechTreeTest` / `ShipDataCompilerTest` / `ContractSerializationTest` 期望去掉 `@`；`ContractCheckTest.nameMustCarryAtPrefix` → `nameIsRawIdsKeyAndAtPrefixIsRejected`（原始 key 通过，`@IDS_TEST` / 空白拒绝）。仍 **145 tests / 24 类**。
- **preview**：`consumableZhName` 改为无 `@` 时也查 `state.idNames[raw]`；`shipName` / `titleKey` 原逻辑对去 `@` 的 key 也成立；DOM-stub 抽检 PSSB719 / PVSD010 中文名正常。
- **`out/` 已重编译**：meta + ships 里 `@" 开头字符串 0 条（抽样 80 船）；ships-index name 例 `IDS_PRSS999`，equipment skill name 例 `IDS_SKILL_AA_DAMAGE_CONSTANT_BUBBLES`，trigger descKey 例 `IDS_SKILL_TRIGGER_ACTIVEAIRDEFENSE`。
- **文档**：05 §4 重写为「原始 IDS key」规则；02 §5 / 04 / 05 §3·§7 / 06 / 07 resolveText 示例 / 08 / docs README D4 / d.ts 注释同步。
