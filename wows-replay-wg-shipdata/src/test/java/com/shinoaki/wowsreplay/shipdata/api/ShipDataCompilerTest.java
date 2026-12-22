package com.shinoaki.wowsreplay.shipdata.api;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.Manifest;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P4：ShipDataCompiler.compile 真实 15.10 端到端（06 §6 / 08 §3.4）。
 * 真实样本缺失时整类 skip。
 */
class ShipDataCompilerTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final String TIANJIN_ID = "3540956368";

    static Path tmp;
    static Path out;
    static CompileReport report;
    static Manifest manifest;

    @BeforeAll
    static void compileOnce() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        tmp = Files.createTempDirectory("shipdata-p4-test-");
        out = tmp.resolve("out");
        report = ShipDataCompiler.compile(new CompileOptions(SAMPLE, out));
        manifest = JsonMapper.fromJson(Files.readString(out.resolve("manifest.json")), Manifest.class);
    }

    @AfterAll
    static void cleanup() throws IOException {
        if (tmp != null) deleteTree(tmp);
    }

    // ── 成功路径 ────────────────────────────────────────────────────────────

    @Test
    void fullCompileWritesContract() throws Exception {
        assertEquals(24496, report.counts().entities());
        assertEquals(1246, report.counts().ships());
        assertEquals(1246, report.counts().shipFiles());
        assertEquals(8, report.counts().metaTables());
        assertEquals(report.counts(), manifest.counts());
        assertEquals(report.version(), manifest.version());
        assertEquals(Manifest.SCHEMA, manifest.schema());
        assertNull(manifest.partial());
        assertNull(manifest.partialOnly());

        assertEquals("GameParams.data", manifest.source().fileName());
        assertEquals(17424739L, manifest.source().bytes());
        assertEquals(64, manifest.source().sha256().length());
        assertEquals(2, manifest.source().pickleProtocol());
        assertNotNull(manifest.source().modifiedAt());

        // 目录结构：out/ 只有 manifest.json + ships/ + meta/
        try (var c = Files.list(out)) {
            assertEquals(List.of("manifest.json", "meta", "ships"), c.map(p -> p.getFileName().toString())
                    .filter(n -> !n.startsWith(".partial-")) // only 产物在 .partial-*/，不属正式 out 契约
                    .sorted().toList());
        }
        assertEquals(1246, countFiles(out.resolve("ships")));
        assertEquals(8, countFiles(out.resolve("meta")));
        assertTrue(Files.isRegularFile(out.resolve("ships").resolve(TIANJIN_ID + ".json")));
        for (var f : List.of("ships-index", "equipment", "signals", "talents", "commanders",
                "skill-grid", "modifier-meta", "tech-tree")) {
            assertTrue(Files.isRegularFile(out.resolve("meta").resolve(f + ".json")), f);
        }

        // 报告 / manifest 同源
        assertEquals(report.warnings(), manifest.warnings());
        assertEquals(report.counts().warnings(), report.warnings().size());
        assertEquals(report.unknownModifiers(), manifest.report().unknownModifiers());
        assertEquals(17, report.unknownModifiers().size());
        assertEquals(report.version(), manifest.version());
        assertNotNull(manifest.meta().shipsIndex());
        assertNotNull(manifest.meta().techTree());

        // timings 键齐全
        assertEquals(List.of("decode", "index", "ships", "meta", "write"), new ArrayList<>(report.timings().keySet()));
        assertTrue(report.timings().values().stream().allMatch(v -> v != null && v >= 0));

        // outputBytes == 落盘总字节（ships + meta + manifest）
        assertEquals(sumBytes(out), report.outputBytes());

        // report 的审计计数
        assertEquals(0, manifest.report().stockFallbacks());
        assertEquals(0, manifest.report().missingComponents());
        assertFalse(manifest.report().unknownEntityTypes().isEmpty());
    }

    @Test
    void sampleShipVoIsComplete() throws Exception {
        String json = Files.readString(out.resolve("ships").resolve(TIANJIN_ID + ".json"));
        ShipVo vo = JsonMapper.fromJson(json, ShipVo.class);

        assertEquals(ShipVo.SCHEMA, vo.schema());
        assertEquals(3540956368L, vo.id());
        assertEquals("PZSC719", vo.index());
        assertEquals("@IDS_PZSC719", vo.name());
        assertEquals(9, vo.tier());
        assertEquals("special", vo.group());
        assertEquals("Cruiser", vo.species());
        assertEquals("Pan_Asia", vo.nation());
        assertEquals(Boolean.TRUE, vo.isPaperShip());
        assertEquals(18000L, vo.cost().gold());

        assertNotNull(vo.blueprint());
        assertEquals(50500.0, vo.blueprint().durability().health(), 1e-9);
        assertNotNull(vo.blueprint().artillery());

        // modules：只有有数据的槽位；option.name 带 @
        assertEquals(List.of("hull", "engine", "artillery", "fireControl"),
                vo.modules().slots().stream().map(ShipVo.Slot::slot).toList());
        var hull = vo.modules().slots().get(0);
        assertEquals(hull.options().get(0).key(), hull.baseline());
        assertTrue(hull.options().get(0).name().startsWith("@IDS_"));

        // stats.stock.rows：TtxStat 声明顺序、非空；derived 核心项
        assertTrue(vo.stats().stock().rows().size() > 30);
        assertEquals("Health", vo.stats().stock().rows().get(0).stat());
        assertTrue(vo.stats().stock().derived().stream().anyMatch(r -> r.stat().equals("MainBatteryDamagePerMinute")));

        // view：sections → blocks → rows；不含调试字段
        assertNotNull(vo.view());
        assertFalse(vo.view().sections().isEmpty());
        var first = vo.view().sections().get(0);
        assertEquals("durability", first.key());
        assertTrue(first.blocks().get(0).rows().get(0).key().equals("Health"));
        assertFalse(first.blocks().get(0).rows().get(0).labelKey().startsWith("@"));

        // extras.hull：tonnage + size → length/width/height
        assertNotNull(vo.extras());
        assertEquals(21882, vo.extras().hull().tonnage());
        assertEquals(218.0, vo.extras().hull().length(), 1e-9);
        assertEquals(23.0, vo.extras().hull().width(), 1e-9);
        assertEquals(30.0, vo.extras().hull().height(), 1e-9);

        // 原始 JSON：isPaperShip 固定键名；NON_NULL 生效（没有 null 值）
        JsonNode tree = JsonMapper.readTree(json);
        assertTrue(tree.has("isPaperShip"));
        assertFalse(tree.has("paperShip"));
        assertFalse(json.contains(":null"));
    }

    @Test
    void recompileIsByteIdenticalExceptCompiledAt() throws Exception {
        Map<String, String> before = hashTree(out, true);
        CompileReport second = ShipDataCompiler.compile(new CompileOptions(SAMPLE, out));
        Map<String, String> after = hashTree(out, true);
        assertEquals(before.keySet(), after.keySet());
        assertEquals(before, after, "除 manifest.compiledAt 外字节级一致");
        assertEquals(report.counts(), second.counts());
        assertEquals(report.warnings(), second.warnings());
    }

    // ── only / partial ─────────────────────────────────────────────────────

    @Test
    void onlyWritesPartialDirAndLeavesFullOutputUntouched() throws Exception {
        byte[] manifestBefore = Files.readAllBytes(out.resolve("manifest.json"));
        CompileReport r = ShipDataCompiler.compile(
                new CompileOptions(SAMPLE, out, null, List.of("PZSC719"), false));

        Path partial = out.resolve(".partial-PZSC719");
        assertTrue(Files.isDirectory(partial));
        Manifest pm = JsonMapper.fromJson(Files.readString(partial.resolve("manifest.json")), Manifest.class);
        assertEquals(Boolean.TRUE, pm.partial());
        assertEquals(List.of("PZSC719"), pm.partialOnly());
        assertEquals(1, pm.counts().shipFiles());
        assertEquals(1246, pm.counts().ships());
        assertEquals(8, pm.counts().metaTables());
        assertEquals(1, countFiles(partial.resolve("ships")));
        assertTrue(Files.isRegularFile(partial.resolve("ships").resolve(TIANJIN_ID + ".json")));

        // 正式 out 的 manifest 未被覆盖
        assertEquals(sha256(manifestBefore), sha256(Files.readAllBytes(out.resolve("manifest.json"))));
        assertEquals(r.counts().shipFiles(), 1);
    }

    @Test
    void onlyUnknownSelectorWarnsNotFails() throws Exception {
        Path o = tmp.resolve("out-unknown-selector");
        CompileReport r = ShipDataCompiler.compile(
                new CompileOptions(SAMPLE, o, null, List.of("NO_SUCH_SHIP"), false));
        assertEquals(0, r.counts().shipFiles());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("NO_SUCH_SHIP")));
        assertTrue(Files.isDirectory(o.resolve(".partial-NO_SUCH_SHIP").resolve("ships")));
    }

    @Test
    void prettyChangesWhitespaceOnly() throws Exception {
        Path o = tmp.resolve("out-pretty");
        ShipDataCompiler.compile(new CompileOptions(SAMPLE, o, "15.10.0", List.of("PZSC719"), true));
        String pretty = Files.readString(o.resolve(".partial-PZSC719").resolve("ships").resolve(TIANJIN_ID + ".json"));
        assertTrue(pretty.contains("\n"));
        JsonNode a = JsonMapper.readTree(pretty);
        JsonNode b = JsonMapper.readTree(Files.readString(out.resolve("ships").resolve(TIANJIN_ID + ".json")));
        assertEquals(b, a, "pretty 只改缩进（解析后结构相等）");
        Manifest m = JsonMapper.fromJson(Files.readString(o.resolve(".partial-PZSC719").resolve("manifest.json")), Manifest.class);
        assertEquals("15.10.0", m.version());
    }

    // ── 失败路径 ───────────────────────────────────────────────────────────

    @Test
    void missingInputIsInputKindAndLeavesOutputIntact() throws Exception {
        String manifestBefore = sha256(Files.readAllBytes(out.resolve("manifest.json")));
        ShipDataException e = assertThrows(ShipDataException.class,
                () -> ShipDataCompiler.compile(new CompileOptions(tmp.resolve("nope.data"), out)));
        assertEquals(ShipDataException.Kind.INPUT, e.kind());
        assertEquals(manifestBefore, sha256(Files.readAllBytes(out.resolve("manifest.json"))));
        assertNoResidualTempDirs(out);
    }

    @Test
    void garbageInputIsInputKind() throws Exception {
        Path junk = tmp.resolve("junk.data");
        Files.writeString(junk, "this is not a GameParams file");
        ShipDataException e = assertThrows(ShipDataException.class,
                () -> ShipDataCompiler.compile(new CompileOptions(junk, tmp.resolve("out-junk"))));
        assertEquals(ShipDataException.Kind.INPUT, e.kind());
    }

    @Test
    void outAsRegularFileIsOutputKind() throws Exception {
        Path f = tmp.resolve("out-is-file");
        Files.writeString(f, "x");
        ShipDataException e = assertThrows(ShipDataException.class,
                () -> ShipDataCompiler.compile(new CompileOptions(SAMPLE, f)));
        assertEquals(ShipDataException.Kind.OUTPUT, e.kind());
    }

    // ── 崩溃恢复 ───────────────────────────────────────────────────────────

    @Test
    void leftoverStagingAndOldDirsAreCleaned() throws Exception {
        Path staging = out.resolve(".staging-crash-test");
        Files.createDirectories(staging.resolve("ships"));
        Files.writeString(staging.resolve("manifest.json"), "{}");
        Files.writeString(staging.resolve("ships").resolve("bad.json"), "{}");
        Path old = out.resolve(".old-crash-test");
        Files.createDirectories(old.resolve("meta"));
        Files.writeString(old.resolve("meta").resolve("backup.json"), "{}");

        CompileReport r = ShipDataCompiler.compile(new CompileOptions(SAMPLE, out, null, List.of("PZSC719"), false));
        assertEquals(1, r.counts().shipFiles());

        try (var c = Files.list(out)) {
            assertTrue(c.noneMatch(p -> p.getFileName().toString().startsWith(".staging-")
                    || p.getFileName().toString().startsWith(".old-")));
        }
        assertTrue(Files.isRegularFile(out.resolve("manifest.json")));
        assertEquals(1246, countFiles(out.resolve("ships")));
    }

    // ── helpers ────────────────────────────────────────────────────────────

    static void assertNoResidualTempDirs(Path dir) throws IOException {
        try (var c = Files.list(dir)) {
            assertTrue(c.noneMatch(p -> p.getFileName().toString().startsWith(".staging-")
                    || p.getFileName().toString().startsWith(".old-")));
        }
    }

    static long countFiles(Path dir) throws IOException {
        try (var c = Files.list(dir)) {
            return c.filter(Files::isRegularFile).count();
        }
    }

    static long sumBytes(Path dir) throws IOException {
        try (var w = Files.walk(dir)) {
            return w.filter(Files::isRegularFile)
                    .filter(p -> !dir.relativize(p).getName(0).toString().startsWith(".")) // 不算 .partial-* 等内部目录
                    .mapToLong(p -> {
                        try {
                            return Files.size(p);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }).sum();
        }
    }

    /** 所有文件 sha256 → 名字排序；skipManifestTime=true 时把 manifest.compiledAt 抹掉再哈希。 */
    static Map<String, String> hashTree(Path dir, boolean skipManifestTime) throws Exception {
        var m = new TreeMap<String, String>();
        try (var w = Files.walk(dir)) {
            for (Path p : w.filter(Files::isRegularFile).sorted().toList()) {
                String rel = dir.relativize(p).toString().replace('\\', '/');
                byte[] bytes = Files.readAllBytes(p);
                if (skipManifestTime && rel.equals("manifest.json")) {
                    ObjectNode node = (ObjectNode) JsonMapper.readTree(bytes);
                    node.remove("compiledAt");
                    bytes = JsonMapper.toJson(node).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                m.put(rel, sha256(bytes));
            }
        }
        return m;
    }

    static String sha256(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    static void deleteTree(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) return;
        try (var w = Files.walk(dir)) {
            for (Path p : w.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
