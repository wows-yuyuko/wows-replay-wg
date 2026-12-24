# 10 · 我们自己的设计：与参考实现的差异和优化

> 2026-12-21 · P2 落地后补写，P3 完成后同步 · 前提：`wows-toolkit` 只是**参考实现**，不是规范（见 README「参考实现定位」）。
> 本文记录 Java 侧实际采用的模型/API/边界，以及与 Rust 参考实现的**有意差异**和可继续优化的方向。

## 0. 一句话

Java 侧按 `wows-replay-wg` 的需要自己设计：**依赖库优先（无 CLI） + 契约优先 + 按需组件快照 + 纯函数 factories + 可空 boxed 值**；
不搬 Rust 的 newtype 单位包装、provenance `Recorder` 泛型、parse-time 全量 `Vehicle.ttx_components` 图。

## 1. 设计原则

1. **契约优先**：`ttx.ShipStats` 的字段名、单位与 `emit.ShipVo.Blueprint` 一一对应；`ShipStats.toBlueprint()` 只做一次字段拷贝，
   不另设「内部单位 → 输出单位」翻译层。`DerivedStat` / `DerivedUnit` / `TtxStat` 的枚举顺序就是输出顺序。
2. **语义优先、结构自由**：客户端公式与常量（反编译脚本出处）必须对；类怎么拆、几个层、是否用 Optional、怎么传参按 Java 可读性定。
3. **缺省即 null**：`Double`/`Integer` 可空；`null` 就是「没有/不可算」，不造 0、`NaN` 或默认值；读字段出问题进 warnings。
4. **不背不需要的复杂度**：P2 的 stock 卡不需要 provenance 记录、不需要 newtype、不需要 `MountPoint` 的完整图、不需要 `EffectCoeff`。
5. **用测试守住数值**：8 船 golden（wows-toolkit 输出）逐字段 1e-4 相对 + 26 个 P2 手算/边界单测 + 48 个 P3 单测 + P4/P5 42 个（含全量 golden）；收尾共 145 / 24 类；有意偏离记录在本文。
6. **库优先，无 CLI**：本模块是 Maven 依赖 jar，给其他项目 import；**不提供命令行入口、不挂 `wows-replay-wg-main`**。对外入口是 `api.ShipDataCompiler`（编译产物）与 `ttx.Orchestrator` / `derived.Derived`（内存算单船）。

## 2. 与参考实现的逐项差异（Rust → Java）

| 主题 | wows-toolkit（Rust 参考） | wows-replay-wg（Java 实际） | 为什么 |
|---|---|---|---|
| 数值/单位表达 | `Seconds/Hp/Km/...` newtype + `Option<T>` | `double` + 可空 boxed `Double/Integer`；单位靠字段名/注释 | 少 1 层包装，Jackson 直接输出；`Option`→`null` |
| 卡面模型 | `model.rs` 的 `ShipStats` 是一棵 Option 树 | `ttx/ShipStats` 嵌套 record **按输出契约**定义 + `toBlueprint()` | 契约就是字段清单（05 §3.1），避免两套同形类型 |
| 组件快照 | parse 时把 `ShipTtxComponents` 挂到 `Vehicle` 上，配 `MountPoint`/`ArmorMap`/anti-air/aircraft 等全量结构 | `Ship` 只保留 P1 的 `ComponentUnit` 原始字段；`ComponentsFactory.build(ship)` **按需**构建 6 张快照表 | 解耦 P1/P2；P2 只存卡面用得到的字段；不建全量模型 |
| Gun 的附加数据 | `ArtilleryGunStats` 之外还有 `MountPoint.traverse()`、`mount_armor()` 等 | `Gun.hasTraverse`（由 `horizSector` 合法二元组判定）+ `Gun.armor` 直接折进 `Gun` | P2 只需「能否瞄准」「硬点装甲」两个事实，不引入 MountPoint 图 |
| Selection | `ShipUpgradeSelection`（5 个 Option<String>，stock 取 parse 时的 stock_selection） | `ttx.Selection` record + `Selection.stock(ship)`（取自 `UpgradeSlot.baseline()`） | 复用 P1 已有 5 槽模型，不再存一份 selection |
| Modifier 折叠 | `modifiers.rs` ~640 行：按 species 取 modifier 值、按 `MODIFIER_SETTINGS` 分类折叠 | `ttx.ModifierBundle`（3 张 Map：coef/bonus/cap，恒等 `identity()`）+ P3 `build/`：`ModifierCatalog`（565 名）、`OptionExtractor`（数据源）；（2026-12-25）`BuildEffects` 折叠已删、交外部实现 | 按 04 自行设计（不搬 Rust 的状态机）；P3 已实现并锁手算锚点 |
| Provenance | 每个 factory 泛型 `R: Recorder`，传 `sources`/`rec`，记录每一处 modifier 来源 | **完全不搬**；用 `FormulaLedger`（33 条：id/摘要/modifier/出处行号）做文档级追溯 | 运行期 provenance 是调试设施；P2 不需要。需要时以后再加 |
| Factories | 每分区一个 pub fn，带 `sources`/`rec`/`reload_coeff`/`spotter_range`/`fc_name` 等 | `ttx/factories/*`：按分区拆类，静态纯函数；入参 = 组件快照 + `level` + `GameParamsIndex` + `ModifierBundle` | 短签名、可直接单测；P2 不做 reload_coeff/spotter |
| 派生 | `wows-ship-stats` 51 项 + bearing/coverage 依赖 | `derived/Derived` 9 个核心（Barrels/Salvo/DPM/主炮 H+V 散布/Sigma/副炮 H+V 散布/TorpedoTubes）+ `DerivedRow` | 对齐 P2 目标；其余 42 项留 P5 |
| 公式台账 | 无（注释即台账） | `ttx/FormulaId` + `FormulaLedger`（19 条 P0 + 14 条 P2 新增，出处行号已补） | 05 §3.4 的契约；Java 引擎内部可查 |
| 缺字段 | `Option::None` 一路传播 | 可空 boxed 传播；`Fields` + warnings 列表；缺组件记 `missingComponent: ...` | 不抛异常、不中断整船 |
| 排序 | `pickled::Dict` 的遍历顺序（key 字典序）；`aiming_mounts` 再按 hardpoint 排序 | `ComponentsFactory` 直接把 HP_* 硬点按 key 字典序（`sortedEntries`）再建 guns | 不依赖 map 实现，结果确定 |
| 数值边界 | f32 | double（公式按 double 重算） | 与 golden 对拍 1e-4 相对足够；少做 f32 舍入模拟 |
| `ammo` / 备弹 | `ammo_kind`（可空） + `AmmoCount::{Finite,Infinite}` | `Shell.ammo`（ammoType，可空）；`maxAmmo=-1` 表示无限（05 契约） | 产品契约的 wire 形态，不搬 Rust 枚举 |

## 3. P2 / P3 落地后的实际结构

`wows-replay-wg-shipdata/src/main/java/com/shinoaki/wowsreplay/shipdata/`（86 个 main 源文件）：

```
ttx/            26 个：ShipStats、Components、ComponentsFactory、Selection、Orchestrator、Constants、
                 ModifierBundle、Projectile、ArmorMaterials、FormulaId、FormulaLedger、TtxStat、Unit、Direction
                 + factories/ 11 个（Durability/Mobility/Battery/UnderwaterMobility/Armor/Visibility/
                   Artillery/ShellStats/WeaponTables/Secondaries/Torpedoes）
derived/         5 个：Derived、DerivedRow、DerivedStat、DerivedUnit (+package-info)
api/             5 个：CompileOptions、CompileReport、ShipDataException(Kind)、ShipDataCompiler（**库入口，无 CLI**）
build/           7 个（6 类 + package-info）：ModifierOp、ModifierMeta、ModifierCatalog、OptionExtractor、
                 SkillGrid、TechTree（Build / BuildEffects / EffectiveModifiers 2026-12-25 已删，计算交外部）；资源 3 个（modifier-settings.json、
                 skill-grids.json、skill-grids.LICENSE.txt）
emit/ 16 个；model/ 10 个；gameparams/ 7 个；pickle/ 5 个；view/ 2 个（P0/P1/P2 既有）
```

测试：`src/test/java` 24 个测试类 / 145 个测试（2026-12-25 移除 build 计算层后；BuildEffectsTest / SkillTraitsTest / P5BuildGoldenTest 已删）；`src/test/resources/golden/` 8 船 JSON + `p5-derived/stats/details` 3 个 gz；`src/main/resources/.../build/` 3 个资源。

入口（P2 / P3 的稳定表面）：
- `ComponentsFactory.build(Ship)` → `Components`（含 `Hull/Engine/Gun/Artillery/Secondaries/TorpedoLauncher/FireControl`）
- `Orchestrator.shipStats(Ship, GameParamsIndex)` → stock 卡；`shipStats(Ship, Selection, ModifierBundle, int level, GameParamsIndex)` → 可带修正（bundle 折叠归外部实现）
- `Orchestrator.artilleryDispersion(Ship, Selection, ModifierBundle)` / `Orchestrator.artillerySigma(...)`
- `Derived.core(Ship, Selection, ShipStats, ModifierBundle[, StockRanges])` → `List<DerivedRow>`
- `OptionExtractor.extract(index[, catalog[, warnings]])` → `Result`（equipment / signals / talents / commanders + `unknownModifiers` + 4 张 key 查找表）
- `ModifierCatalog.standard()` / `meta(name)` / `toTable(names)` / `toTableAll()`
- ~~`Build.stock(ship)`；`BuildEffects.resolve(ship, build, index[, catalog])` → `bundle()` / `unknownModifiers()`~~ —— **2026-12-25 已删**（计算交外部；见 09 §10.19）
- `SkillGrid.table()` / `layoutFor(build)` / `skillTierBySpecies(...)`；`TechTree.build(index[, warnings])`
- `ShipStats.toBlueprint()` → `emit.ShipVo.Blueprint`
- `api.ShipDataCompiler.compile(CompileOptions)` → `CompileReport`（P4 实现；库入口，无 CLI）

**P3 实测（15.10，2026-12-21）**：`ModifierCatalog` 565 个 known 名；`OptionExtractor` 136 modernizations / 82 skills / 14 signals / 33 talents / 670 commanders、全量 `unknownModifiers` 17；`SkillGrid` 5 个布局（15.10 → 15.2.0）；`TechTree` 1246 ships / 66 (nation,species) / 14 nation + 1 warning；`BuildEffects` 锁 PCM013 / DefenseHp / 混合 build 锚点与 8 船 stock 恒等。详见 09 §8。

> 2026-12-21 晚：按用户「不需要 CLI，本模块是作依赖给其他项目引入的」——已删 `ShipDataMain`（main 模块不再依赖 shipdata）、`cli/` 改名 `api/`、删 `ExitCode`；文档 `06` 相应改为「库 API 与文件 I/O」。

## 4. 从参考实现借了什么、不借什么

- **借**：客户端公式语义与常量（及反编译脚本出处注释）、`Projectile` 字段读取、golden 输出（`temp/golden-gen` 直接调 wowsunpack `ship_stats_stock` + wows-ship-stats `Derivation`）、枚举名/概念名。
- **不借**：newtype、Option 类型树、`Recorder`/provenance、`MountPoint` 全量模型、`EffectCoeff`/`ReloadCoeffs`、51 项派生全量、`ModifiersApply` 的 species 折叠（P3 已按 04 自行设计实现）。

## 5. 优化：已做 / 候选

**已做**：
- `Components` 只保留卡面需要的字段，省掉 MountPoint/防空/飞机/特殊能力等全量结构。
- factories 全部纯函数、无状态的记录器；`FormulaLedger` 只在文档/测试里，运行时零成本。
- `toBlueprint()` 零翻译；`ShipStats` 直接就是 05 §3.1 的形状。
- `Constants.DispersionCurve.of(Gun)` / `DispersionEllipse` 统一散布椭圆；副炮、主炮共用。
- `Derived.core` 只 build 一次 `Components`。

**候选（不挡 P4，按需做）**：
- **Components 缓存——实测不需要**：`Orchestrator.shipStats` 与 `Derived.core` 各自 build 一次 `Components`，但 15.10 全量 1,246 船实测：`shipMap` 0.12s、`ComponentsFactory.build` 0.16s、`Orchestrator.shipStats` 0.24s、`stats+derived` 0.19s（另 decode+index 1.75s）——合计约 2.3s，远低于 30s 目标。先不加缓存（不加全局状态）；等 P4 真正 batch 再决定。
- **按需算分区**（P6 `calc`）：只重算被 selection 改到的分区；现在每次整卡重算（8 船 golden 总耗时 ~1.5s，含解码）。
- **全量性能基线（已测，15.10 本机）**：decode+index 1.75s；shipMap 1,246 船 0.12s；Components 0.16s；`Orchestrator.shipStats` 0.24s；`stats+derived` 0.19s（11,008 条 derived 行）→ 合计 ~2.3s；30s 目标余量很大。内存峰值未测（P4）。
- **f32 模拟**：目前 double；如某些边界需要与 f32 逐位一致，再在关键公式上局部对齐（目前 1e-4 相对容差已过）。

## 6. P3/P5 的判断标准（P3 ✅ 已按此落地）

1. **客户端语义/常量**（公式、阈值、出处行号、版本分支）→ 去 wows-toolkit 的注释里找出处，能确认就用；不确定就标「待核」不猜。
2. **结构/API/类型** → 我们说了算：按 Java 可读性 + 契约 + 性能选；不必和 Rust 同形。
3. **与 golden 不一致** → 先查客户端出处；若确认是参考实现怪癖或我们有意的设计差异，在 `08-testing-and-migration.md` 的差异登记表写明，不盲目对齐。
4. 新增公式 → 登记 `FormulaLedger`（id/summary/modifiers/reference），并补最小单测。