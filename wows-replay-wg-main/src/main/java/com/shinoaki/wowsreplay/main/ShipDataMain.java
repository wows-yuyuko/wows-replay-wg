package com.shinoaki.wowsreplay.main;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.cli.CompileOptions;
import com.shinoaki.wowsreplay.shipdata.cli.CompileReport;
import com.shinoaki.wowsreplay.shipdata.cli.ExitCode;
import com.shinoaki.wowsreplay.shipdata.cli.ShipDataCompiler;
import com.shinoaki.wowsreplay.shipdata.cli.ShipDataException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * GameParams.data 编译管线 CLI 入口（06 文档）。
 *
 * <pre>{@code
 * java -cp wows-replay-wg-main-1.0.0-SNAPSHOT-all.jar \
 *      com.shinoaki.wowsreplay.main.ShipDataMain --file <GameParams.data> --out <dir>
 * }</pre>
 */
public final class ShipDataMain {

    private ShipDataMain() {
    }

    private static final String USAGE = """
            用法: ShipDataMain --file <GameParams.data> --out <目录> [选项]

            选项:
              --file <path>      待编译的 GameParams 文件（必填；按内容解码，不看文件名）
              --out <dir>        输出目录（必填；不存在则创建）
              --version <label>  版本标签（缺省 gp-<sha256 前12>）
              --only <sel,...>   只编译指定船（shipId 或 index，逗号分隔；产物写 .partial-*）
              --pretty           输出带缩进 JSON
              --dry-run          只编译并打印报告，不写文件
              --dump-raw <json>  调试：导出解码后的基础字典
              --verbose          打印阶段耗时与抽样警告
              -h, --help         显示本帮助

            退出码: 0 成功 / 2 参数错误 / 3 输入错误 / 4 编译或自检失败 / 5 输出写入失败""";

    public static void main(String[] args) {
        int code = run(args);
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args) {
        CompileOptions options;
        try {
            options = parse(args);
        } catch (UsageException e) {
            System.err.println("错误: " + e.getMessage());
            System.err.println(USAGE);
            return ExitCode.USAGE.code();
        }
        if (options == null) { // --help
            System.out.println(USAGE);
            return ExitCode.OK.code();
        }

        if (options.verbose()) {
            System.err.println("java.version=" + System.getProperty("java.version")
                    + " maxHeap=" + (Runtime.getRuntime().maxMemory() >> 20) + "MB");
        }

        try {
            CompileReport report = ShipDataCompiler.compile(options);
            if (options.dryRun()) {
                System.out.println(JsonMapper.toJson(report));
            } else {
                System.out.println("完成: version=" + report.version() + " ships=" + report.counts().ships()
                        + " bytes=" + report.outputBytes());
            }
            return ExitCode.OK.code();
        } catch (ShipDataException e) {
            System.err.println("错误: " + e.getMessage());
            return e.exitCode().code();
        } catch (Throwable t) {
            System.err.println("错误: " + t.getMessage());
            t.printStackTrace(System.err);
            return 1;
        }
    }

    private static CompileOptions parse(String[] args) throws UsageException {
        for (String a : args) {
            if ("-h".equals(a) || "--help".equals(a)) {
                return null;
            }
        }
        Path file = null;
        Path out = null;
        Path dumpRaw = null;
        String version = null;
        List<String> only = new ArrayList<>();
        boolean pretty = false;
        boolean dryRun = false;
        boolean verbose = false;

        int i = 0;
        while (i < args.length) {
            String a = args[i];
            switch (a) {
                case "--file" -> file = Path.of(require(args, ++i, a));
                case "--out" -> out = Path.of(require(args, ++i, a));
                case "--version" -> version = require(args, ++i, a);
                case "--only" -> {
                    for (String s : require(args, ++i, a).split(",")) {
                        String t = s.trim();
                        if (!t.isEmpty()) only.add(t);
                    }
                }
                case "--pretty" -> pretty = true;
                case "--dry-run" -> dryRun = true;
                case "--dump-raw" -> dumpRaw = Path.of(require(args, ++i, a));
                case "--verbose" -> verbose = true;
                default -> throw new UsageException("未知参数: " + a);
            }
            i++;
        }
        if (file == null) throw new UsageException("缺少 --file");
        if (out == null) throw new UsageException("缺少 --out");
        if (isDangerousOut(out)) throw new UsageException("--out 指向危险位置: " + out);

        return new CompileOptions(file, out, version, only, pretty, dryRun, dumpRaw, verbose);
    }

    /** 拒绝文件系统根 / 盘符根 / 家目录本身（06 文档 §4.1）。 */
    static boolean isDangerousOut(Path out) {
        Path abs = out.toAbsolutePath().normalize();
        if (abs.getParent() == null) return true;
        String home = System.getProperty("user.home");
        return home != null && !home.isEmpty() && abs.equals(Path.of(home).toAbsolutePath().normalize());
    }

    private static String require(String[] args, int idx, String flag) throws UsageException {
        if (idx >= args.length) throw new UsageException("参数 " + flag + " 需要值");
        return args[idx];
    }

    private static final class UsageException extends Exception {
        UsageException(String message) {
            super(message);
        }
    }
}
