# 06 · 库 API 与文件 I/O

> 归属：`wows-replay-wg-shipdata` 的 `api/`（库门面）+ 可直接调用的引擎（`gameparams/`、`ttx/`、`derived/`）。
> 定位：**`wows-replay-wg-shipdata` 是供其它项目 / 服务按 Maven 依赖引入的 jar**（直接 import 类）；错误用异常类别和报告表达。另有一个很薄的命令行入口 `cli.ShipDataCli`，给 GitHub Action 和本机手动编译用（§7）。
> 状态：**P0–P5 ✅**（`api` 类型已冻结；解码 → 实体 → TTX → 派生；全量 `compile` 写出 `out/`；库 API E2E；P5 扩展卡面 + 全量 golden 对拍）。152 单测 / 26 类（08 §2）。
> 相关：[05-output-contract.md](./05-output-contract.md)（JSON 契约）· [10-our-design.md](./10-our-design.md)（取舍）· [09-progress-and-handoff.md](./09-progress-and-handoff.md)（进度）

---

## 0. 模块定位与接入

### 0.1 坐标、依赖与运行前提

| 项 | 值 |
|---|---|
| Maven 坐标 | `com.shinoaki.wowsreplay:wows-replay-wg-shipdata:1.0.0-SNAPSHOT`（继承父 pom 的 `project.version`） |
| JDK | Java 25（`<release>25</release>`） |
| 直接依赖 | `wows-replay-wg-core`（`JsonMapper` / Jackson 3）；另继承父 pom 的依赖声明 |
| 打包 | 普通 jar（无 shade；命令行入口见 §7） |
| 日志 | **无**（不依赖 SLF4J，不向 stdout / stderr 打印） |

```xml
<dependency>
  <groupId>com.shinoaki.wowsreplay</groupId>
  <artifactId>wows-replay-wg-shipdata</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

- **Jackson 3 在根 pom 里是 `provided`**：宿主需自己提供 `tools.jackson.core:jackson-databind` 3.2.1、`jackson-core`、`jackson-module-blackbird` 与 `com.fasterxml.jackson.core:jackson-annotations` 2.22（`wows-replay-wg-main` 对 Jackson 就是以 compile scope 显式引入的）。`JsonMapper` 与 `emit.*` 上的 `@JsonInclude` / `@JsonProperty` 依赖它；若宿主不用 Jackson 序列化，`ttx` / `derived` 的内存计算仍可直接用。
- 接入方式：仓库内 reactor，或先 `mvn install` 到本地仓库。**没有额外运行时资源文件**（skill-grid 布局等常量在代码里，见 05 §5.4）。
- 作为库用时，调用方在自己的进程 / 服务里 `new CompileOptions(...)` 调 `ShipDataCompiler.compile(...)`；失败通过 `ShipDataException.Kind` 与 `CompileReport` 表达。

### 0.2 两种用法

```text
调用方（Web 服务 / 其它 Java 项目）
 ├─ ① 全量编译： ShipDataCompiler.compile(new CompileOptions(file, out))  → out/ + CompileReport   [P4 ✅]
 └─ ② 内存计算： GameParamsFile → PickleReader → Root → Index → Ship → Orchestrator → Derived     [P1/P2 ✅]
                                      （按需取单船 ShipStats / DerivedRow，不写文件）
```

- ① 是「把 `GameParams.data` 编成 `out/` 产物」的库门面（已实现）。
- ② 是 P1/P2 已实现的引擎路径：宿主可把单船计算嵌进自己的服务。**不走 `ShipDataCompiler` 也不需要 `out/`**。
- 目录监听、定时、上传、HTTP 路由、鉴权、缓存、日志 —— 都归宿主；本库不提供也不替宿主决定。

### 0.3 包地图与稳定面

| 包 | 内容 | 稳定度 |
|---|---|---|
| `api` | `CompileOptions`、`CompileReport`、`ShipDataException`、`ShipDataCompiler` | **公开门面**（P0 冻结） |
| `ttx` | `Orchestrator`、`ComponentsFactory`、`ShipStats`、`Selection`、`ModifierBundle`、`Constants`… + `factories/` | **公开计算面**（P2 稳定） |
| `derived` | `Derived`、`DerivedRow`、`DerivedStat`、`DerivedUnit` | **公开计算面**（P2） |
| `emit` | `ShipVo`、`Manifest`、8 张表 record、`View`、共用值类型 | 契约类型（05） |
| `view` | `ViewFormat`（`ViewBuilder` 属 P4） | 契约词表 |
| `spi` | `HullHardpointFacings`、`HullGeometryQuery` | **SPI 扩展点**（P5；可选，其它项目实现） |
| `gameparams` / `pickle` / `model` | 解码、索引、实体模型（P1） | 低层；可调用，P4 前接口可能微调 |

- 需要单船结果：用 `ttx.Orchestrator` + `derived.Derived`；需要整份产物：用 `api.ShipDataCompiler`。
- `model.Ship` 的构造与 `GameParamsIndex` 的构建都是公开的（测试就在用）；宿主可以自行用 P1 的 `ShipMapper` 生成 `Ship` 再交给 `Orchestrator`。

---

## 1. `api` 包（P0 ✅ 类型；`compile` 属 P4 ✅）

### 1.1 `CompileOptions`

```java
public record CompileOptions(Path file, Path out, String version, List<String> only, boolean pretty,
                             HullHardpointFacings hardpointFacings) {
    public CompileOptions { only = only == null ? List.of() : List.copyOf(only);
        hardpointFacings = hardpointFacings == null ? HullHardpointFacings.NONE : hardpointFacings; }
    public CompileOptions(Path file, Path out, String version, List<String> only, boolean pretty) { /* = NONE */ }
    public CompileOptions(Path file, Path out) { this(file, out, null, List.of(), false); }
    public CompileOptions withHardpointFacings(HullHardpointFacings facings);
}
```

| 组件 | 类型 | 默认 / 取值 | 语义 |
|---|---|---|---|
| `file` | `Path` | 语义必填 | 待编译的 `GameParams.data`（`GameParams*.data` 均可；**按内容解码，不看文件名**） |
| `out` | `Path` | 语义必填 | 输出根目录（`out/`）；不存在由 P4 的 `compile` 创建 |
| `version` | `String` | `null` → `gp-<sha256 前 12 位>` | 版本标签（如 `15.10.0`）；写 `manifest.version`；能解析为 `x.y.z` 时也供技能键版本分支用（P3） |
| `only` | `List<String>` | `[]` = 全量 | 可选：只编译指定船（`shipId` 或 `index`）；非空 = 局部产物（§3.3） |
| `pretty` | `boolean` | `false` | `true` = 缩进 JSON（人读 / 调试）；`false` = 紧凑（默认，控体积） |

- **不变量**：`only` 永不为 null（compact constructor 拷贝为不可变列表）；记录本身**不做 I/O 校验**（不 stat、不建目录、不查危险路径）——校验发生在 `compile`，失败统一用 `ShipDataException`（§1.3）。
- **有意没有的字段**：`dryRun` / `dumpRaw` / `verbose` / `force` 等。库不往控制台打印，诊断通过 `CompileReport` 返回；不提供增量 / 缓存开关，P4 默认每次全量重编（结果幂等）。只要「内存算一算」，直接走 §2，不必构造 `CompileOptions`。
- 2 参构造 `new CompileOptions(file, out)` = 全量 + 紧凑 + 版本从 sha 派生。

### 1.1.1 SPI：`spi.HullHardpointFacings`（by-bearing 派生，P5）

10 个 by-bearing derived（`FiresPerMinuteTotal/MainBattery/Secondary/SecondaryGroup` + one-target 的
`TorpedoesPerMinute*` / `TorpedoDamagePerMinute*`）需要每个 `HP_*` hardpoint 的朝向（yaw）。
GameParams 没有这份数据（来自 wows-toolkit armor extract 的 `hull_models[].hardpoints[]`），
所以做成 SPI，由其它项目实现（例如读取 wows-data-mgr 的 armor 导出）：

```java
@FunctionalInterface
public interface HullHardpointFacings {
    HullHardpointFacings NONE = query -> Map.of();
    Map<String, Double> facings(HullGeometryQuery query);   // HP_* -> yaw 度（0=船头，右舷为正）
}
public record HullGeometryQuery(long shipId, String shipIndex, String shipName, String hullUpgrade) {}
```

```java
CompileOptions options = new CompileOptions(file, out).withHardpointFacings(myFacings);
ShipDataCompiler.compile(options);
// 或内存：Derived.core(ship, sel, stats, mods, ranges, index, mergesFireZones, facings)
```

- 不给 / `NONE` → 这些行不出（与 Rust `coverage: None` 一致；全量 41/51 个 DerivedStat）。
- 给了但任一 aiming mount 缺 facing → 整条 coverage 不可用（同 Rust `MountCoverage::new` → None）。
- SPI 抛异常按无数据处理（不缓存、可并发调用）。
- 本库不读 armor extract 文件、不解析其 rkyv：纯数据插件边界。

### 1.2 `CompileReport`

```java
public record CompileReport(String version, Manifest.Counts counts, List<String> warnings,
                            List<String> unknownModifiers, Map<String, Long> timings, long outputBytes) {}
```

| 组件 | 语义 |
|---|---|
| `version` | 本次实际使用的版本标签（缺省已解析成 `gp-<sha 12>`） |
| `counts` | 与 `manifest.counts` 同源同值（`entities` / `ships` / `shipFiles` / `metaTables` / `warnings`，见 05 §2） |
| `warnings` | 本次编译的**完整**告警列表（人读字符串）；`manifest.warnings` 是它的前 50 条摘要 |
| `unknownModifiers` | 未登记的 modifier 名（排序去重；与 `manifest.report.unknownModifiers` 同源） |
| `timings` | 阶段名 → 毫秒（`Map<String, Long>`）；建议键：`decode` / `index` / `ships` / `meta` / `write`，按执行顺序（`LinkedHashMap`） |
| `outputBytes` | 写出字节总数（`ships/` + `meta/` + `manifest.json`；不含 staging 开销） |

- `CompileReport` 是**返回值，不落盘**；完整审计（`unknownEntityTypes` / `stockFallbacks` / `missingComponents` / `unknownModifiers`）在 `manifest.report`（05 §2）。报告只带高频摘要，不重复整张审计表。
- 调用方用它做：日志 / 指标（`timings`、`outputBytes`）、把 `warnings` 抛给运维、把 `unknownModifiers` 报警、缓存 key（`version`）。
- 现状：`compile` 已实现并返回 `CompileReport`（字段由 `compile` 填充）。

### 1.3 `ShipDataException`（错误类别 `Kind`）

```java
public class ShipDataException extends Exception {
    public enum Kind { INPUT, COMPILE, OUTPUT }
    public ShipDataException(Kind kind, String message) { … }
    public ShipDataException(Kind kind, String message, Throwable cause) { … }
    public Kind kind() { … }
}
```

| `Kind` | 触发（P4 约定） | 调用方处置 |
|---|---|---|
| `INPUT` | `file` 为 null / 不存在 / 不是普通文件 / 空 / 反转或 inflate 失败 / pickle 非法 / 顶层不支持 / 实体非 dict / 基础字典为空；`GameParamsFormatException`、`PickleException` 都包装成 `INPUT` | 报参数 / 数据源错（HTTP 4xx、任务失败）；可让用户换文件 |
| `COMPILE` | 契约自检失败、枚举越界、引用断裂、必须的数据关系不满足 | 视为 bug / 数据不兼容；打日志、报警；不要重试同一输入 |
| `OUTPUT` | `out` 创建失败 / 写入失败 / rename 失败 / 磁盘或权限错误 / staging 冲突 | 运维类错误（磁盘 / 权限）；可重试或换目录 |

- **库的失败分类只有 `Kind`（`INPUT` / `COMPILE` / `OUTPUT`），没有进程退出码概念**：调用方按 `kind()` 决定自己的行为（HTTP 状态、告警、重试）。
- 约定：`compile` 把**可预期失败**都转成 `ShipDataException`（带 `cause`）；不吞未预期 `RuntimeException`（那是 bug，应暴露）。`message` 是人读文本，不应作为结构化数据解析。
- 现状：`compile` 按上表把可预期失败转成 `ShipDataException(Kind.INPUT/COMPILE/OUTPUT)`。
- 低层入口（§2）不包装异常：`GameParamsFile.read` / `GameParamsRoot.baseDict` / `GameParamsIndex.build` 抛受检 `GameParamsFormatException`；`GameParamsPickleReader` 抛 `PickleException`（带 offset / opcode）。

### 1.4 `ShipDataCompiler`

```java
public final class ShipDataCompiler {
    private ShipDataCompiler() {}
    public static CompileReport compile(CompileOptions options) throws ShipDataException;
}
```

- **唯一编译门面**；静态、无状态、无实例、阻塞调用；不持有全局缓存 / 连接池，不创建线程，不打印。
- 线程：`compile` 可在任意线程调用；**同一 `out` 目录不支持并发 `compile`**（由调用方串行化）；不同 `out` 可并行。`GameParamsIndex` 一旦构建即只读，可跨线程共享。
- 当前实现：P4 已落地 —— 完整编译管线（解码 → 建船 → ShipStats/Derived → view → 契约自检 → staging 原子写 → manifest），行为见 §3 / 09 §11。
- P4 已补的内部类：`view/ViewBuilder`、`compile/ShipVoAssembler`、`compile/ContractCheck`、staging 原子替换、manifest 组装。**它们不是公共 API 的承诺**。

---

## 2. 内存计算入口（P1 / P2 已实现 ✅）

### 2.1 从 `GameParams.data` 到单船 `ShipStats` / `DerivedRow`

```java
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.*;
import com.shinoaki.wowsreplay.shipdata.model.*;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.*;

List<String> warnings = new ArrayList<>();
GameParamsFile.Content content = GameParamsFile.read(file);         // 字节反转 + zlib
var decoded = GameParamsPickleReader.read(content.pickle());         // protocol / opcode / memo 统计
GameParamsIndex index = GameParamsIndex.build(
        GameParamsRoot.baseDict(decoded.value()), warnings);         // 24,496 实体

Ship ship = ShipMapper.toShip(index.byName("PZSC719_Tianjin"), index, new Fields(warnings));
ShipStats stats = Orchestrator.shipStats(ship, index);               // stock 卡
ShipVo.Blueprint blueprint = stats.toBlueprint();                   // 契约形态（05 §3.1）

List<DerivedRow> rows = Derived.core(ship, Selection.stock(ship), stats,
        ModifierBundle.identity());                                  // 核心 9 项
List<ShipVo.DerivedRow> derivedVo = rows.stream().map(DerivedRow::toShipVo).toList();
```

- 上例的 `GameParamsFile.read` / `GameParamsRoot.baseDict` / `GameParamsIndex.build` 会抛受检 `GameParamsFormatException`，`GameParamsPickleReader.read` 会抛 `PickleException`；调用方自行捕获，或在 `compile` 里包装为 `ShipDataException(Kind.INPUT)`。
- **告警**：把可变的 `List<String>` 传给 `GameParamsIndex.build`、`new Fields(warnings)`；`ComponentsFactory.build(ship, warnings)` 还有带 warnings 的重载。这些字符串就是 `compile` 最终放进 `CompileReport.warnings` / `manifest.warnings` 的告警。
- `decoded.protocol()` / `globals()` / `maxMemoIndex()` / `opcodeCounts()` 可用于审计（`manifest.source.pickleProtocol` 等）。

### 2.2 稳定入口一览

| 入口 | 签名（要点） | 用途 / 状态 |
|---|---|---|
| `ttx.ComponentsFactory.build` | `Components build(Ship)` / `build(Ship, List<String> warnings)` | 从 `Ship` 按需构建组件快照（P2 ✅） |
| `ttx.Orchestrator.shipStats` | `(Ship, GameParamsIndex)` | stock 卡（`Selection.stock` + `ModifierBundle.identity()`）；别名 `stock(...)` |
| 同上 | `(Ship, Selection, ModifierBundle, GameParamsIndex)` / `(…, int level, …)` | 带选择 / 修正的整卡（`level` 缺省 = `ship.tier()`） |
| `ttx.Orchestrator.artilleryDispersion` | `(Ship, Selection, ModifierBundle)` → `ArtilleryDispersion` | 主炮散布椭圆参数（`ellipseAt` / `atMaxRange`）；null = 无主炮 / 无曲线 |
| `ttx.Orchestrator.artillerySigma` | `(Ship, Selection, ModifierBundle)` → `Double` | σ |
| `derived.Derived.core` | `(Ship, Selection, ShipStats, ModifierBundle[, StockRanges])` → `List<DerivedRow>` | 核心 9 项；`rows(...)` 是别名；`StockRanges.fromStockCard(stats)` 供 AtStockRange 使用 |
| `ttx.ShipStats.toBlueprint` | `ShipVo.Blueprint` | 零单位翻译的字段拷贝（P2 ✅） |
| `derived.DerivedRow.toShipVo` | `ShipVo.DerivedRow` | `Count` → long、`unit` → wire（P2 ✅） |
| `ttx.Selection.stock` | `Selection` | 取 5 槽 baseline（`UpgradeSlot.baseline()`） |
| `ttx.ModifierBundle.identity` / `ofCoef` | `ModifierBundle` | stock 用 identity；单测可 `ofCoef(Map.of("GMSigmaCount", 1.5))`；本库不负责折叠 |

- **P2 的边界**：`ShipStats` 只有 9 个数值分区 + `fireControl`（恒 null）+ `consumables`（null）；derived 只有核心 9 项。其余 42 项、AA、consumables、特殊能力、`View` 都是 P5 / P4。
- `Orchestrator.shipStats` 每次 build 一次 `Components`，`Derived.core` 也 build 一次 —— 实测不需要缓存（10 §5）。无共享可变状态。
- `GameParamsIndex`、`Ship`、`ShipStats` 都是 record / 只读集合（构建后不再改）；跨线程共享 index 安全。

---

## 3. `ShipDataCompiler.compile` 的端到端流程（已实现）

### 3.1 端到端步骤

1. **校验**：`options != null`；`file` 存在且是普通文件（失败 `INPUT`）；`out` 归一化；`out` 不能是已存在的普通文件（`OUTPUT`）。建议拒绝文件系统根 / 盘符根 / 用户家目录（`OUTPUT`；最低限度防手滑，库内兜底，P4 定）。
2. **读 + 解码**（计时 `decode`）：`GameParamsFile.read` → `GameParamsPickleReader.read` → `GameParamsRoot.baseDict`；同时算 `sha256` / `bytes` / `modifiedAt` / `protocol`。`INPUT` 错误在此收敛。
3. **索引**（`index`）：`GameParamsIndex.build(baseDict, warnings)`；`typeCounts()` / `unmappedTypeCounts()` → `manifest.report.unknownEntityTypes`。
4. **选船**：全量 = `ParamType.SHIP` 的 `Param`，按 shipId 升序；`only` 非空 → 按 `shipId` 数字或 `index` 字符串过滤（未匹配的 selector 记 warning，不失败）。`ShipMapper.toShip(param, index, new Fields(warnings))`。
5. **逐船流式**（`ships`）：`Orchestrator.shipStats` → `Derived.core` → `ViewBuilder` → 组装 `ShipVo` → `ContractCheck.checkShip` → `OutputWriter.Stage.writeShip`（序列化写 staging）→ **丢弃该 `ShipVo`**（不再攒全量 `List<ShipVo>`）。单船缺失字段 → 告警 + null（省略字段）；单船代码级异常 → 失败（不跳过整船）。
6. **全局表**（`meta`）：P3 的 `equipment` / `signals` / `talents` / `commanders` / `skill-grid` / `tech-tree` / `modifier-meta` + P4 的 `ships-index`；只写已产出的表并在 `manifest.meta` 填路径。
7. **契约自检**（05 §7）—— 逐船 `checkShip`；全部写完后 `checkMeta(meta, shipIds, manifest, partial)`；失败 → `ShipDataException(Kind.COMPILE)`（staging 丢弃，旧产物不动）。
8. **写盘**（`OutputWriter.Stage`，§3.2）：`Stage.open` 建 staging → 逐船 `writeShip` → `writeMeta` → `commit`（切换 + 最后原子提交 `manifest.json`）。
9. **返回 `CompileReport`**（version / counts / warnings / unknownModifiers / timings / outputBytes）。

### 3.2 输出目录与原子写（staging → 切换 → manifest 提交）

```text
out/
├─ .staging-<pid>-<n>/            ← 本次全部写入（ships/、meta/）——不属契约
├─ .old-<pid>-<n>/               ← 上一版目录的临时备份
├─ manifest.json                  ← 旧的提交标记
├─ ships/   meta/
```

**成功路径**：

1. `Files.createDirectories(out)`；`OutputWriter.Stage.open(target)` 在 `out/` 下建唯一的 `.staging-<pid>-<n>/`（同盘，之后 rename 才原子）；**逐船** `writeShip` 把 `ships/*.json` 写进 staging（算完即写、不攒全量 ShipVo），再 `writeMeta` 写 `meta/*.json`，最后 `commit` 写**候选 `manifest.json`**（并算 `outputBytes`）。
2. **切换目录**（Windows 下不能把目录 rename 到已存在目录）：把旧 `out/ships` → `out/.old-<id>/ships`、旧 `out/meta` → `out/.old-<id>/meta`；再把 staging 的 `ships`、`meta` rename 进 `out/`。
3. **提交 manifest**：把 staging 的候选 manifest 写到 `out/manifest.json.tmp`，再 `Files.move(tmp, manifest.json, ATOMIC_MOVE, REPLACE_EXISTING)`（同盘）。**这一步是唯一的提交点**：之前读到的仍是旧 manifest，之后是新版本。
4. 清理 `.old-*` 与 `.staging-*`（含 staging 里的候选 manifest）。

**失败路径**：任意阶段抛错 → 不提交新 manifest → 把 old 目录移回、删 staging → 旧产物保持可读 → 抛 `ShipDataException`（`INPUT` / `COMPILE` / `OUTPUT`）。写盘失败（`OUTPUT`）也不得留下「半新半旧、但 manifest 仍指旧路径」的状态；回滚失败要在异常 message 里说明并保留 `.old-*` 供人工恢复。

**崩溃恢复（下次 `compile` 启动时）**：

- 残留 `.staging-*`：若 `out/manifest.json` 与 `staging/manifest.json` 已逐字节相同（提交已发生，只是清理没做完）→ 删 `.old-*` 与 `.staging-*` 收尾；否则 → 回滚（把 `.old` 的目录移回、删掉新目录、删 staging）。
- 残留 `.old-*` 但没有 staging：若 `out/ships` / `out/meta` 缺失 → 把 `.old` 移回；否则按 manifest 校验后清掉 `.old`。
- 拿不准就保留 `.old-*` 并在异常里说明（不静默删）；最坏重编。
- **约定：同一 `out` 不并发 `compile`**，否则启动清理可能误删别人的 staging。调用方自己串行化（例如单实例锁）。
- **读方**：以 `manifest.json` 为提交点；读到新 manifest 就整体重载（不是边换边逐文件读）。跨 `ships` / `meta` 的目录切换不是单个原子操作——**切换窗口内旧 manifest 可能短暂指向新目录**。读方应在检测到 manifest 变化后重新加载，并按 `source.sha256` / `version` 判定是否同一版本。

- `out/` 里只应有 `manifest.json` / `ships/` / `meta/`；不写日志、临时文件（staging / 备份为编译期内部，成功后必须消失）。
- staging 放在 `out/` 内：与目标同一文件系统，`rename` 才能原子 / 近原子。

### 3.3 `only`：局部产物

- `CompileOptions.only` 非空：只编译匹配 `shipId` 或 `index` 的船。**不覆盖正式产物**：写到 `<out>/.partial-<selector>/`（目录名由 selector 稳定生成）；manifest 里 `partial: true`、`partialOnly: [...]`。
- 完整产物中 `partial` / `partialOnly` 省略（05 §2）。
- 局部产物不能当完整产物发布；读方看到 `partial: true` 应拒绝把它当全量 `out/`。`only` 空 → 正常完整产物。
- `only` 只用于调试 / 抽样；调用方负责传入干净的 selector 列表。`only` 与正式产物的隔离是库的约定，不能靠调用方自觉。

### 3.4 幂等与确定性

- 同一输入字节 + 同一 `version` + 同一代码 → 产物**除 `manifest.compiledAt` 外字节级一致**。保障：record 字段顺序；ships 按 id 升序；`TtxStat` / `DerivedStat` 枚举顺序；meta 主键排序；`ComponentsFactory` 硬点字典序；JSON 不输出时间戳 / UUID / HashMap 迭代序。
- `compiledAt` 是唯一时间可变字段（`manifest.json` 内）；`timings` 只在 `CompileReport`，不落盘。
- **不做 up-to-date 跳过**：每次 `compile` 都全量重编（简单可预期；没有 `force` 字段，也不读旧 manifest 做隐式缓存）。想跳过由调用方以 `manifest.source.sha256` + `version` 自行判断。
- 建议 P4 的回归测试：同一输入编译两次 → 除 `compiledAt` 外 sha256 一致；`pretty` 只改缩进不改结构（`JsonMapper` 重新解析后逐字段相等）。
- **同一个 `out` 再编译 = 全新替换**（staging → 切换）；不追加、不保留上次的旧船文件（以新 manifest 的 counts 为准）。

### 3.5 错误、告警与诊断（库内不打印）

- **库内零日志**：没有 `System.out` / `System.err` / SLF4J 调用；不依赖日志框架。宿主拿到 `CompileReport` 或捕获 `ShipDataException` 后自行记录 / 打点。
- **告警通道**：`List<String> warnings` 从 `GameParamsIndex.build` → `new Fields(warnings)` → `ComponentsFactory.build(ship, warnings)` 一路收集；`GameParamsIndex.typeCounts()` / `unmappedTypeCounts()` 进 `manifest.report.unknownEntityTypes`；`unknownModifiers` 进 report 与 `manifest.report`。
  - 现行告警文本示例（P1）：`字段 'x' 类型不符：期望 …，实际 …`、`stockFallback: …`、`missingComponent: …`。
  - `manifest.warnings` 最多 50 条摘要；`manifest.counts.warnings` 与 `CompileReport.warnings` 是总数 / 全量。
- **不失败的事项**：缺字段（null → 省略）、缺组件（`missingComponent` 告警 + `missingComponents` 计数）、未知 modifier（`unknownModifiers`）、`only` 未匹配（warning）。它们是版本漂移的观测面，不是错误。
- **失败**：输入错误（`INPUT`）、契约 / 装配错误（`COMPILE`）、I/O 错误（`OUTPUT`）→ `ShipDataException`（§1.3）。
- 调用方建议：把 `kind` 映射到自己的响应 / 告警；把 `warnings` 的前若干条带进日志；把 `timings` / `outputBytes` 打点；不要解析 `message` 文本。

---

## 4. 性能与资源

### 4.1 实测（15.10 `GameParams.data`，本机 Java 25）

| 项 | 实测 | 来源 |
|---|---|---|
| 文件 | 17,424,739 B → 反转 + inflate 91,641,227 B；pickle 协议 2 | 09 §4 |
| 解码耗时 | inflate ≈ 0.36 s；pickle ≈ 2.0 s（`-Xmx6g`） | 09 §4 |
| 实体 / 船 | 24,496 实体 / 1,246 Ship | 09 §4 |
| decode + index | 1.75 s | 10 §5 |
| 1,246 船 shipMap | 0.12 s | 10 §5 |
| `ComponentsFactory.build` | 0.16 s | 10 §5 |
| `Orchestrator.shipStats` | 0.24 s | 10 §5 |
| stats + derived | 0.19 s（11,008 条 derived 行） | 10 §5 |
| P2 全量合计 | **约 2.3 s**（decode → index → stats → derived；不含 view / 写盘） | 10 §5 |
| 8 船 golden（含解码） | ~1.5 s | 10 §5 |

### 4.2 预算（目标）

| 阶段 | 目标 |
|---|---|
| 读文件 + reverse + inflate | ≤ 1.5 s |
| pickle 解码 | ≤ 8 s |
| 索引 / 建模 | ≤ 1 s |
| 全量 1,246 船（卡面 + 核心派生） | ≤ 30 s（验收上限 60 s） |
| `view` + 契约自检 + 写盘（P4 新增） | ≤ 5 s（写盘）；整体仍 ≤ 30 s |
| 峰值堆 | ≤ 2 GB（纯 `byte[]` 91 MB + memo 130 万条目 + 24,496 实体） |
| 产物体积 | ≤ 100 MB（紧凑 JSON；`ships/` + `meta/`） |

- P2 的实测只覆盖到 `derived`（未含 `view` / 写盘）；P4 完成后用 `CompileReport.timings` 补齐。
- 先单线程写通；若全量超预算再考虑按船并行（船间只共享只读 index，天然易并行）。**现在不需要 Components 缓存**：P2 实测余量很大，且无全局状态更干净（10 §5）。
- 内存：`GameParamsFile.Content` 同时持有 `fileBytes` 与 inflate 后的字节；`GameParamsPickleReader` 的 memo 最大下标 1,306,729；`GameParamsIndex` 保留 24,496 个 `Param`。**已实现**：索引建完立刻把 `content / decoded / base / rawBytes` 置 null 释放（实测 peak ~1.0–1.4GB、`-Xmx1g` 可跑，见 08 §5 内存）。服务端建议 `-Xmx2g` 起步。
- 调用姿势：`compile` 是阻塞的同步调用，放后台 / 工作线程，不要放在对延迟敏感的请求线程首屏路径。

---

## 5. 现状边界与交接

| 能力 | 状态 | 位置 |
|---|---|---|
| `api` record / 枚举 / 异常类（`CompileOptions` 等） | ✅ P0 | `api/` |
| `ShipDataCompiler.compile` | ✅ 已实现（解码 → 逐船 → meta → 自检 → 原子写） | `api/ShipDataCompiler.java` |
| 解码 / 索引 / 实体（`GameParamsFile` … `ShipMapper`） | ✅ P1 | `pickle/`、`gameparams/`、`model/` |
| 组件快照、TTX 核心、9 项核心 derived、`toBlueprint` / `toShipVo` | ✅ P2（26 个 P2 新测试；总 101 单测 / 15 类 / 8 船 golden） | `ttx/`、`derived/` |
| `ModifierCatalog` / `OptionExtractor` / `SkillGrid` / `TechTree`（数据源） | ✅ P3 | `build/` |
| `view` 生成、VO 装配、manifest、meta 写出、契约自检、原子写 | ✅ P4 | `view/ViewBuilder`、`compile/*` |
| 消耗品 / 其余 42 项 derived | ✅ P5 | `ttx/ConsumablesBuilder`、`derived/Derived` |
| 

- 库门面只有 `api` 包（`CompileOptions` / `CompileReport` / `ShipDataException` / `ShipDataCompiler`）；`cli.ShipDataCli` 只解析参数和打印，不含编译逻辑。
- P4 若要调整 `CompileOptions` 字段（例如加 `strict` / `force`），先改 record + 本文；不要把它做成隐式全局配置。

---

## 6. 测试与验收

**现状**：与 06 直接相关的有 `ContractSerializationTest`（4，序列化 / 枚举）、`GoldenSamplesTest`（`toBlueprint` 锚点、8 船对拍）、`DerivedCoreTest`（`toShipVo` 计数转换）；`build/*` 4 类覆盖 catalog 与选项 / 全局表（08 §3.1）；全库 152 单测 / 26 测试类。

**P4 验收（已由 `ShipDataCompilerTest` 10 条覆盖）**：

1. **端到端**：真实 15.10 文件 → `compile(new CompileOptions(file, out))` 返回 `CompileReport`：`counts.ships == 1246`、`shipFiles == 1246`；`manifest.json` 可读，`source.sha256` / `pickleProtocol` 正确；抽 `ships/3540956368.json` 结构完整（可被 `JsonMapper` 反序列化回 `ShipVo`）；`blueprint` 与 `Derived.core` 对拍 8 船 golden。
2. **失败不破坏旧产物**：先成功一次 → 用空 / 损坏 `file` 再 compile：抛 `ShipDataException(Kind.INPUT)`；旧 `manifest.json`、旧 `ships/` 内容不变；无 `.staging-*` / `.old-*` 残留。
3. **幂等**：同一输入第二次 compile，除 `manifest.compiledAt` 外产物哈希一致（逐文件 sha256）；顺序稳定。
4. **选项**：`file` 不存在 → `INPUT`；`out` 不存在 → 自动创建；`out` 是普通文件 → `OUTPUT`；`only` → 只出选中船到 `.partial-*`，`partial:true` / `partialOnly` 正确，正式 `out/` 不变。
5. **`pretty`**：仍可解析、结构 / 字段与紧凑模式一致。
6. **报告一致**：`report.counts == manifest.counts`；`warnings` 前缀；`timings` 键齐全、值为 ms；`outputBytes` 与落盘字节数一致。
7. **崩溃恢复**：人为留下 `.staging-*`、`.old-*` + 缺目录，下一次 compile 能恢复 / 清理并产出正确结果。
8. **契约自检负面用例**：坏文本（空 / 带 `@` 前缀）、坏 `format`、`NaN`、缺失 meta 引用 → `Kind.COMPILE`，manifest 不提交。
9. **并发**：不同 `out` 并行 compile 各自成功；同一 `out` 的并发行为 = 未定义（文档不承诺），由调用方串行化。

---

## 7. 命令行入口与自动发布

### 7.1 `cli.ShipDataCli`

```text
ShipDataCli --input <GameParams.data> --out <输出目录> [--version <版本号>] [--min-ships <N>] [--pretty]
```

退出码：0 成功；1 编译失败，或船数少于 `--min-ships`；2 参数不对。classpath 要带上 Jackson（父 pom 里是 `provided`）。

### 7.2 `.github/workflows/shipdata.yml`

| 触发 | 做什么 |
|---|---|
| 每 6 小时 | 查 `wowsinfo/data` 最新的正式版标签（五段纯数字，带 `PT` 的不要）；已经发过就结束 |
| `master` 上改了 core / shipdata | 跑测试 → 用最新正式版重编 → 覆盖同版本 Release 的文件 |
| 手动 | 同上，可指定版本号 |

Release 的标签是 `shipdata-<版本号>`，带三个文件：`shipdata.zip`（`manifest.json` + `ships/` + `meta/`，15.11 约 7 MB）、
`shipdata.zip.sha256`、`manifest.json`。最新一版的地址固定，消费方不用调 GitHub API：

```text
https://github.com/<仓库>/releases/latest/download/manifest.json
https://github.com/<仓库>/releases/latest/download/shipdata.zip
```

消费方先取 `manifest.json`，`version` 或 `compiledAt` 变了再下压缩包、核对 sha256、解压替换。覆盖发布时 `manifest.json` 最后上传，
看到它变了，压缩包一定已经是新的。

- 测试、契约自检、`--min-ships 1000` 任何一步失败都不会发布，旧的 Release 不动。
- 有没登记的加成只给警告，照常发布；到 `build.ModifierCatalog` 补登记。
- GitHub 会停掉 60 天没有提交的仓库的定时任务，到时在 Actions 页面点一下启用即可。
- 金样本固定在 15.10，测试前会下载那一版的 `GameParams.data`（工作流里写死了 sha256）。
- 真实数据测试类各自常驻一整份游戏数据，共用一个 JVM 时 4 GB 堆不够；工作流里一类一个 JVM（`-DforkCount=2 -DreuseForks=false`，每个 3 GB）。

---

## 附录：参考实现对照（非规范）

- 本主题的 **API 形状、`api` / `ttx` / `derived` 包划分、`CompileOptions` / `CompileReport` / `ShipDataException` 设计、`out/` 布局、staging 原子切换、幂等 / 错误模型** 都是本项目自己的设计；参考实现没有对应的 Java 库契约可抄。
- 唯一与参考实现相关的是**数值参考**：8 船 golden（`temp/golden-gen` 用 Rust 调 wowsunpack + wows-ship-stats 生成，见 05 附录 / 09 §6.2）用于回归；本库的 `blueprint` 对拍用它们。这只影响「数值是否对」，不影响「库怎么设计」。
- `wows-toolkit` 的模块 / 类名、文件行数只出现在 03 的公式出处注释与 05 的公式台账 `reference` 中，不是本文件的骨架。
- 15.10 实测数字（大小 / 耗时 / 实体数）来自本机样本（09 §4、10 §5）。
