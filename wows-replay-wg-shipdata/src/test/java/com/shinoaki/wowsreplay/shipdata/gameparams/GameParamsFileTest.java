package com.shinoaki.wowsreplay.shipdata.gameparams;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** GameParamsFile：真实样本（存在才跑）+ 空文件/非 zlib 异常。 */
class GameParamsFileTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    /** 临时目录放在模块 target/ 下（项目根内）。 */
    static Path tempDir() throws IOException {
        Path base = Path.of("target");
        Files.createDirectories(base);
        return Files.createTempDirectory(base, "gp-file-test-");
    }

    @Test
    void readsRealSample() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        assertEquals(17_424_739L, content.fileBytes());
        assertTrue(content.inflatedBytes() > 90_000_000L, "inflated=" + content.inflatedBytes());
        assertEquals(0x80, content.pickle()[0] & 0xFF);
        assertEquals(0x02, content.pickle()[1] & 0xFF);
    }

    @Test
    void rejectsMissingEmptyAndNonZlib() throws Exception {
        Path dir = tempDir();
        assertThrows(GameParamsFormatException.class, () -> GameParamsFile.read(dir.resolve("nope.data")));

        Path empty = dir.resolve("empty.data");
        Files.write(empty, new byte[0]);
        assertThrows(GameParamsFormatException.class, () -> GameParamsFile.read(empty));

        Path garbage = dir.resolve("garbage.data");
        Files.write(garbage, "not a gameparams file".getBytes());
        var e = assertThrows(GameParamsFormatException.class, () -> GameParamsFile.read(garbage));
        assertTrue(e.getMessage().contains("inflate"), e.getMessage());
    }

    @Test
    void roundTripsReverseAndZlib() throws Exception {
        Path dir = tempDir();
        byte[] payload = "hello game params".getBytes();
        var deflater = new Deflater();
        deflater.setInput(payload);
        deflater.finish();
        byte[] compressed = new byte[64];
        int n = deflater.deflate(compressed);
        deflater.end();
        byte[] fileBytes = new byte[n];
        for (int i = 0; i < n; i++) fileBytes[i] = compressed[n - 1 - i]; // reverse
        Path f = dir.resolve("GameParams_py2.data");
        Files.write(f, fileBytes);

        var content = GameParamsFile.read(f);
        assertEquals(payload.length, content.inflatedBytes());
        assertEquals("hello game params", new String(content.pickle()));
    }
}
