package com.shinoaki.wowsreplay.shipdata.cli;

import java.nio.file.Path;
import java.util.List;

/**
 * 编译选项（06 文档 §2/§3）。
 *
 * @param file    待编译的 GameParams 文件（按内容解码，不看文件名）
 * @param out     输出目录
 * @param version 版本标签（可空：缺省 {@code gp-<sha256 前12>}）
 * @param only    调试：只编译指定船（shipId 或 index），空表示全量
 * @param pretty  带缩进输出
 * @param dryRun  只编译并打印报告，不写文件
 * @param dumpRaw 调试：把解码后的基础字典导出到该 JSON（可空）
 * @param verbose 阶段耗时与抽样警告
 */
public record CompileOptions(Path file, Path out, String version, List<String> only,
                             boolean pretty, boolean dryRun, Path dumpRaw, boolean verbose) {

    public CompileOptions {
        only = only == null ? List.of() : List.copyOf(only);
    }
}
