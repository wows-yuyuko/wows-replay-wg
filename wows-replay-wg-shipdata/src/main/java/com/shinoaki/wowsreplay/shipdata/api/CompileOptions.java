package com.shinoaki.wowsreplay.shipdata.api;

import java.nio.file.Path;
import java.util.List;

/**
 * 一次编译的输入选项（库 API；06 文档）。
 *
 * <p>本模块作为 Maven 依赖被其它项目引入，不提供 CLI。调用方直接
 * {@code ShipDataCompiler.compile(new CompileOptions(...))} 或使用 {@code ttx.Orchestrator} 做内存计算。</p>
 *
 * @param file    待编译的 GameParams 文件（按内容解码，不看文件名）
 * @param out     输出目录（out/）
 * @param version 版本标签（可空：缺省 {@code gp-<sha256 前12>}）
 * @param only    可选：只编译指定船（shipId 或 index），空 = 全量
 * @param pretty  JSON 是否缩进
 */
public record CompileOptions(Path file, Path out, String version, List<String> only, boolean pretty) {

    public CompileOptions {
        only = only == null ? List.of() : List.copyOf(only);
    }

    /** 全量 + 紧凑 JSON 的简写。 */
    public CompileOptions(Path file, Path out) {
        this(file, out, null, List.of(), false);
    }
}
