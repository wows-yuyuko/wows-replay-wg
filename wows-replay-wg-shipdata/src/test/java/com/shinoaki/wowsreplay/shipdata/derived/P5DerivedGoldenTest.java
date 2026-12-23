package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.api.CompileOptions;
import com.shinoaki.wowsreplay.shipdata.api.ShipDataCompiler;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.UpstreamFirstComponent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P5 全量对拍：wows-toolkit（Rust）15.10 的参考输出 vs Java 产物，全部 1246 船：
 * <ul>
 *   <li>{@code Derivation::rows()}（coverage=None）→ 40650 行派生值 == {@code stats.stock.derived}；</li>
 *   <li>{@code anti_air(...).priority_sector} → 1131 船的防空优先扇区 == {@code ShipVo.prioritySector}。</li>
 * </ul>
 *
 * <p>金样本：{@code src/test/resources/golden/p5-derived.json.gz}，由 temp/wt-min/golden-gen
 * 调 Rust 参考实现生成（配方见 08 §3.2）。derived 行格式 {@code [stat, qualifier, value, unit, consumable]}，
 * 按 {@code stat|qualifier|unit|consumable} 建 key（与 GoldenSamplesTest 同口径）。</p>
 */
class P5DerivedGoldenTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final String GOLDEN_RESOURCE = "/golden/p5-derived.json.gz";
    static final double REL = 1e-4;

    static Path tmp;
    static Path out;
    static JsonNode golden;
    /** golden 里鱼雷 / 主炮取错组件的船（ship index），见 {@link UpstreamFirstComponent}。 */
    static Set<String> wrongTorpedoes;
    static Set<String> wrongGuns;

    @BeforeAll
    static void compileOnce() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        golden = golden();
        tmp = Files.createTempDirectory("shipdata-p5-golden-");
        out = tmp.resolve("out");
        ShipDataCompiler.compile(new CompileOptions(SAMPLE, out));
        var params = GameParamsIndex.build(GameParamsRoot.baseDict(
                GameParamsPickleReader.read(GameParamsFile.read(SAMPLE).pickle()).value()), new ArrayList<>());
        wrongTorpedoes = shipIndexes(params, "torpedoes");
        wrongGuns = shipIndexes(params, "artillery");
    }

    @AfterAll
    static void cleanup() throws IOException {
        deleteTree(tmp);
    }

    @Test
    void allShipsDerivedRowsMatchRustGolden() throws Exception {
        JsonNode goldenShips = golden.get("ships");
        assertTrue(goldenShips != null && goldenShips.isObject(), "golden.ships missing");

        // index → golden 行（rust 名 = <index>_<...>；prefix 在整个样本里唯一）
        var byPrefix = new HashMap<String, JsonNode>();
        for (var e : goldenShips.properties()) {
            String name = e.getKey();
            String prefix = name.contains("_") ? name.substring(0, name.indexOf('_')) : name;
            byPrefix.put(prefix, e.getValue());
        }

        var failures = new ArrayList<String>();
        int ships = 0;
        int rows = 0;
        for (Path f : shipFiles()) {
            JsonNode vo = JsonMapper.readTree(Files.readAllBytes(f));
            String index = vo.get("index").asText();
            JsonNode expected = byPrefix.get(index);
            if (expected == null) {
                failures.add(index + ": golden 缺少该船");
                continue;
            }
            ships++;
            JsonNode derived = vo.get("stats").get("stock").get("derived");
            Map<String, Double> got = new LinkedHashMap<>();
            for (JsonNode row : derived) {
                String key = key(row.get("stat").asText(), text(row.get("qualifier")),
                        row.get("unit").asText(), text(row.get("consumable")));
                if (got.put(key, row.get("value").asDouble()) != null) {
                    failures.add(index + ": duplicate derived key " + key);
                }
            }
            Map<String, Double> exp = new LinkedHashMap<>();
            for (JsonNode r : expected) {
                String k = key(r.get(0).asText(), text(r.get(1)), r.get(3).asText(), text(r.get(4)));
                if (exp.put(k, r.get(2).asDouble()) != null) failures.add(index + ": golden duplicate key " + k);
            }
            rows += got.size();
            if (wrongTorpedoes.contains(index)) dropRows("Torpedo", exp, got);
            if (wrongGuns.contains(index)) {
                dropRows("MainBattery", exp, got);
                dropRows("FiresPerMinute", exp, got);
            }
            for (String k : exp.keySet()) if (!got.containsKey(k)) failures.add(index + ": 缺行 " + k);
            for (String k : got.keySet()) if (!exp.containsKey(k)) failures.add(index + ": 多行 " + k);
            for (String k : exp.keySet()) {
                if (!got.containsKey(k)) continue;
                double e = exp.get(k), a = got.get(k);
                double scale = Math.max(1.0, Math.max(Math.abs(e), Math.abs(a)));
                if (Math.abs(e - a) > REL * scale) failures.add(index + " " + k + ": rust=" + e + " java=" + a);
            }
        }
        assertEquals(1246, ships, "ship count");
        assertEquals(40650, rows, "derived rows");
        assertEquals(1246, byPrefix.size(), "golden ship count");
        assertTrue(failures.isEmpty(), () -> "derived 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(20, failures.size()))));
    }

    @Test
    void allShipsPrioritySectorMatchRustGolden() throws Exception {
        JsonNode goldenSector = golden.get("prioritySector");
        assertTrue(goldenSector != null && goldenSector.isObject(), "golden.prioritySector missing");

        var byPrefix = new HashMap<String, JsonNode>();
        for (var e : goldenSector.properties()) {
            String name = e.getKey();
            byPrefix.put(name.contains("_") ? name.substring(0, name.indexOf('_')) : name, e.getValue());
        }

        var failures = new ArrayList<String>();
        int matched = 0;
        int javaCount = 0;
        for (Path f : shipFiles()) {
            JsonNode vo = JsonMapper.readTree(Files.readAllBytes(f));
            String index = vo.get("index").asText();
            JsonNode e = byPrefix.get(index);
            JsonNode a = vo.get("prioritySector");
            boolean hasA = a != null && !a.isNull();
            if (hasA) javaCount++;
            if (e == null && !hasA) continue;
            if (e == null) {
                failures.add(index + ": Java 有 prioritySector 而 Rust 无");
                continue;
            }
            if (!hasA) {
                failures.add(index + ": Rust 有 prioritySector 而 Java 无");
                continue;
            }
            matched++;
            String[] fields = {"instantDamage", "strength", "duration", "cooldown"};
            for (int i = 0; i < 4; i++) {
                JsonNode ej = e.get(i), aj = a.get(fields[i]);
                boolean en = ej == null || ej.isNull();
                boolean an = aj == null || aj.isNull();
                if (en || an) {
                    if (en != an) failures.add(index + "." + fields[i] + ": rust=" + ej + " java=" + aj);
                    continue;
                }
                double ev = ej.asDouble(), av = aj.asDouble();
                double scale = Math.max(1.0, Math.max(Math.abs(ev), Math.abs(av)));
                if (Math.abs(ev - av) > REL * scale) {
                    failures.add(index + "." + fields[i] + ": rust=" + ev + " java=" + av);
                }
            }
        }
        assertEquals(1131, byPrefix.size(), "golden prioritySector ships");
        assertEquals(1131, javaCount, "java prioritySector ships");
        assertEquals(1131, matched, "matched prioritySector ships");
        assertTrue(failures.isEmpty(), () -> "prioritySector 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(20, failures.size()))));
    }

    private static Set<String> shipIndexes(GameParamsIndex params, String weapon) {
        return UpstreamFirstComponent.wrongShips(params, weapon).stream()
                .map(name -> params.byName(name).index()).collect(Collectors.toSet());
    }

    private static void dropRows(String statPrefix, Map<String, Double> exp, Map<String, Double> got) {
        exp.keySet().removeIf(k -> k.startsWith(statPrefix));
        got.keySet().removeIf(k -> k.startsWith(statPrefix));
    }

    static java.util.List<Path> shipFiles() throws IOException {
        try (var s = Files.list(out.resolve("ships"))) {
            return s.sorted().toList();
        }
    }

    static JsonNode golden() throws IOException {
        try (InputStream in = P5DerivedGoldenTest.class.getResourceAsStream(GOLDEN_RESOURCE)) {
            assertTrue(in != null, "resource missing: " + GOLDEN_RESOURCE);
            try (GZIPInputStream gz = new GZIPInputStream(in)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(4 << 20);
                gz.transferTo(buf);
                return JsonMapper.readTree(buf.toByteArray());
            }
        }
    }

    static String text(JsonNode n) {
        return n == null || n.isNull() ? "" : n.asText();
    }

    static String key(String stat, String qualifier, String unit, String consumable) {
        return stat + "|" + qualifier + "|" + unit + "|" + consumable;
    }

    static void deleteTree(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) return;
        try (var w = Files.walk(dir)) {
            for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
