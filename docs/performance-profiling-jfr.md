# replay-dumper 性能剖析（JFR 热点分析）

> **范围**: 对 `wows-replay-wg-dumper` 的 `ReplayDumper.dump()`（含 minimap）做端到端 JFR 剖析，
> 定位 CPU 与分配热点，并给出根因与修复方案。
> **上游**: 本文是 `docs/performance-optimization.md` 的后续；那一篇是缓存与消耗品匹配的优化，
> 本文是 minimap 提取路径的方法级热点分析。
> **结论先行（当前）**: 初轮热点——`MinimapExtractor.Collector.onClockBoundary` 每帧从零重建
> `HashMap<Long,Float>` 的 O(边界数 × 总 shot 数) 二次方放大——**已修复**（134.7s → 41.4s/30 文件）。
> 当前热点集中在 minimap 浮点坐标的 `FloatToDecimal`（~23%）与 base64 字符串生成，
> 下一步优化方向为序列化侧浮点精度裁剪。

---

## 1. 测量对象与方法

### 1.1 数据

| 项 | 值 |
|---|---|
| replay 目录 | `D:\Games\World_of_Warships\replays` |
| 文件数 | 30 个 `.wowsreplay`（无子目录） |
| 回放版本 | `15.7.0.13015811` |
| 游戏数据 | `temp/wows-data/data-15.7.0.0.13015811` |
| 单文件大小 | 约 1.5–3.2 MB |

### 1.2 基准

JMH 1.37 / JDK 25，`wows-replay-wg-dumper` 的测试类 `ReplayDumperBenchmark`：

- `@BenchmarkMode(AverageTime)`，`@OutputTimeUnit(MILLISECONDS)`
- `@Warmup(iterations = 2, time = 5)`，`@Measurement(iterations = 1, time = 5)`，`@Fork(1)`
- 被测方法 `testParseReplay()`：循环 30 个文件，每个文件 `new ReplayDumper(List.of(fromFile(...)), options, cache).dump()`
- `Options(ZH_SG, minimap=true, compressLevel=6)` —— 即「完整解析 + 小地图逐帧提取 + Brotli 6 级压缩」的最重路径
- 游戏数据经 `GameDataCache.withMaxSize(5)` 跨文件复用

### 1.3 基准结果

修复前（初轮分析时）：

```
Benchmark                              Mode  Cnt       Score   Error  Units
ReplayDumperBenchmark.testParseReplay  avgt       134732.174          ms/op
```

- 一个 op = 30 文件，约 **134.7 s**，即 **≈ 4.5 s/回放**。

修复后（salvo 增量修复落地后复测，见 §7）：

```
Benchmark                              Mode  Cnt       Score   Error  Units
ReplayDumperBenchmark.testParseReplay  avgt       41415.624          ms/op
```

- 约 **41.4 s / 30 文件**，即 **≈ 1.38 s/回放**，**提速 ≈ 3.25×**。
- 暖机后稳定值；冷启动首文件因游戏数据加载 + JIT + Brotli 原生库 `loadLibrary` 额外多约 8–12 s。

### 1.4 JFR 采集方式

JMH 内置 `-prof jfr` 用 `jcmd <pid> JFR.start` 做 attach，在本环境失败（`VirtualMachineImpl.openProcess` 抛 `IOException`），
改为在 forked JVM 启动时原生开启：

```java
new OptionsBuilder()
    .include(ReplayDumperBenchmark.class.getSimpleName())
    .jvmArgsAppend("-XX:StartFlightRecording=settings=profile,dumponexit=true,filename=C:/.../temp/perf.jfr")
    .build();
```

分析命令（JDK 25 自带 `jfr` 工具）：

```bash
jfr view hot-methods <recording.jfr>          # 方法级 CPU 采样
jfr view allocation-by-site <recording.jfr>  # 分配压力
```

---

## 2. 热点结果

> 2.1 / 2.2 为**修复前基线**；当前代码（全部优化后）的热点见 [§2.3](#23-当前热点全部优化后)。

### 2.1 CPU 热点（方法采样，ExecutionSample，修复前）

| 方法 | 采样占比 |
|---|---|
| `java.util.HashMap.putVal` | 23.06% |
| `java.util.HashMap.compareComparables` | 8.02% |
| `java.util.HashMap.put` | 7.66% |
| `java.util.HashMap.resize` | 7.49% |
| `java.util.HashMap$TreeNode.treeify` | 6.55% |
| `java.util.HashMap$TreeNode.split` | 5.46% |
| `java.lang.Long.equals` | 5.18% |
| `java.util.HashMap$TreeNode.balanceInsertion` | 4.48% |
| **`MinimapExtractor$Collector.onClockBoundary`** | **3.68%** ← 唯一的应用层方法 |
| `java.util.HashMap$TreeNode.putTreeVal` | 2.80% |
| `tools.jackson.databind.ser.BeanPropertyWriter._serialize` | 2.77% |
| `sun.reflect...ParameterizedTypeImpl.getActualTypeArguments` | 1.75% |
| `jdk.internal.math.FloatToDecimal.toDecimal` | 1.50% |

**解读**: HashMap 相关（putVal/put/resize/treeify/split/balanceInsertion/putTreeVal/newNode/treeifyBin）
合计约 **59%**；`Long.equals` + `compareComparables` 约 **13%**（Long 键在红黑树中的比较）。
即约 **72% 的 CPU 花在一张或多张 `HashMap<Long,V>` 的「反复 put + 扩容 + 树化」上**。
Blowfish 解密只占 0.60%，`Parser.parseValue` 只有 0.15%——**解析本身不是瓶颈**。

### 2.2 分配热点（Allocation by Site，修复前）

| 分配点 | 占比 |
|---|---|
| `Long.valueOf` | 17.35% |
| `HashMap.newNode` | 13.74% |
| `HashMap.replacementTreeNode` | 11.69% ← 树化 |
| `Float.valueOf` | 9.07% |
| `HashMap.resize` | 8.86% |
| `ClassRepository.getSuperInterfaces` | 8.27% ← Jackson 反射 |
| `ParameterizedTypeImpl.getActualTypeArguments` | 6.25% ← Jackson 反射 |
| `HashMap.newTreeNode` | 4.68% ← 树节点 |
| `FloatToDecimal.toString` | 4.56% |
| `TextBuffer.carr` | 2.32% |
| `String.encodeUTF8` | 1.27% |
| `RawPacketIterator.advance` | 0.32% |
| `MinimapExtractor.snapshot` | 0.29% |
| `ReplayFile.decryptBlowfishCbc` | 0.18% |
| `ReplayFile.inflateZlib` | 0.18% |
| `Parser.parseValue` | 0.15% |

**解读**: `Long.valueOf` + `Float.valueOf` ≈ **26%** = `HashMap<Long,Float>` 的键值装箱；
`newNode` + `replacementTreeNode` + `newTreeNode` + `resize` ≈ **39%** = 这张表反复扩容 + 树化。
Jackson 泛型反射（getSuperInterfaces + getActualTypeArguments）≈ **14.5%**，是序列化成本。

### 2.3 当前热点（全部优化后，最新 perf.jfr）

| 方法 | 采样占比 |
|---|---|
| `jdk.internal.math.FloatToDecimal.toChars1` | 7.90% |
| `java.lang.String.<init>(Charset, byte[], int, int)` | 7.24%（base64 字符串生成） |
| `java.lang.Float.toString` | 7.24% |
| `tools.jackson.core.io.NumberOutput.outputInt` | 6.11% |
| `tools.jackson.core.json.UTF8JsonGenerator.writeRaw` | 4.50% |
| `tools.jackson.module.blackbird.ser.ObjectPropertyWriter.serializeAsProperty` | 4.32% |
| `java.lang.invoke.Invokers$Holder.invokeExact_MT` | 3.84% |
| `jdk.internal.math.FloatToDecimal.toDecimal` | 3.82% |
| `org.bouncycastle.crypto.engines.BlowfishEngine.F` | 3.64%（解密） |
| `tools.jackson.databind.ser.bean.BeanSerializerBase._serializePropertiesNoView` | 3.62% |
| `tools.jackson.core.io.SerializedString.appendQuotedUTF8` | 3.26% |
| `NumberOutput.outputLong` / `Float.valueOf` / `LongPropertyWriter` 等 | 各 1.2–2.4% |

**解读**:

- HashMap 二次方热点彻底消失（top 25 仅剩 `HashMap.getNode` 1.06%）——salvo 增量修复生效；
- **Blackbird 已生效**：`BeanPropertyWriter._serialize` 被 `tools.jackson.module.blackbird.ser.*PropertyWriter`（合计 ≈9%）取代，泛型反射退出榜单；
- 当前最大头是 **minimap 浮点坐标 → 字符串**（`FloatToDecimal` 系列 + `Float.toString` + `Float.valueOf` ≈ **23%**），
  其次是 base64 字符串生成（7.24%）与整数格式化（8.1%），均为 JSON 输出层成本；
- 下一步优化方向见 [§8](#8-当前热点与下一步浮点精度裁剪)。

---

## 3. 根因定位

热点集中在 `wows-replay-wg-dumper` 的 `minimap/MinimapExtractor.java` → `Collector.onClockBoundary`。

该方法在**每个时钟边界**（每场约 2400 次）被调用，其中有两段对 `world.firedSalvos()`（**整场累积的全量齐射列表**）做全量重扫：

```java
public void onClockBoundary(BattleWorld world, float clock) {
    if (clock == lastClock) return;

    // ... damage diff 用 lastDamageCount 游标，是正确的增量 ...

    // ① seenSalvos：每帧全量重扫（应为增量）
    for (var s : world.firedSalvos()) {
        long key = ((long) s.avatarId() << 32) | (s.salvo().salvoId() & 0xFFFFFFFFL);
        if (seenSalvos.add(key)) firingEvents.add(toShotEntry(s, world));
    }

    // ② firedAtByShot：每帧从零重建整张表（主要热点）
    var firedAtByShot = new HashMap<Long, Float>();      // 每帧 new，默认容量 16
    for (var s : world.firedSalvos()) {                   // 遍历全量 salvo
        int owner = s.salvo().ownerId().value();
        for (var sh : s.salvo().shots()) {                // 每个 salvo 的每发炮弹
            firedAtByShot.put(((long) owner << 32) | (sh.shotId() & 0xFFFFFFFFL), s.clock());
        }
    }

    // ... shotHits diff 用 lastHitCount 游标，是正确的增量，但依赖上面的全量表 ...
    boundary.accept(world, clock);
    lastClock = clock;
}
```

### 复杂度

设 `B` = 时钟边界数（~2400/场），`S` = 总 salvo 数，`T` = 总 shot 数（≈ Σ shots）：

- 段 ② 每帧做 `T` 次 `put`，总 `O(B × T)` 次 put；
- 每帧新建默认容量 16 的 HashMap，从 0 灌到 `T`，经历多次 `resize` 与桶溢出 `treeify`/`split`，再叠加 `Long`/`Float` 装箱；
- 段 ① 每帧重扫 `S` 个 salvo，总 `O(B × S)` 次 `HashSet.add`。

30 个文件放大后，累计数千万到上亿次 `HashMap.putVal`，与 2.1/2.2 的采样完全吻合。

对照：同方法里 `damage` 与 `shotHits` 都用了 `lastDamageCount`/`lastHitCount` 游标做增量，
唯独 salvo 相关两段漏掉了同样的增量处理——这是明确的可修缺陷。

---

## 4. 次要热点（初轮分析时的侧写，后续逐一处理）

初轮预判的次要热点，逐项现状：

| 初轮次要热点 | 现状 |
|---|---|
| Jackson 泛型反射 ≈14.5% 分配 | ✅ 接入 Blackbird（`tools.jackson.module:jackson-module-blackbird`）后退出榜单（`BeanPropertyWriter._serialize` / `getActualTypeArguments` 消失） |
| float→字符串 ≈4.5% 分配 | ⚠️ 未解决，且随其他热点消除而**升为当前最大头**（~23%），见 §8 |
| String→byte[] 重编码（`toJson().getBytes()`） | ✅ `compressMinimapField` 已改 `writeValueAsBytes` |
| `battleResultsJson` 无意义序列化 | ✅ 已改 `JsonNode` 直传，消除单回放路径一次无用序列化 |

---

## 5. 修复方案（一次改，收益最大）

把 salvo 两段改成**增量 + 跨帧复用**，把 `O(B×T)` 降到 `O(T)`。

`Collector` 增加字段：

```java
private final Map<Long, Float> firedAtByShot = new HashMap<>();  // 跨帧复用
private int lastSalvoCount = 0;
```

`onClockBoundary` 内替换段 ① ②：

```java
// ① seenSalvos：只处理新增 salvo
for (int i = lastSalvoCount; i < world.firedSalvos().size(); i++) {
    var s = world.firedSalvos().get(i);
    long key = ((long) s.avatarId() << 32) | (s.salvo().salvoId() & 0xFFFFFFFFL);
    if (seenSalvos.add(key)) firingEvents.add(toShotEntry(s, world));
}

// ② firedAtByShot：只把新增 salvo 的 shot 追加进复用表
for (int i = lastSalvoCount; i < world.firedSalvos().size(); i++) {
    var s = world.firedSalvos().get(i);
    int owner = s.salvo().ownerId().value();
    for (var sh : s.salvo().shots()) {
        firedAtByShot.put(((long) owner << 32) | (sh.shotId() & 0xFFFFFFFFL), s.clock());
    }
}
lastSalvoCount = world.firedSalvos().size();
```

可选进一步优化：

- `firedAtByShot` 用带初始容量的构造（如 `new HashMap<>(预估 shot 上限)`）减少扩容；
- 复合键 `(owner << 32) | (shotId & 0xFFFFFFFFL)` 若哈希分布差，可评估改用 `shotId`（若全局唯一）直接作键；
- 避免 `Long`/`Float` 装箱：改为 `long→float` 的原始容器（如 `Long2FloatOpenHashMap`）需引入依赖，可后续评估。

> 注意：段 ② 是主热点（大量 put + 树化 + 装箱），段 ① 是次热点（全量重扫）。
> 两者都要改成增量；若只改 ② 不改 ①，仍残留 `O(B×S)` 的 `HashSet.add` 重扫。

---

## 6. 验证步骤

1. 应用第 5 节的增量修复；
2. 重跑基准：`mvn -pl wows-replay-wg-dumper -am test -Dtest=BenchmarkLauncherTest -Dsurefire.failIfNoSpecifiedTests=false`
3. 对比 `testParseReplay` 的 `Score`（预期从 ~134 s/30 文件显著下降）；
4. 重新跑 JFR（`jvmArgsAppend("-XX:StartFlightRecording=...")`），确认 `HashMap.putVal/resize/treeify` 与 `Long.valueOf/Float.valueOf` 从榜单消失或大幅下降；
5. 断言 minimap 输出 JSON 与修复前逐字段一致（增量逻辑不应改变输出形状）。

---

## 7. 修复历程与复测结果

初轮分析之后按 §5 方案落地的一系列修复（均已提交）：

| Commit | 修复项 | 效果 |
|---|---|---|
| `0a5a6a7` | salvo 增量游标（§5 方案落地） | 主热点：134.7s → 41.4s / 30 文件（**≈ 3.25×**） |
| `b181b0f` | `compressMinimapField` 改 `writeValueAsBytes` | 消除 String→UTF-8 重编码（约 15% 的 String 开销） |
| `279bbdb` | `battleResultsJson` 改 `JsonNode` 直传 | 消除单回放路径一次无用序列化 + 大字符串分配 |
| `72d0bc2` | 接入 `tools.jackson.module:jackson-module-blackbird` | `BeanPropertyWriter._serialize` + 泛型反射退出热点榜 |
| `7bcbd2b` | `frame()` 列表预分配 + `sizedList` 提取 | 消除逐帧 `toArray` 扩容拷贝（`Arrays.copyOf`） |

复测（salvo 修复后立即跑）：

- 30 文件 Score：`134732.174` → `41415.624` ms/op；
- 热点榜：`HashMap.putVal` 23.06% → 消失；`Long.valueOf` 17.35% → 1.08%；`Float.valueOf` 9.07% → 1.72%。

---

## 8. 当前热点与下一步：浮点精度裁剪

当前代码（全部优化后）的最新 `perf.jfr` 热点见 §2.3，归结为两簇：

| 热点簇 | 合计占比 | 性质 |
|---|---|---|
| 浮点→字符串（`FloatToDecimal` + `Float.toString` + `Float.valueOf`） | ≈ 23% | minimap 海量坐标/血量序列化 |
| base64 字符串生成（`String.<init>`） | 7.24% | 压缩后 minimap 字段的 base64 输出（契约必需） |
| 整数格式化（`NumberOutput.outputInt/outputLong`） | ≈ 8.1% | Jackson 写整数 |
| Blackbird 专用 writer（`*PropertyWriter`） | ≈ 9% | 序列化字段写出（已是最快路径） |
| 解密（`BlowfishEngine.F` + CBC `processBytes`） | ≈ 5.4% | 固有成本 |

**下一步优化方向：序列化侧浮点精度裁剪**（不动 `MinimapOutput` record 结构）：

- `FloatToDecimal` 是 JDK 内部类，成本与**有效位数成正比**：0.61803406（8 位）→ 0.62（2 位），转换分支与字符写出都显著变短；
- 做法：minimap 压缩路径用**独立 ObjectMapper**，注册自定义 `JsonSerializer<Float>`，输出时四舍五入到 2~3 位小数；
- 附带收益：JSON 变短 → Brotli 输入变小 → 压缩更快、输出体积更小；
- 精度取舍：
  - 归一化坐标（±1.5）保留 3 位小数 ≈ 0.5 m，渲染无感知；
  - heading 保留 1 位小数，远小于现有 `HEADING_EPSILON = 1.0°` 的变化阈值；
  - 血量/血量百分比类字段若消费方需要精确值则保留或降为 1 位小数；
- ⚠️ 不要动全局 `JsonMapper`（`dumpJson`/merge/battleResults 共用），只作用于 minimap 压缩路径。

预期收益：`FloatToDecimal` ~23% 大部分可去除，minimap 输出体积下降。

---

## 9. 复现文件

| 文件 | 说明 |
|---|---|
| `wows-replay-wg-dumper/src/test/java/com/shinoaki/wowsreplay/dumper/ReplayDumperBenchmark.java` | JMH 基准（`main` 里用 `-XX:StartFlightRecording` 采集 JFR） |
| `wows-replay-wg-dumper/src/test/java/com/shinoaki/wowsreplay/dumper/BenchmarkLauncherTest.java` | surefire 启动器（借测试 classpath 跑 main；本地辅助文件，未入库） |
| `temp/perf.jfr` | 最新 JFR 记录（~7 MB，随每次重跑更新） |
| `temp/perf-before.jfr` | 修复前基线记录（28.4 MB） |
