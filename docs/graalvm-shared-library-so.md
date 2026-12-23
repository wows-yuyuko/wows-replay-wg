# GraalVM 编译 .so 共享库（native-image --shared）方案

> 在已有 CLI 可执行文件分析（graalvm-native-image.md）基础上，针对 **`.so` 共享库**（供
> Python ctypes / Go cgo / Rust FFI / C 等跨语言宿主调用）的专项分析。

## 0. 结论

**可行，但比 CLI 多 4 个硬性门槛**：① 必须移除两个 JNI 依赖（✅ jlibdeflate 已替换 / ✅ brotli4j 已替换为 Gzip）；
② 必须新增 `@CEntryPoint` 导出门面（无 main）；③ 必须处理跨 C 边界的异常与内存释放；
④ `.so` 必须在 **Linux** 上构建（GraalVM 不支持交叉编译，Windows 只能出 `.dll`）。
一期（最小可用 API：回放 → JSON）约 1~2 周。

前提已满足/已就绪：

- GraalVM for JDK 25（GraalVM 25.x）已发布，`--shared` 共享库模式为稳定特性（`CEntryPoint` + isolate 模型）
- pom 中 `--enable-preview` 已注释掉，代码未用预览特性 ✅
- 游戏数据从文件系统读取（`<base>/data-*/live`），不进镜像 ✅

## 1. 目标形态

`native-image --shared` 产出（Linux）：

```
libwowsreplay.so        # 共享库本体
wowsreplay.h            # 静态 ABI 头（直接链接符号）
wowsreplay_dynamic.h    # 动态 ABI 头（graal_*_dynamic 句柄式调用）
```

宿主调用链：`graal_create_isolate` → `wows_parse_replay(thr, replay, base, flags)` → JSON 字符串 → `wows_free_string`。

## 2. 与 CLI 方案相比，.so 独有的问题

| 问题 | CLI 可执行 | .so 共享库 |
|------|-----------|-----------|
| 入口 | `main()` | `@CEntryPoint`，签名带 `IsolateThread`（或 `Isolate + EntryPointContext`） |
| 异常 | 打印栈后退出 | 越过 C 边界即 UB/崩溃 → 每个入口 try/catch 全部捕获，转错误码 |
| 内存 | GC 全管 | `CCharPointer` 返回值是 native 内存，需显式释放 |
| JNI 依赖 | 可 `--enable-jni` + 运行时找 .so/.dll | 宿主进程无 JVM 上下文，JNI 原生库路径解析脆弱 → **必须换纯 Java** |
| 多线程 | 单进程 | 每线程需 `graal_attach_thread`；isolate 生命周期由宿主管理 |
| 静态缓存 | 进程内共享 | `GameDataCache` 等静态状态**按 isolate 隔离** |
| 构建平台 | Windows 可出 .exe | .so 必须 Linux（Docker/WSL2/CI） |

## 3. 阻塞项（必须先解决）

### 3.1 移除两个 JNI 依赖（.so 的硬门槛）

| 依赖 | 位置 | 现状 | 方案 |
|------|------|------|------|
| ~~jlibdeflate~~ | `core/ReplayFile.java` `inflateZlib` | ✅ **已替换**（2026-08）：`LibdeflateDecompressor.zlibDecompressEx` → JDK `java.util.zip.Inflater(false)`（zlib wrapper，非 raw）+ `setInput`/逐块 `inflate` 循环；native-image 原生支持。真实回放实测输出逐字节一致，耗时约 +10ms/回放（9~11ms → 19~22ms），见 §3.1.1 |
| ~~brotli4j~~ | `dumper/ReplayDumper.java` `compressMinimapField` | 仅 `--compress` 可选开关 | ✅ **已移除**（2026-08）：改纯 Java `GzipUtils`（**真 gzip 格式**，`data_compress=gzip`） |

替换后可顺带清掉 shade 打包时引入的 `native-linux-x86_64`/`native-windows-x86_64` jar。

#### 3.1.1 实测验证（2026-08，3 个真实回放）

独立测试程序（真实回放 → Blowfish 解密 → jlibdeflate 与 `Inflater(false)` 各解压 10 次取均值）：

| 回放 | decrypted | expected | out | 逐字节一致 | jlibdeflate | Inflater |
|------|-----------|----------|-----|-----------|-------------|----------|
| Hawaii（PASC720） | 2,873,336 | 9,304,625 | 9,304,625 | ✅ | 11.15 ms | 22.14 ms |
| Conqueror（PBSB110） | 2,703,504 | 8,309,226 | 8,309,226 | ✅ | 9.47 ms | 19.63 ms |
| Edgar（PBSC111） | 2,577,976 | 7,654,878 | 7,654,878 | ✅ | 8.85 ms | 18.76 ms |

结论：**格式完全等价**（同为 zlib 流含头 + Adler-32，输出与头部的 expected 精确一致）；性能约 2 倍差距，单回放多 ~10ms，相对整体解析可忽略。
附加理由：jlibdeflate 走 `System.load`（JNI），JDK 25+ 已报 restricted-method 警告，未来版本默认**阻止**；换 JDK `Inflater` 顺带消除该兼容风险。
✅ **已落地**（2026-08）：`ReplayFile.inflateZlib` 已替换为 JDK Inflater 实现，pom 已移除 jlibdeflate 依赖与版本属性。

### 3.2 新增 CEntryPoint 门面

新建独立模块（如 `wows-replay-wg-native`，依赖 dumper），只放门面类，不动既有代码：

`com.shinoaki.wowsreplay.nativeapi.NativeReplayParser`（草案见 §5）。
核心是「参数转换 + 调用现有 `ReplayFile.fromFile → ReplayDumper.dump` + 结果转 C 字符串」，
业务逻辑零改动。

### 3.3 Jackson 反射配置

与 CLI 相同：用 **tracing agent** 跑一遍完整输出路径，自动生成 `reflect-config.json`：

```
java -agentlib:native-image-agent=config-output-dir=native -cp <runtime-classpath> \
  com.shinoaki.wowsreplay.main.DumperMain --game-data-base <base> --minimap <replay>
```

覆盖场景：普通解析、`--minimap`、`--ship-config-dump`、merge（二期）等全部会序列化 record 的路径。
⚠️ 注意 `jackson-module-blackbird`（MethodHandle 加速）：native-image 对 MethodHandle 兼容有限，
若构建报错需从 classpath 移除 blackbird。

### 3.4 异常与内存边界（CEntryPoint 正确性）

- 每个入口方法体 `try { ... } catch (Throwable t)` → 写入线程本地错误 buffer，返回 `null`
- 导出 `wows_last_error(thread)` 取错误信息
- 字符串参数：`CTypeConversion.toJavaString`（统一 null 防护）
- 字符串返回值：`CTypeConversion.toCString` 分配 native 内存 → 导出 `wows_free_string(thread, p)`（内部 `UnmanagedMemory.free`），文档约定「谁分配谁释放」

### 3.5 Linux 构建链

GraalVM **无交叉编译**，`.so` 必须在 Linux 上构建：

- 方案 A（本机）：WSL2 安装 GraalVM for JDK 25 + native-image
- 方案 B（推荐，CI）：Docker 镜像 `ghcr.io/graalvm/native-image:25-*`，构建后归档 `libwowsreplay.so` + 头文件

## 4. 建议处理（非阻塞）

| 项 | 建议 |
|----|------|
| BouncyCastle（Blowfish-CBC 解密） | ✅ **已插件化**：默认 SunJCE，`-Dwows.replay.cipher=bc` 切回 BC，SunJCE 失败自动回退（bcprov 依赖保留）；native-image 仍需 `--enable-all-security-services` |
| ~~Logback~~ | ✅ 已换 `slf4j-jdk14`（JUL，test scope；.so 场景 main 无绑定 = 静默日志） |
| 多线程 | 单 isolate + 宿主线程池（每线程 attach/detach 一次）；文档写明 `GameDataCache` 缓存按 isolate 隔离 |
| 构建期初始化 | 数据全从文件系统读，保持运行时初始化；评估 `--initialize-at-build-time` 范围，避免把数据路径烘焙进镜像 |

## 5. API 设计草案

Java 门面（示意，按 GraalVM 25 `CEntryPoint` 规范实现）：

```java
package com.shinoaki.wowsreplay.nativeapi;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.UnmanagedMemory;

public final class NativeReplayParser {
    private static final ThreadLocal<String> LAST_ERROR = new ThreadLocal<>();

    @CEntryPoint(name = "wows_parse_replay")
    public static CCharPointer parse(IsolateThread thread, CCharPointer replayPath,
                                     CCharPointer gameDataBase, int minimap, int compressLevel) {
        try {
            String replay = CTypeConversion.toJavaString(replayPath);
            String base = gameDataBase.isNonNull() ? CTypeConversion.toJavaString(gameDataBase) : null;
            String json = ReplayDumperPipeline.dump(replay, base, minimap != 0, compressLevel);
            return json == null ? WordFactory.nullPointer() : CTypeConversion.toCString(json).get();
        } catch (Throwable t) {
            LAST_ERROR.set(t.toString());
            return WordFactory.nullPointer();
        }
    }

    @CEntryPoint(name = "wows_last_error")
    public static CCharPointer lastError(IsolateThread thread) {
        String e = LAST_ERROR.get();
        return e == null ? WordFactory.nullPointer() : CTypeConversion.toCString(e).get();
    }

    @CEntryPoint(name = "wows_free_string")
    public static void freeString(IsolateThread thread, CCharPointer p) {
        if (p.isNonNull()) UnmanagedMemory.free(p);
    }
}
```

C 侧调用（生成的头文件 `wowsreplay.h`）：

```c
#include "wowsreplay.h"
graal_isolate_t *iso = NULL; graal_isolatethread_t *thr = NULL;
graal_create_isolate(NULL, &iso, &thr);
const char *json = wows_parse_replay(thr, "/x/replay.wowsreplay", "/x/gamedata", 1, 0);
if (!json) fprintf(stderr, "%s", wows_last_error(thr));
else { puts(json); wows_free_string(thr, json); }
```

Python `ctypes` 同理（先调 `graal_create_isolate`，再按 `wowsreplay.h` 签名调导出函数）。

## 6. 构建方案

### 6.1 native-maven-plugin（可进 CI，Linux/Docker 内执行）

```xml
<profile>
  <id>native-shared</id>
  <build>
    <plugins>
      <plugin>
        <groupId>org.graalvm.buildtools</groupId>
        <artifactId>native-maven-plugin</artifactId>
        <version>0.10.6</version>
        <configuration>
          <imageName>wowsreplay</imageName>
          <mainClass>com.shinoaki.wowsreplay.nativeapi.NativeReplayParser</mainClass>
          <buildArgs>
            <buildArg>--shared</buildArg>
            <buildArg>-H:ReflectionConfigurationFiles=../native/reflect-config.json</buildArg>
            <buildArg>--enable-all-security-services</buildArg>
            <buildArg>--no-fallback</buildArg>
            <buildArg>--initialize-at-build-time=org.slf4j</buildArg>
          </buildArgs>
        </configuration>
        <executions>
          <execution><goals><goal>compile-no-fork</goal></goals></execution>
        </executions>
      </plugin>
    </plugins>
  </build>
</profile>
```

- classpath 直接用 shade 产出的 `*-all.jar`（依赖已全部打入），native-image 一条命令完成
- 产物：`libwowsreplay.so` + `wowsreplay.h` + `wowsreplay_dynamic.h`

### 6.2 依赖替换清单（P0）

- ✅ pom：已移除 `jlibdeflate`、`brotli4j`、`logback-classic/core`（2026-08）
- ✅ `ReplayFile.inflateZlib` 已改为 `java.util.zip.Inflater(false)` 循环解压
- ✅ `--compress` 已改纯 Java `GzipUtils`（真 gzip 格式，`data_compress=gzip`）
- ✅ 日志已换 `slf4j-jdk14`（JUL，test scope）
- ✅ BC 已插件化：默认 SunJCE，可切回 BC（见 graalvm-native-image.md §3.3）

## 7. 分阶段计划

| 阶段 | 内容 | 预估 |
|------|------|------|
| **P0** | ✅ JNI 依赖已全部移除（Inflater + Gzip）；✅ BC 已插件化（SunJCE 默认/BC 回退）→ 建 `wows-replay-wg-native` 门面 → Linux/Docker 构建链 → agent 生成 reflect-config → 最小 API（parse→JSON）→ C/Python 冒烟测试 | ~1 周 |
| **P1** | 异常/内存完善（last_error / free_string）→ 多线程 attach 验证 → JVM vs .so 输出**逐字段对拍**（复用现有 IT 基线）→ JUL 日志 | 3~5 天 |
| **P2（可选）** | merge 模式入口、ship 模块（wowsinfo 舰船配置查询）入口、isolate 池（多核吞吐） | 按需 |

## 8. 风险与注意

- ~~解压一致性~~：✅ 已实测（3 个真实回放逐字节一致，见 §3.1.1）；替换已落地
- **GraalVM 版本锁定**：GraalVM for JDK 25（25.x）与项目 `<java.version>25` 匹配；native-image 同版本
- **blackbird（MethodHandle）**：native-image 兼容风险，报错则移除该依赖
- **导出符号**：默认导出全部 `@CEntryPoint`；如需收敛可加 version script（可选）
- **reflect-config 维护**：每次新增被序列化的 record 需重跑 agent（CI 中可自动化）
- **隔离区语义**：`GameDataCache` 静态缓存按 isolate 隔离，宿主多线程调用需明确线程模型（单 isolate + 线程池 attach）
