# GraalVM Native Image 可行性分析

## 结论

**可行，中等工作量。** 本项目是典型的「批处理/CLI」工具（读回放 → 解析 → 输出 JSON），
没有长驻内存、没有动态类加载、没有 ServiceLoader，非常适合 Native Image（启动快、内存小、
可分发单二进制）。主要障碍集中在 2 处：**Jackson 反射配置、BouncyCastle（JCA provider）**；原三个障碍（jlibdeflate / brotli4j / logback）已全部移除。
预期可无损（或极小损）落地，原生镜像约需数天到一周工作量。

## 1. 项目画像

| 维度 | 现状 | 对 Native Image 的影响 |
|------|------|----------------------|
| 形态 | 纯 Java Maven 多模块（core/ingest/dumper/merge/ship） | ✅ 无特殊运行时 |
| 入口 | CLI（`DumperMain`）+ 库（`ShipConfigService` 等） | ✅ 单入口，好做 |
| JDK | 25（pom 里开了 `--enable-preview`） | ⚠️ 见 §3.5 |
| 反射 | 仅 Jackson 序列化 records | ⚠️ 需 reflect 配置 |
| 动态加载 | 无 ServiceLoader / Class.forName / Proxy | ✅ |
| 资源 | 游戏数据从**文件系统**读（`<live>/app/data/...`） | ✅ 不用打进镜像 |
| 序列化 | 只用 `readTree` + 手动 `.path()` 解析；输出用 `toJson/toTree` | ⚠️ 只序列化不反序列化，反射面小 |

## 2. 依赖兼容性

| 依赖 | 用途 | 兼容性 | 需要的工作 |
|------|------|--------|-----------|
| **Jackson 3**（`tools.jackson` 3.2.1） | JSON 树解析 + record 序列化 | 🟡 需 reflect 配置 | 用 tracing agent 生成 `reflect-config.json`，或手工注册序列化 record |
| jackson-annotations 2.22 | `@JsonProperty` 注解（Jackson2 兼容 shim） | 🟢 注解期，编译后无影响 | 无 |
| **BouncyCastle**（bcprov 1.85.2） | Blowfish-CBC 解密 | ✅ **已插件化**（2026-08） | 默认 SunJCE（JDK 内置），`-Dwows.replay.cipher=bc` 可切回 BC，SunJCE 失败自动回退（见 §3.3） |
| ~~jlibdeflate~~ 0.1.0 | zlib 解压（JNI 原生库） | ✅ **已移除**（2026-08） | 已换 JDK `java.util.zip.Inflater`，真实回放实测逐字节一致（见 graalvm-shared-library-so.md §3.1.1） |
| ~~Brotli4j~~ 1.23.0 + native | minimap `--compress`（JNI） | ✅ **已移除**（2026-08） | 已换纯 Java `GzipUtils`（**真 gzip 格式**，`data_compress=gzip`，见 §3.2） |
| SLF4J 2.0.18 | 日志门面 | 🟢 | 无 |
| ~~Logback~~ 1.5.38 | 日志实现 | ✅ **已移除**（2026-08） | 已换 `slf4j-jdk14`（JUL，test scope；main 运行时无绑定 = 静默日志） |
| Lombok 1.18.46 | `@Slf4j` 等 | 🟢 编译期注解，无运行时 | 无 |
| JUnit 5 | 测试 | 🟢 不打进镜像 | 无 |

## 3. 关键挑战与对策

### 3.1 Jackson 3 反射（主要工作量）

- 现状：解析走 `readTree` + 手动遍历（**无反射**）；输出走 `toJson/toPrettyJson/toTree` 序列化 records（**有反射**）。项目没有用 `readValue` 做反序列化。
- 反射面 = 所有被序列化的 record（`BattleReport/Player/MinimapOutput/PlaneEntry/PlaneType/ShipConfig/WowsInfo…`，含大量嵌套 record）。
- 对策：**用 `native-image-agent`（tracing agent）** 跑一遍完整 CLI（`DumperMain --minimap` 等），自动产出 `reflect-config.json`，再随构建固化。这是标准做法，成本低、最可靠。

### 3.2 JNI 原生库（✅ 全部已移除）

- 两个 JNI 库（jlibdeflate / brotli4j）原本需 `--enable-jni` + `-H:JNIConfigurationFiles` + 运行时找 `.dll/.so`，麻烦且平台相关。
- 现状（2026-08）：
  - ✅ **jlibdeflate 已移除** → `ReplayFile.inflateZlib` 改用 JDK `java.util.zip.Inflater(false)`（zlib 流，native-image 原生支持）。真实回放实测与 jlibdeflate 输出逐字节一致，耗时约 +10ms/回放；顺带消除 `System.load`（JNI）在 JDK 25+ 的 restricted-method 警告。
  - ✅ **Brotli4j 已移除** → `--compress` 改用纯 Java `core/utils/GzipUtils.java`，输出标记 `data_compress=gzip`。
  - ✅ 格式已统一为**真 gzip**（2026-08）：`compress` 改 `GZIPOutputStream`（1f 8b 头 + CRC32 尾），与 `uncompress`（GZIPInputStream）双向兼容；级别越界自动收敛 0-9；实测回环一致。

### 3.3 BouncyCastle → SunJCE（✅ 已插件化落地）

- 现状：`ReplayFile.decryptBlowfishCbc` 委托 `core/crypto` 插件包（`BlowfishCbcDecryptors`）：
  - 默认 `SunJceBlowfishCbcDecryptor`（JDK 内置，`Cipher.getInstance("Blowfish/ECB/NoPadding", "SunJCE")` + 手工 CBC）
  - 可用 `-Dwows.replay.cipher=bc` 强制切回 `BouncyCastleBlowfishCbcDecryptor`（原实现保留）
  - SunJCE 运行期解密失败自动回退 BC 并重试一次，无需重启
- 实测（2026-08，真实回放）：默认 SunJCE 与 BC 两路径输出均与 expected 精确一致、两实现逐字节相同；SunJCE `Blowfish/CBC/NoPadding`（原生 CBC）与手工 CBC 不一致（JDK 行为存疑）→ 不使用，保留手工 CBC。
- Native Image 注意：SunJCE 是 JDK 内置，仍建议 `--enable-all-security-services`（或精确注册 Blowfish）；插件化后 BC 代码仍在 classpath（bcprov 依赖保留），未来可随时切回。

### 3.4 Logback（✅ 已移除）

- ✅ 已换 `slf4j-jdk14`（java.util.logging 绑定，test scope），logback-classic/core 已从 pom 删除（2026-08）。
- 注意：main 运行时 slf4j-api **无绑定**（NOP，首次使用打印一条警告）——CLI 日志静默；如需要可在 dumper 模块把 `slf4j-jdk14` 提为 compile 作用域。
- Native Image 不再需要 logback 的构建期初始化/资源配置。

### 3.5 `--enable-preview`

- pom 里 `maven-compiler-plugin` 加了 `--enable-preview`，但代码实际**没有用预览特性**（records/switch 表达式/switch 模式匹配/`var`/文本块/`_` 未命名变量，都是 JDK 21/22 已转正的特性）。
- Native Image 对预览特性支持有限，**必须先删掉 `--enable-preview`** 并确认全量编译通过（预期直接通过）。

### 3.6 资源与平台

- 游戏数据（`wowsinfo.json/lang.json/.def`）从文件系统读，**不打包**，镜像保持小体积。
- 无需打包 classpath 资源（logback 已移除，日志走 JUL；游戏数据仍从文件系统读）。
- 镜像**平台相关**：Windows 出 `.exe`，Linux 出 ELF。GraalVM 需对应 JDK 25 版本（GraalVM for JDK 25）。
- ✅ 两个 JNI 原生库均已移除（jlibdeflate → Inflater；brotli4j → Gzip），不再有按平台分发原生库的问题。

## 4. 落地步骤（按优先级）

1. ✅ **去掉 `--enable-preview`**（已注释，代码无预览特性）。
2. ✅ **两个 JNI 库已全部替换**：
   - `ReplayFile.inflateZlib`：`LibdeflateDecompressor` → `java.util.zip.Inflater`（实测逐字节一致）。
   - Brotli4j → 纯 Java `GzipUtils`（真 gzip 格式，见 §3.2）。
3. ✅ **日志已换 `slf4j-jdk14`**（JUL，test scope；logback-classic/core 已删）。
4. ✅ **BC → SunJCE 已插件化落地**（默认 SunJCE，`-Dwows.replay.cipher=bc` 切回 BC，见 §3.3）。
4. **用 tracing agent 生成 `reflect-config.json`**：先跑通完整 CLI 场景（`--minimap`/`--battle-results`/`--ship-config-dump` 等），agent 自动收集 Jackson 序列化涉及的所有 record。
5. **加 GraalVM 构建**：`native-maven-plugin`（或 native-image CLI），配 `--enable-all-security-services` + reflect-config + 资源。
6. **平台矩阵验证**：Windows / Linux 各出镜像，跑真实回放对拍 JSON 输出一致（复用现有 IT 测试做基线）。

## 5. 预期收益与代价

- **收益**：启动从 JVM 的数百 ms 降到毫秒级、内存占用大降、分发单二进制（无需用户装 JDK）。
- **代价**：
  - 首次搭建约 3~5 天（主要是 reflect-config 与构建脚本）。
  - 每次新增「被序列化的 record」都要刷新 reflect-config（agent 重新跑一遍即可）。
  - 若保留 JNI 库，每个平台多一份原生库 + 配置负担。

## 6. 备选方案（若暂不做 Native Image）

- **jlink + jpackage**：用 JDK 自带工具打一个自包含运行时 + 安装包（无 Native Image 的反射/JNI 烦恼，但启动仍是 JVM、体积更大）。
- **Class Data Sharing（CDS）+ AOT 缓存**：JVM 启动优化，改动最小。
- 如果只想要「快速解析大量回放」，更实际的优化是先并行化解析 + 复用 `GameDataCache`，而非原生镜像。

## 7. 一句话总结

**能做，且收益明显；先把两个 JNI 库换成纯 Java、日志换 JUL、去掉 `--enable-preview`，剩下的就是标准 Jackson reflect-config + native-maven-plugin 构建，无硬性技术阻断。**
