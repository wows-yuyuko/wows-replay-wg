package com.shinoaki.wowsreplay.shipdata.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 命令行入口：参数错误与编译失败必须是不同的非 0 退出码，流水线靠它判断要不要发布。 */
class ShipDataCliTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return ShipDataCli.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void badArgumentsAreUsageErrors() {
        assertEquals(ShipDataCli.USAGE, run());
        assertEquals(ShipDataCli.USAGE, run("--input", "a"));
        assertEquals(ShipDataCli.USAGE, run("--input", "--out", "b"));
        assertEquals(ShipDataCli.USAGE, run("--input", "a", "--out", "b", "--nope"));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("--nope"));
        assertEquals(ShipDataCli.USAGE, run("--input", "a", "--out", "b", "--min-ships", "many"));
        assertEquals(ShipDataCli.OK, run("--help"));
    }

    @Test
    void unreadableOrBrokenInputFailsWithoutOutput(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("out");
        assertEquals(ShipDataCli.FAILED, run("--input", dir.resolve("none").toString(), "--out", target.toString()));

        Path broken = Files.writeString(dir.resolve("GameParams.data"), "not a game params file");
        assertEquals(ShipDataCli.FAILED, run("--input", broken.toString(), "--out", target.toString()));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("INPUT"));
        assertFalse(Files.exists(target.resolve("manifest.json")));
    }
}
