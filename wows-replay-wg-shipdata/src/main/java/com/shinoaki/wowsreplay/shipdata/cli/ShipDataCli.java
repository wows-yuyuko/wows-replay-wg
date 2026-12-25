package com.shinoaki.wowsreplay.shipdata.cli;

import com.shinoaki.wowsreplay.shipdata.api.CompileOptions;
import com.shinoaki.wowsreplay.shipdata.api.CompileReport;
import com.shinoaki.wowsreplay.shipdata.api.ShipDataCompiler;
import com.shinoaki.wowsreplay.shipdata.api.ShipDataException;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * 命令行入口（06 文档 §7）：给 GitHub Action 和本机手动编译用，只做参数解析和打印，编译全在
 * {@link ShipDataCompiler}。
 *
 * <pre>ShipDataCli --input GameParams.data --out out [--version 15.11.0.0.13699633] [--min-ships 1000] [--pretty]</pre>
 *
 * <p>退出码：0 成功；1 编译失败（输入 / 契约自检 / 写盘），或船数少于 {@code --min-ships}；2 参数不对。</p>
 */
public final class ShipDataCli {

    static final int OK = 0;
    static final int FAILED = 1;
    static final int USAGE = 2;

    private static final String HELP = """
            用法: ShipDataCli --input <GameParams.data> --out <输出目录> [--version <版本号>] [--min-ships <N>] [--pretty]
              --input    GameParams.data 文件
              --out      输出目录（manifest.json、ships/、meta/）
              --version  写进 manifest 的版本号；不给就用 gp-<sha256 前 12 位>
              --min-ships  船数少于 N 就算失败（防止把残缺的数据发出去）
              --pretty   JSON 带缩进""";

    private ShipDataCli() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        String input = null, output = null, version = null;
        int minShips = 0;
        boolean pretty = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    out.println(HELP);
                    return OK;
                }
                case "--pretty" -> pretty = true;
                case "--input", "--out", "--version", "--min-ships" -> {
                    if (i + 1 >= args.length || args[i + 1].startsWith("--")) return usage(err, arg + " 后面缺少值");
                    String value = args[++i];
                    switch (arg) {
                        case "--input" -> input = value;
                        case "--out" -> output = value;
                        case "--version" -> version = value;
                        default -> {
                            if (!value.matches("\\d{1,6}")) return usage(err, "--min-ships 要是整数: " + value);
                            minShips = Integer.parseInt(value);
                        }
                    }
                }
                default -> {
                    return usage(err, "不认识的参数: " + arg);
                }
            }
        }
        if (input == null || output == null) return usage(err, "--input 和 --out 必填");

        try {
            CompileReport report = ShipDataCompiler.compile(
                    new CompileOptions(Path.of(input), Path.of(output), version, List.of(), pretty));
            print(report, out);
            if (report.counts().ships() < minShips) {
                err.println("船数只有 " + report.counts().ships() + "，少于要求的 " + minShips);
                return FAILED;
            }
            return OK;
        } catch (ShipDataException e) {
            err.println("编译失败（" + e.kind() + "）: " + e.getMessage());
            return FAILED;
        }
    }

    private static int usage(PrintStream err, String problem) {
        err.println(problem);
        err.println(HELP);
        return USAGE;
    }

    private static void print(CompileReport report, PrintStream out) {
        out.println("版本: " + report.version());
        out.println("船: " + report.counts().ships() + "，文件: " + report.counts().shipFiles()
                + "，公共表: " + report.counts().metaTables());
        out.println("产物: " + report.outputBytes() / 1024 / 1024 + " MB");
        out.println("各步耗时(ms): " + report.timings());
        out.println("未登记的加成(" + report.unknownModifiers().size() + "): " + report.unknownModifiers());
        out.println("警告(" + report.warnings().size() + "):");
        for (String w : report.warnings()) out.println("  " + w);
    }
}
