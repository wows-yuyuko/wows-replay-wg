package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P5 全量对拍（二）：全部 1246 船的整张 {@code ShipStats}（非 consumables 子树）逐字段 == Rust golden。
 *
 * <p>金样本 {@code src/test/resources/golden/p5-stats.json.gz} 是 Rust
 * {@code ship_stats_stock} 的 serde 输出（与 P2 8 船 golden 同形）。consumables 子树的形状不同，
 * 不在本测试的 flatten 比较内（8 船由 {@link GoldenSamplesTest} 比；全量 consumables 另见
 * {@link #allShipsConsumablesMatchRustGolden()}）。</p>
 */
class P5FullStatsGoldenTest {

    /**
     * 已知且已解释的偏差（3 艘测试船）：它们的 hull detection=0 且无 mounts → Rust 的 hull_upgrades 为空 →
     * vehicle.armor() 回退到不存在的 "A_Hull" → armor=null；Java 用选中 hull 的 armor 表（全 0 → 默认 6/6）。
     * 保留 Java 的值，本项不参与 golden 比较。
     */
    static final java.util.Set<String> RUST_ARMOR_NULL_SHIPS = java.util.Set.of(
            "PXSA001_Invisible_Air_Enemy_1", "PXSA002_Invisible_Air_Ally_1", "PXSX033_Dyck");

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final String GOLDEN_RESOURCE = "/golden/p5-stats.json.gz";

    static GameParamsIndex index;
    static JsonNode statsGolden;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
        statsGolden = golden().get("stats");
    }

    static JsonNode golden() throws IOException {
        try (InputStream in = P5FullStatsGoldenTest.class.getResourceAsStream(GOLDEN_RESOURCE)) {
            assertTrue(in != null, "resource missing: " + GOLDEN_RESOURCE);
            try (GZIPInputStream gz = new GZIPInputStream(in)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(4 << 20);
                gz.transferTo(buf);
                return JsonMapper.readTree(buf.toByteArray());
            }
        }
    }

    @Test
    void allShipsFullStatsFieldsMatchRustGolden() throws Exception {
        int ships = 0;
        var failures = new ArrayList<String>();
        var wrongGuns = UpstreamFirstComponent.wrongShips(index, "artillery");
        var wrongTorpedoes = UpstreamFirstComponent.wrongShips(index, "torpedoes");
        for (var p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship s;
            try {
                s = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            } catch (RuntimeException e) {
                failures.add(p.name() + ": ShipMapper " + e);
                continue;
            }
            ShipStats stats;
            try {
                stats = Orchestrator.shipStats(s, index);
            } catch (RuntimeException e) {
                failures.add(p.name() + ": Orchestrator " + e);
                continue;
            }
            JsonNode expected = statsGolden.get(p.name());
            if (expected == null) {
                failures.add(p.name() + ": golden 缺该船");
                continue;
            }
            ships++;

            Map<String, JsonNode> exp = new TreeMap<>();
            GoldenSamplesTest.flatten(expected, "", exp);
            exp.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));
            GoldenSamplesTest.normalizeExpected(exp);

            Map<String, JsonNode> act = new TreeMap<>();
            GoldenSamplesTest.flatten(GoldenSamplesTest.snakeCaseTree(JsonMapper.toTree(stats)), "", act);
            act.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));
            GoldenSamplesTest.dropOwnFields(exp, act);

            if (RUST_ARMOR_NULL_SHIPS.contains(p.name())) {
                exp.keySet().removeIf(k -> k.equals("armor") || k.startsWith("armor."));
                act.keySet().removeIf(k -> k.equals("armor") || k.startsWith("armor."));
            }

            if (wrongGuns.contains(p.name())) dropSubtree("artillery", exp, act);
            if (wrongTorpedoes.contains(p.name())) dropSubtree("torpedoes", exp, act);

            String label = p.name() + ": ";
            if (!exp.keySet().equals(act.keySet())) {
                var missing = new TreeMap<String, JsonNode>();
                for (var k : exp.keySet()) if (!act.containsKey(k)) missing.put(k, exp.get(k));
                var extra = new TreeMap<String, JsonNode>();
                for (var k : act.keySet()) if (!exp.containsKey(k)) extra.put(k, act.get(k));
                failures.add(label + "字段集合不一致 missing=" + missing.keySet() + " extra=" + extra.keySet());
                continue;
            }
            for (var e : exp.entrySet()) {
                try {
                    GoldenSamplesTest.assertLeafEquals(label + e.getKey(), e.getValue(), act.get(e.getKey()));
                } catch (AssertionError err) {
                    failures.add(err.getMessage());
                    if (failures.size() > 30) break;
                }
            }
            if (failures.size() > 30) break;
        }
        assertEquals(1246, ships, "ship count");
        assertEquals(1246, statsGolden.size(), "golden ship count");
        assertTrue(failures.isEmpty(), () -> "全量 stats 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(30, failures.size()))));
    }

    private static void dropSubtree(String root, Map<String, JsonNode> exp, Map<String, JsonNode> act) {
        exp.keySet().removeIf(k -> k.equals(root) || k.startsWith(root + "."));
        act.keySet().removeIf(k -> k.equals(root) || k.startsWith(root + "."));
    }

    /** 全量 consumables：沿用 8 船 golden 的逐字段断言，遍历 1246 船。 */
    @Test
    void allShipsConsumablesMatchRustGolden() throws Exception {
        int ships = 0;
        int cards = 0;
        var failures = new ArrayList<String>();
        for (var p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship s = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            ShipStats stats = Orchestrator.shipStats(s, index);
            JsonNode expected = statsGolden.get(p.name()).get("consumables");
            var got = stats.consumables();
            if (expected == null) {
                failures.add(p.name() + ": golden consumables 缺失");
                continue;
            }
            ships++;
            cards += got == null ? 0 : got.size();
            if (got == null || expected.size() != got.size()) {
                failures.add(p.name() + ": consumable count " + (got == null ? "null" : got.size()) + " vs " + expected.size());
                continue;
            }
            for (int i = 0; i < expected.size(); i++) {
                JsonNode e = expected.get(i);
                JsonNode st = e.get("stats");
                var c = got.get(i);
                String tag = p.name() + " " + e.get("label").asText();
                try {
                    assertEquals(e.get("label").asText(), c.type(), tag + ": label");
                    GoldenSamplesTest.assertNullableClose(tag + " reload_time", st.get("reload_time"), c.reloadTime());
                    GoldenSamplesTest.assertNullableClose(tag + " work_time", st.get("work_time"), c.workTime());
                    GoldenSamplesTest.assertNullableClose(tag + " preparation_time", st.get("preparation_time"), c.preparationTime());
                    GoldenSamplesTest.assertNullableClose(tag + " detection_radius", st.get("detection_radius"), c.detectionRadius());
                    GoldenSamplesTest.assertNullableClose(tag + " regeneration_hp_speed", st.get("regeneration_hp_speed"), c.regenerationHpSpeed());
                    GoldenSamplesTest.assertNullableClose(tag + " smoke_radius", st.get("smoke_radius"), c.smokeRadius());
                    GoldenSamplesTest.assertNullableClose(tag + " smoke_lifetime", st.get("smoke_lifetime"), c.smokeLifetime());
                    GoldenSamplesTest.assertNullableClose(tag + " fighters_count", st.get("fighters_count"), c.fightersCount());
                    GoldenSamplesTest.assertNullableClose(tag + " min_work_time", st.get("min_work_time"), c.minWorkTime());
                    GoldenSamplesTest.assertNullableClose(tag + " capacity_regen", st.get("capacity_regen"), c.capacityRegen());
                    GoldenSamplesTest.assertNullableClose(tag + " call_fighters_radius", st.get("call_fighters_radius"), c.callFightersRadius());
                    GoldenSamplesTest.assertNullableClose(tag + " call_fighters_time_delay", st.get("call_fighters_time_delay"), c.callFightersTimeDelay());
                    GoldenSamplesTest.assertNullableClose(tag + " call_fighters_time_from_heaven", st.get("call_fighters_time_from_heaven"), c.callFightersTimeFromHeaven());
                    GoldenSamplesTest.assertNullableClose(tag + " plane_regeneration_rate", st.get("plane_regeneration_rate"), c.planeRegenerationRate());
                    JsonNode charges = st.get("charges");
                    if (charges == null || charges.isNull()) {
                        assertNull(c.charges(), tag + ": charges 应为 null");
                    } else if (charges.isTextual()) {
                        assertEquals("Infinite", charges.asText());
                        assertEquals(-1, c.charges(), tag + ": 无限 charges = -1");
                    } else {
                        assertEquals(charges.get("Finite").asInt(), c.charges(), tag + ": charges");
                    }
                } catch (AssertionError err) {
                    failures.add(err.getMessage());
                    if (failures.size() > 30) break;
                }
            }
            if (failures.size() > 30) break;
        }
        assertEquals(1246, ships, "ship count");
        assertEquals(1246, statsGolden.size(), "golden ship count");
        assertTrue(failures.isEmpty(), () -> "全量 consumables 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(30, failures.size()))));
    }
}
