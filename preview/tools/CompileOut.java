import com.shinoaki.wowsreplay.shipdata.api.CompileOptions;
import com.shinoaki.wowsreplay.shipdata.api.CompileReport;
import com.shinoaki.wowsreplay.shipdata.api.ShipDataCompiler;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * preview 用的小启动器：把 GameParams 编成 out/（shiplist / view / stats ...），给 preview/index.html 读。
 * 正式库入口仍是 ShipDataCompiler.compile(CompileOptions)；本类只是给它一个可直接跑的命令。
 *
 * 用法：java -cp "wows-replay-wg-shipdata/target/classes;<deps>;preview/tools/classes" CompileOut [GameParams] [out]
 * （preview/compile.ps1 会处理 classpath 与默认参数）
 */
public final class CompileOut {

    private CompileOut() {
    }

    public static void main(String[] args) {
        Path gp = Path.of(args.length > 0 ? args[0]
                : "temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data");
        Path out = Path.of(args.length > 1 ? args[1] : "out");
        if (!Files.isRegularFile(gp)) {
            System.err.println("GameParams 不存在: " + gp.toAbsolutePath());
            System.err.println("用法: CompileOut [GameParams路径] [out目录]");
            System.exit(2);
        }
        long t0 = System.currentTimeMillis();
        try {
            CompileReport report = ShipDataCompiler.compile(new CompileOptions(gp, out));
            System.out.println("out = " + out.toAbsolutePath());
            System.out.println("version = " + report.version() + " · ships = " + report.counts().shipFiles()
                    + " · bytes = " + report.outputBytes() + " · " + (System.currentTimeMillis() - t0) + " ms");
            for (String w : report.warnings()) System.out.println("warning: " + w);
        } catch (Exception e) {
            System.err.println("编译失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
