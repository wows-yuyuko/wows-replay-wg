package com.shinoaki.wowsreplay.shipdata.api;

import com.shinoaki.wowsreplay.shipdata.spi.HullHardpointFacings;

import java.nio.file.Path;
import java.util.List;

/**
 * 一次编译的输入选项（库 API；06 文档）。
 *
 * <p>命令行见 {@code cli.ShipDataCli}。作为 Maven 依赖引入时，调用方直接
 * {@code ShipDataCompiler.compile(new CompileOptions(...))} 或使用 {@code ttx.Orchestrator} 做内存计算。</p>
 *
 * @param file    待编译的 GameParams 文件（按内容解码，不看文件名）
 * @param out     输出目录（out/）
 * @param version 版本标签（可空：缺省 {@code gp-<sha256 前12>}）
 * @param only    可选：只编译指定船（shipId 或 index），空 = 全量
 * @param pretty          JSON 是否缩进
 * @param hardpointFacings 可选 SPI：船体 hardpoint 朝向（by-bearing 派生所需）；缺省
 *                          {@link HullHardpointFacings#NONE} = 不出 by-bearing 行
 */
public record CompileOptions(Path file, Path out, String version, List<String> only, boolean pretty,
                             HullHardpointFacings hardpointFacings) {

    public CompileOptions {
        only = only == null ? List.of() : List.copyOf(only);
        hardpointFacings = hardpointFacings == null ? HullHardpointFacings.NONE : hardpointFacings;
    }

    /** 兼容 5 参构造：不接 SPI（by-bearing 派生不出）。 */
    public CompileOptions(Path file, Path out, String version, List<String> only, boolean pretty) {
        this(file, out, version, only, pretty, HullHardpointFacings.NONE);
    }

    /** 全量 + 紧凑 JSON 的简写。 */
    public CompileOptions(Path file, Path out) {
        this(file, out, null, List.of(), false, HullHardpointFacings.NONE);
    }

    /** 返回带 SPI 的副本。 */
    public CompileOptions withHardpointFacings(HullHardpointFacings facings) {
        return new CompileOptions(file, out, version, only, pretty, facings);
    }
}
