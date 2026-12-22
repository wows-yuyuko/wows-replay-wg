package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.build.Build;
import com.shinoaki.wowsreplay.shipdata.build.BuildEffects;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P5 全量对拍（四）：**带 modifier 的完整卡** —— 8 个真实 build（modernization / skill）下，
 * 整张 {@code ShipStats}（含 consumables）与全部 derived 行 == Rust golden。
 *
 * <p>金样本 {@code /golden/p5-builds.json.gz}：golden-gen 用 wows-ship-stats 的
 * {@code Build}.effects() → {@code EffectiveModifiers} → {@code stats()} + {@code Derivation} 产出。
 * 场景见 golden 的 {@code ship / modernizations / skills}（都是 GameParams 里的真实 key）。</p>
 *
 * <p>Rust {@code Build} 只吃 skills + modernizations（没有 signals / talents 模型）→ 场景不含信号旗；
 * 信号旗只留在 P3 的手算锚点里。</p>
 */
class P5BuildGoldenTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final String GOLDEN_RESOURCE = "/golden/p5-builds.json.gz";
    static final double REL = 1e-4;

    static GameParamsIndex index;
    static JsonNode goldenBuilds;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
        try (InputStream in = P5BuildGoldenTest.class.getResourceAsStream(GOLDEN_RESOURCE)) {
            assertTrue(in != null, "resource missing: " + GOLDEN_RESOURCE);
            try (GZIPInputStream gz = new GZIPInputStream(in)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(1 << 20);
                gz.transferTo(buf);
                goldenBuilds = JsonMapper.readTree(buf.toByteArray()).get("builds");
            }
        }
    }

    static List<String> strings(JsonNode arr) {
        var out = new ArrayList<String>();
        for (JsonNode n : arr) out.add(n.asText());
        return out;
    }

    @Test
    void allBuildScenariosMatchRustGolden() throws Exception {
        var failures = new ArrayList<String>();
        int scenarios = 0;
        int derivedRows = 0;
        int cards = 0;

        for (var e : goldenBuilds.properties()) {
            String id = e.getKey();
            JsonNode g = e.getValue();
            String shipName = g.get("ship").asText();
            Ship ship = ShipMapper.toShip(index.byName(shipName), index, new Fields(new ArrayList<>()));
            Build build = new Build(Selection.stock(ship), strings(g.get("modernizations")),
                    strings(g.get("skills")), List.of(), List.of(), false, 100);

            BuildEffects fx = BuildEffects.resolve(ship, build, index);
            scenarios++;
            if (!fx.unknownModifiers().isEmpty()) failures.add(id + ": unknownModifiers " + fx.unknownModifiers());
            if (!fx.activeConditions().isEmpty()) failures.add(id + ": activeConditions " + fx.activeConditions());
            if (g.get("mergesFireZones").asBoolean() != fx.mergesFireZones()) failures.add(id + ": mergesFireZones");

            ShipStats stats = Orchestrator.shipStats(ship, build.selection(), fx.bundle(), ship.tier(), index);
            JsonNode gs = g.get("stats");

            // ── 1) 整张 ShipStats（除 consumables 子树）逐字段 ────────────────
            Map<String, JsonNode> exp = new TreeMap<>();
            GoldenSamplesTest.flatten(gs, "", exp);
            exp.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));
            GoldenSamplesTest.normalizeExpected(exp);

            Map<String, JsonNode> act = new TreeMap<>();
            GoldenSamplesTest.flatten(GoldenSamplesTest.snakeCaseTree(JsonMapper.toTree(stats)), "", act);
            act.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));

            if (!exp.keySet().equals(act.keySet())) {
                var missing = new TreeSet<>();
                for (var k : exp.keySet()) if (!act.containsKey(k)) missing.add(k);
                var extra = new TreeSet<>();
                for (var k : act.keySet()) if (!exp.containsKey(k)) extra.add(k);
                failures.add(id + ": 字段集合 missing=" + missing + " extra=" + extra);
            } else {
                for (var en : exp.entrySet()) {
                    try {
                        GoldenSamplesTest.assertLeafEquals(id + " " + en.getKey(), en.getValue(), act.get(en.getKey()));
                    } catch (AssertionError err) {
                        failures.add(err.getMessage());
                    }
                }
            }

            // ── 2) derived 全行 ────────────────────────────────────────────
            List<DerivedRow> rows = Derived.core(ship, build.selection(), stats, fx.bundle(),
                    Derived.StockRanges.fromStockCard(stats), index, fx.mergesFireZones(), null);
            Map<String, Double> got = new LinkedHashMap<>();
            for (DerivedRow row : rows) {
                String key = row.stat().name() + "|" + (row.qualifier() == null ? "" : row.qualifier())
                        + "|" + row.unit().wire() + "|" + (row.consumable() == null ? "" : row.consumable());
                if (got.put(key, row.value()) != null) failures.add(id + ": duplicate derived key " + key);
            }
            Map<String, Double> want = new LinkedHashMap<>();
            for (JsonNode r : g.get("derived")) {
                String key = r.get(0).asText() + "|" + (r.get(1).isNull() ? "" : r.get(1).asText())
                        + "|" + r.get(3).asText() + "|" + (r.get(4).isNull() ? "" : r.get(4).asText());
                want.put(key, r.get(2).asDouble());
            }
            derivedRows += got.size();
            if (!want.keySet().equals(got.keySet())) {
                var missing = new TreeSet<String>();
                for (var k : want.keySet()) if (!got.containsKey(k)) missing.add(k);
                var extra = new TreeSet<String>();
                for (var k : got.keySet()) if (!want.containsKey(k)) extra.add(k);
                failures.add(id + ": derived 集合 missing=" + missing + " extra=" + extra);
            } else {
                for (var en : want.entrySet()) {
                    double w = en.getValue(), a = got.get(en.getKey());
                    double scale = Math.max(1.0, Math.max(Math.abs(w), Math.abs(a)));
                    if (Math.abs(w - a) > REL * scale) failures.add(id + " derived " + en.getKey() + ": rust=" + w + " java=" + a);
                }
            }

            // ── 3) consumables（modifier 折叠后的卡）───────────────────────
            JsonNode ec = gs.get("consumables");
            var gotC = stats.consumables();
            if (ec == null || gotC == null || ec.size() != gotC.size()) {
                failures.add(id + ": consumable count " + (gotC == null ? "null" : gotC.size()) + " vs " + (ec == null ? "null" : ec.size()));
            } else {
                for (int i = 0; i < ec.size(); i++) {
                    JsonNode gi = ec.get(i);
                    JsonNode st = gi.get("stats");
                    var c = gotC.get(i);
                    String tag = id + " " + gi.get("label").asText();
                    try {
                        assertEquals(gi.get("label").asText(), c.type(), tag + ": label");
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
                    }
                }
                cards += gotC.size();
            }
        }

        assertEquals(8, scenarios, "build scenarios");
        assertEquals(8, goldenBuilds.size(), "golden build scenarios");
        assertTrue(derivedRows > 250, "derivedRows " + derivedRows);
        assertTrue(cards > 20, "consumable cards " + cards);
        assertTrue(failures.isEmpty(), () -> "build golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(30, failures.size()))));
    }
}
