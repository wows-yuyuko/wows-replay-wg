# 08 · 验证与回归（当前实现）

> 状态：**P0–P5 ✅ 未开始**；**26 个测试类 / 152 个单测全绿**；8 船 golden + 1246 船全量 golden
> 配套：[03 TTX 引擎](./03-ttx-engine.md) · [04 modifier 数据源](./04-modifiers-and-effects.md) · [05 产物契约](./05-output-contract.md) · [09 进度与交接](./09-progress-and-handoff.md)
> 验证主线是 **Java 单测 + 金样本**；`wows-toolkit` 只是参考实现，对拍是回归手段，不是规范。

---

## 0. 当前验证状态

```bash
mvn -o -pl wows-replay-wg-shipdata -am test
# Tests run: 152, Failures: 0, Errors: 0, Skipped: 0
```

- 26 个测试类 / 152 个用例（见 §2 清单）；全套约 15s（含 `@BeforeAll` 解码 15.10 真实样本）。
- 真实样本：`temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data` → 24,496 实体 / 1,246 Ship；`ship map warnings: 0`。
- 样本不在时，相关测试用 `Assumptions.assumeTrue(...)` → **skip，不 fail**。看到 Skipped > 0 先补样本。
- 不需要真实样本的测试：`ttx/MountedComponentTest`、`view/ViewBuilderTest`（手写 `MiniGameParams`，任何机器都能跑）。
- `out/` 全量产物：15.11 为 1257 船，约 48MB（zip 约 7MB）；`preview/compile.ps1` 重编译。

---

## 1. 验证策略

1. **golden 对拍**：Rust 参考实现导出的全量 ShipStats / derived / aircraft / specialAbilities（1e-4 相对容差）。
2. **手算锚点**：`FactoriesTest` / `DerivedCoreTest` / `AircraftDetailsTest` / `SpecialAbilitiesTest` / `OptionExtractorTest` 等。
3. **契约自检**：`ContractCheck`（05 §7）在编译结束跑；失败 → 不写 manifest，抛 `ShipDataException(Kind.COMPILE)`。
4. **库 API E2E**：`ShipDataCompilerTest`（真实 15.10 全量编译 / 幂等 / only / 错误分类 / 崩溃恢复）。
5. **结构锚点**：`ContractSerializationTest`（字段名、null 省略、序列化形状）。

版本政策：**只向前兼容，不考虑向后兼容** —— golden 绑定 15.10 快照（05 §9）。

---


## 2. 测试清单（26 类 / 152）

| 测试类 | 数 | 覆盖 |
|---|---:|---|
| `gameparams/GameParamsFileTest` | 3 | 真实样本大小 / 魔数、缺失 / 空 / 非 zlib 拒绝、反转 + inflate 往返 |
| `gameparams/GameParamsRootTest` | 1 | 顶层 4 种形态 + 非法 |
| `gameparams/GameParamsRealDataTest` | 7 | 全量 24,496 实体 / 类型分布 / Ship 1,246；warnings 0；Tianjin 字段；航母空槽；Bogue；鱼雷 prev 链；全量映射 |
| `pickle/GameParamsPickleReaderTest` | 9 | 手工 pickle：dict / NEWOBJ+BUILD / TUPLE / MARK / APPEND / OBJ / REDUCE / proto4 / LONG1 / 未知 GLOBAL / opcode / 截断 |
| `model/FieldsAndIdsKeysTest` | 3 | Fields 读取与告警；RawParamMapper；IdsKeys 规则（原始 IDS key，无 @） |
| `emit/ContractSerializationTest` | 4 | isPaperShip 键名、null 省略、modifier-meta 带 schema、ShipVo / Manifest 序列化、枚举 81/51 |
| `ttx/ComponentsFactoryTest` | 6 | Gearing 组件快照、stock selection、floodProb、Tuple ammoList、armor、硬点；Tianjin / Bogue / Nagato / Balao |
| `ttx/FactoriesTest` | 10 | 六分区 factory 手算锚点；modifier 读取；散布；射程 cap；shell 伤害 / 穿深 / 起火 / 备弹；副炮；鱼雷；空分区；FormulaLedger 一致性 |
| `ttx/GoldenSamplesTest` | 8 | 8 船 golden：ShipStats 全字段、derived 核心 9 项、consumables、modifier 读取、mergesFireZones、结构锚点 |
| `ttx/MountedComponentTest` | 3 | 换船体后主炮 / 鱼雷取选中船体挂的组件（MiniGameParams，无真实样本） |
| `ttx/P5FullStatsGoldenTest` | 2 | 全量 1246 船 ShipStats + consumables == Rust golden |
| `derived/DerivedCoreTest` | 9 | Gearing 派生行序 / 手算值；modifier 缩放 σ / 散布；Bogue；Balao / Hindenburg；StockRanges；无主炮边界 |
| `derived/BearingTest` | 6 | by-bearing：360 舷角、tie 规则、假 SPI 注入、缺 facing → coverage null |
| `derived/P5DerivedGoldenTest` | 2 | 全量 1246 船：40650 行 derived + 1131 船 prioritySector == Rust golden |
| `aircraft/AircraftDetailsTest` | 2 | 机组 / 空袭 / 深弹手算锚点（Bogue / Tianjin / Smaland） |
| `aircraft/P5DetailsGoldenTest` | 2 | 1246 船结构 + 399 架飞机明细 + CI 48 船 / alt 36 船逐项对拍 |
| `special/SpecialAbilitiesTest` | 5 | Combat Instructions（PVSD010）/ alternative fire（PJSD111）/ 替代弹药 shell（Victoria）/ 36-17-35 覆盖 / 无特殊能力 |
| `build/ModifierCatalogTest` | 4 | 576 名、开关类、op/base、gap/cap、unknown/toTable 排序、63 代码名 + 64 ledger 名全可分类 |
| `build/OptionExtractorTest` | 19 | 15.10 计数与稳定排序、PCM013 字段、skills 去重 / points / triggers、signals、talents、commanders、parseModifiers 归一、unknown 0、isModApplicable、skills[].traits |
| `build/SkillGridTest` | 6 | 5 布局、6 舰种 4 行、minBuild 选择、跨舰种 tier 冲突、序列化形状 |
| `build/TechTreeTest` | 6 | 1246 / 66 / 14、Montana、多前任 / 缺失 next warning、cost、确定性、空 index |
| `compile/ContractCheckTest` | 8 | 合法样本通过；坏文本（空 / @ 前缀）、坏 format、NaN、重复 view / derived key、型号或弹药对不上 → Violation |
| `compile/VariantsRealDataTest` | 4 | 全部船的白板型号 == 白板卡面；大和的船体 / 主炮 / 弹道参数；`timeFactor` 不乘进初速；战斗机参数在 `airSupport` |
| `cli/ShipDataCliTest` | 2 | 参数错误与编译失败的退出码；坏输入不产出 manifest |
| `api/ShipDataCompilerTest` | 10 | 真实 15.10 全量编译 E2E、契约、幂等 / 确定性、only、错误分类、崩溃恢复 |
| `view/ViewBuilderTest` | 11 | view 行生成手算锚点（MiniGameParams，11 断言） |

**合计**：26 类 / **152** 个 `@Test`。

---

## 3. 金样本（全部 15.10 快照；1e-4 相对容差）

| golden | 内容 | 对拍测试 |
|---|---|---|
| `golden/<ship>.json` ×8 | 8 船 ShipStats + derived core 9 + P5 consumables | `GoldenSamplesTest` 8 |
| `golden/p5-derived.json.gz` | 1246 船 × 40650 行 derived + 1131 船 prioritySector | `P5DerivedGoldenTest` 2 |
| `golden/p5-stats.json.gz` | 1246 船完整 ShipStats；1246 船全部 consumable 卡 | `P5FullStatsGoldenTest` 2 |
| `golden/p5-details.json.gz` | aircraft 结构 1246 船 + 399 架飞机明细 + CI 48 / alt 36 | `P5DetailsGoldenTest` 2 |

8 船：`PASA002_Bogue_1942`、`PASB210_Louisiana`、`PASD013_Gearing_1945`、`PASS210_Balao`、`PGSC110_Hindenburg`、`PJSB010_Nagato_1944`、`PJSB018_Yamato_1944`、`PZSC719_Tianjin`。

**比较口径**（`GoldenSamplesTest`）：

- 参考实现 f32、Java double → 相对容差：`abs(a-b) <= 1e-4 * max(1, |a|, |b|)`。
- 只比模型数值，不比显示格式（`format` 舍入属 view 层）。
- 字段集合必须完全一致（不是「有值就比」）；数字统一 double 比；字符串 / 布尔精确。
- derived 的 key = `stat|qualifier|unit`；重复 key 直接失败。
- 对不上先按附录流程查语义，不放宽容差。

---

## 4. 契约自检（`compile.ContractCheck`，05 §7）

编译结束执行，失败 → 不写 manifest / 抛 `ShipDataException(Kind.COMPILE)`：

1. **文本**：已知文本字段路径（`name` / `description` / `nextShips[].name` / …）必须是非空字符串（原始 IDS key），**不得以 `@` 开头**；非文本字段（`key` / `icon` / 枚举 / `labelKey` / `titleKey`）不得以 `@` 开头。
2. **view**：行只含 `key/labelKey/labelArgs/value/format/unit/positive`；`format ∈ ViewFormat`；值与 format 类型相符；同 block key 唯一。
3. **枚举 / 有限值**：`rows.stat` ∈ TtxStat、`derived.stat` ∈ DerivedStat；无 NaN / Infinity。
4. **引用**：meta 中引用的 key 能在对应表找到（skill-grid cell → equipment.skills 等）。
5. **detail 树**：`aircraft` / `specialAbilities` / `prioritySector` 递归校验（数值有限、字符串不得以 @ 开头、结构非空）。
6. **meta**：`unknownModifiers` 不得遗漏；出现过的 modifier 名都在 `modifier-meta` 内。

---

## 5. 性能与预算

全量 1,246 船（15.10 / 本机 Java 25）：

| 阶段 | 实测 |
|---|---:|
| decode + index（24,496 实体 → GameParamsIndex） | 1.75s |
| shipMap 1,246 船 | 0.12s |
| ComponentsFactory.build 全量 | 0.16s |
| Orchestrator.shipStats 全量 | 0.24s |
| stats + derived 全量 | 0.19s |
| **合计** | ≈2.3s（不含 JSON 写出 / ViewBuilder / meta 表） |
| OptionExtractor.extract 全量 | ≈1.3s |
| 全套单测 | ≈15s |

- 未加缓存：`Orchestrator.shipStats` 与 `Derived.core` 各自 `ComponentsFactory.build` 一次（全量 0.16s），无全局可变状态。

**内存（全量 1246 船，Java 25 实测）**

- 峰值堆约 **1.0–1.3GB**（G1 used 采样；`-Xmx2g` 下 phase max：decode 951 → index 996 → ships 1236 → meta 1196 → write 1231MB）。
- 最小可用堆：**`-Xmx1g` 能跑完（≈7.5s，peak ≈1018MB）**；`-Xmx768m` 在 pickle 解码阶段 OOM。
- 阶段（live，`System.gc` 后）：读+解压 212MB → pickle 解码 934MB（原始对象树 ~700MB，最大头）→ index 989MB → 丢 content/decoded/base 后 424MB → allShips 445 → all ShipVo 659 → meta 629 → GC 475MB。
- **已做 ①**：`GameParamsIndex.build` 之后立刻释放 `content / decoded / base / rawBytes`（约 550MB live）。
- **已做 ② 逐船流式写**：不再把 1246 个 ShipVo 全攒着 → 校验 → 写盘；改为「算一艘 → `ContractCheck.checkShip` → `OutputWriter.Stage.writeShip`（序列化写 staging）→ 丢弃」。`ContractCheck` 拆成 `checkManifest` / `checkShip` / `checkMeta(meta, shipIds, …)`；`OutputWriter.Stage` 提供 `open / writeShip / writeMeta / commit / close`（`write(...)` 保留为便捷入口）。1g 下 phase max：decode 963 → index 1018 → ships 896 → meta 772 → write 808MB。
- **未做（可继续降峰值）**：**流式 pickle 解码**（顶层 `''` 字典逐条 → Param → index，不必物化 700MB 原始树；理论峰值 ~450–500MB）；`only` 分片多批跑；大堆兜底（建议 `-Xmx1g` 起步，留余量 1.5g）。
- **当前结论**：`-Xmx1g` 可跑完（peak ≈1018MB）；`-Xmx896m/768m` 在 pickle 解码阶段 OOM —— **峰值瓶颈仍在 pickle 解码**。

---

## 6. 已知偏差 / 例外

- **3 艘测试船 armor**（`PXSA001` / `PXSA002` / `PXSX033_Dyck`）：Rust 参考的 `vehicle.armor()` 为 None（hull detection=0 且无 mounts → 回退到不存在的 A_Hull）→ Java 用选中 hull 的 armor 表（默认 6/6），测试排除 armor 子树。
- **主炮 / 鱼雷组件**：Rust 参考取升级列表第一个组件（换船体后读错），Java 取选中船体挂的组件（`ComponentsFactory.build(ship, selection)`）→ 全量 golden 按 `UpstreamFirstComponent` 规则排除对应子树的比较。
- **by-bearing 10 项**：`spi.HullHardpointFacings` 无实现者 → 默认 41/51 项；只有假 SPI 结构测试（`BearingTest`）。**留 TODO**。
- **信号旗 / talents / 条件触发 / 血量插值**：只有手算锚点（`OptionExtractorTest` / `SpecialAbilitiesTest`），无 golden。
- **Defensive AA Fire**：15.10 无船挂载（`airDefenseDisp` 0 条）→ 不建模，`GoldenSamplesTest` 锁定 0 艘。

---

## 7. 遗留（SPI）

- **SPI by-bearing 真实 facings**（留 SPI，不做）：`spi.HullHardpointFacings` 无实现 → 10 项 by-bearing 派生缺失（默认 41/51 项）；只有 `BearingTest` 的假 SPI 结构测试。
