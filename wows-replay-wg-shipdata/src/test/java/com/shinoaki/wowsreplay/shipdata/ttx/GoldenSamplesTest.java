package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P2 金样本对照（wows-toolkit 15.10.0.0.13533378 输出，{@code src/test/resources/golden/*.json}）。
 *
 * <p>金样本由 {@code temp/golden-gen}（Rust，直接调用 wowsunpack 的 {@code ship_stats_stock} 与
 * wows-ship-stats 的 {@code Derivation}）生成。比较范围：整张 {@code ShipStats} 除 consumables（P5）外的
 * 全部字段 + derived 核心 9 项；数值容差 1e-4 相对（Rust f32 vs Java double）。</p>
 */
class GoldenSamplesTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final Path GOLDEN = Path.of("src", "test", "resources", "golden");
    static final double REL = 1e-4;

    /** 8 艘金样本：DD / 金币巡洋 paper / CV / 战列(B_Hull) / 重巡 / 潜艇 / B_Hull 战列 / 战列。 */
    static final List<String> SHIPS = List.of(
            "PASD013_Gearing_1945",
            "PZSC719_Tianjin",
            "PASA002_Bogue_1942",
            "PJSB010_Nagato_1944",
            "PGSC110_Hindenburg",
            "PASS210_Balao",
            "PASB210_Louisiana",
            "PJSB018_Yamato_1944");

    static GameParamsIndex index;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
    }

    static Ship ship(String name) {
        var warnings = new ArrayList<String>();
        Ship s = ShipMapper.toShip(index.byName(name), index, new Fields(warnings));
        assertTrue(warnings.isEmpty(), "ship map warnings for " + name + ": " + warnings);
        return s;
    }

    static JsonNode golden(String name) throws Exception {
        return JsonMapper.readTree(Files.readString(GOLDEN.resolve(name + ".json")));
    }

    @Test
    void goldenFilesCoverEightDistinctShips() {
        for (String name : SHIPS) {
            assertTrue(Files.isRegularFile(GOLDEN.resolve(name + ".json")), "missing golden " + name);
        }
    }

    @Test
    void allEightSamplesMatchGoldenStatsFieldByField() throws Exception {
        for (String name : SHIPS) {
            Ship s = ship(name);
            ShipStats stats = Orchestrator.shipStats(s, index);
            assertNotNull(stats, name);
            JsonNode expected = golden(name).get("stats");

            Map<String, JsonNode> exp = new TreeMap<>();
            flatten(expected, "", exp);
            exp.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));
            normalizeExpected(exp);

            Map<String, JsonNode> act = new TreeMap<>();
            flatten(snakeCaseTree(JsonMapper.toTree(stats)), "", act);
            act.keySet().removeIf(k -> k.equals("consumables") || k.startsWith("consumables["));

            String label = name + ": ";
            assertEquals(exp.keySet(), act.keySet(), label + "字段集合不一致");
            for (Map.Entry<String, JsonNode> e : exp.entrySet()) {
                assertLeafEquals(label + e.getKey(), e.getValue(), act.get(e.getKey()));
            }
        }
    }

    @Test
    void allEightSamplesMatchGoldenDerivedCore() throws Exception {
        for (String name : SHIPS) {
            Ship s = ship(name);
            ShipStats stats = Orchestrator.shipStats(s, index);
            Selection sel = Selection.stock(s);
            List<DerivedRow> ours = Derived.core(s, sel, stats, ModifierBundle.identity(),
                    Derived.StockRanges.fromStockCard(stats));

            JsonNode expected = golden(name).get("derived");
            assertTrue(expected != null && expected.isArray(), name + ": golden derived missing");
            Map<String, Double> exp = new LinkedHashMap<>();
            for (JsonNode row : expected) {
                exp.put(derivedKey(row.get("stat").asText(), row.get("qualifier"), row.get("unit").asText()),
                        row.get("value").asDouble());
            }
            Map<String, Double> got = new LinkedHashMap<>();
            for (DerivedRow row : ours) {
                String key = derivedKey(row.stat().name(), row.qualifier(), row.unit().wire());
                assertTrue(got.put(key, row.value()) == null, name + ": duplicate derived key " + key);
            }
            assertEquals(exp.keySet(), got.keySet(), name + ": derived keys differ");
            for (String k : exp.keySet()) {
                assertClose(name + " derived " + k, exp.get(k), got.get(k));
            }
        }
    }

    @Test
    void structuralAnchors() {
        // Gearing: 主炮 3 座×2 管 + 2 具鱼雷发射管（5 管/具）；无副炮。
        Ship gear = ship("PASD013_Gearing_1945");
        ShipStats g = Orchestrator.shipStats(gear, index);
        assertNotNull(g.artillery());
        assertEquals(3, g.artillery().gun().numGuns());
        assertEquals(2, g.artillery().gun().numBarrels());
        assertNotNull(g.torpedoes());
        assertEquals(2, g.torpedoes().launchers().size());
        assertNull(g.secondaries());
        assertEquals(0.0, g.durability().torpedoProtection(), 1e-9);

        // Tianjin: 金币/paper 巡洋，血 50500，sigma 2.05，有副炮无鱼雷。
        Ship tj = ship("PZSC719_Tianjin");
        assertTrue(tj.isPaperShip());
        ShipStats t = Orchestrator.shipStats(tj, index);
        assertEquals(50500.0, t.durability().health(), 1e-6);
        assertNotNull(t.secondaries());
        assertNull(t.torpedoes());
        double sigma = Orchestrator.artillerySigma(tj, Selection.stock(tj), ModifierBundle.identity());
        assertEquals(2.05, sigma, 1e-6);

        // ShipStats → emit.ShipVo.Blueprint：同单位、同值（P4 输出层可直接用）。
        var bp = t.toBlueprint();
        assertNotNull(bp);
        assertEquals(50500.0, bp.durability().health(), 1e-9);
        assertEquals(t.artillery().range(), bp.artillery().range(), 1e-9);
        assertEquals(t.artillery().shells().get(0).name(), bp.artillery().shells().get(0).name());
        assertEquals(t.secondaries().mounts().get(0).label(), bp.secondaries().mounts().get(0).label());
        assertEquals(t.visibility().seaDetection(), bp.visibility().seaDetection(), 1e-9);
        assertNull(bp.torpedoes());
        assertNull(bp.consumables());

        // Bogue: 航母，无 artillery/torpedoes/fireControl 槽；引擎组件名是 EngineDefault（非 A_Engine）。
        Ship bogue = ship("PASA002_Bogue_1942");
        ShipStats b = Orchestrator.shipStats(bogue, index);
        assertNull(b.artillery());
        assertNull(b.torpedoes());
        assertNotNull(b.secondaries());
        Components bc = ComponentsFactory.build(bogue);
        assertEquals("EngineDefault", bogue.upgradeInfo().slot("engine").baseline() == null ? null
                : bogue.upgradeInfo().slot("engine").options().get(0).componentNames("engine").get(0));
        assertEquals(1, bc.engines().size());
        assertNotNull(bc.engine(bogue.upgradeInfo().slot("engine").baseline()));

        // B_Hull 战列：Nagato 的 hull 槽有 A_Hull / B_Hull 两个选项（stock 是 A_Hull）。
        Ship nagato = ship("PJSB010_Nagato_1944");
        assertEquals(2, nagato.slot("hull").options().size());
        assertEquals("A_Hull", nagato.slot("hull").options().get(0).componentNames("hull").get(0));
        assertEquals("B_Hull", nagato.slot("hull").options().get(1).componentNames("hull").get(0));
        Components nc = ComponentsFactory.build(nagato);
        assertNotNull(nc.hull("PJUH611_Nagato_1941"));
        assertNotNull(nc.hull("PJUH612_Nagato_1944"));

        // Balao: 潜艇有 underwaterMobility + battery。
        ShipStats sub = Orchestrator.shipStats(ship("PASS210_Balao"), index);
        assertNotNull(sub.underwaterMobility());
        assertNotNull(sub.battery());
        assertEquals(240.0, sub.battery().capacity(), 1e-5);
    }

    // ── JSON 比较辅助 ──────────────────────────────────────────────────────────────────────

    static String derivedKey(String stat, JsonNode qualifier, String unit) {
        return stat + "|" + (qualifier == null || qualifier.isNull() ? "" : qualifier.asText()) + "|" + unit;
    }

    static String derivedKey(String stat, String qualifier, String unit) {
        return stat + "|" + (qualifier == null ? "" : qualifier) + "|" + unit;
    }

    static void flatten(JsonNode node, String prefix, Map<String, JsonNode> out) {
        if (node == null || node.isNull()) {
            out.put(prefix, node);
        } else if (node.isObject()) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                String k = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
                flatten(e.getValue(), k, out);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                flatten(node.get(i), prefix + "[" + i + "]", out);
            }
        } else {
            out.put(prefix, node);
        }
    }

    /** Golden JSON 的字段名 → Java 记录名（snake→camel 后同形）。 */
    static String camelToSnake(String s) {
        var sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) sb.append('_');
                sb.append(Character.toLowerCase(c));
            } else sb.append(c);
        }
        return sb.toString();
    }

    /** 该 Java 快照序列化出的树（camelCase）→ golden 的 snake_case 形状；Shell.ammo → ammo_kind。 */
    static JsonNode snakeCaseTree(JsonNode node) {
        // 简单但够用的转换：递归重建为 Map/List，再 valueToTree。
        return JsonMapper.toTree(convert(node));
    }

    static Object convert(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (n.isObject()) {
            var m = new LinkedHashMap<String, Object>();
            for (Map.Entry<String, JsonNode> e : n.properties()) {
                String k = camelToSnake(e.getKey());
                if (k.equals("ammo")) k = "ammo_kind";
                m.put(k, convert(e.getValue()));
            }
            return m;
        }
        if (n.isArray()) {
            var l = new ArrayList<Object>();
            for (int i = 0; i < n.size(); i++) l.add(convert(n.get(i)));
            return l;
        }
        if (n.isNumber()) return n.asDouble();
        if (n.isBoolean()) return n.booleanValue();
        if (n.isString()) return n.stringValue();
        return n.asText();
    }

    /** 归一 golden 里 Java 侧用整数/不同枚举表达的值：max_ammo 的 Infinite→-1。 */
    static void normalizeExpected(Map<String, JsonNode> exp) {
        for (Map.Entry<String, JsonNode> e : exp.entrySet()) {
            if (!e.getKey().endsWith("max_ammo")) continue;
            JsonNode v = e.getValue();
            if (v != null && v.isString() && "Infinite".equals(v.asText())) {
                e.setValue(JsonMapper.readTree("-1"));
            } else if (v != null && v.isObject() && v.has("Finite")) {
                e.setValue(v.get("Finite"));
            }
        }
    }

    static void assertLeafEquals(String path, JsonNode expected, JsonNode actual) {
        if (expected == null || expected.isNull()) {
            assertTrue(actual == null || actual.isNull(), path + ": expected null but was " + actual);
            return;
        }
        assertNotNull(actual, path + ": missing");
        if (expected.isNumber() && actual.isNumber()) {
            assertClose(path, expected.asDouble(), actual.asDouble());
        } else if (expected.isBoolean()) {
            assertTrue(actual.isBoolean() && expected.booleanValue() == actual.booleanValue(),
                    path + ": expected " + expected + " but was " + actual);
        } else if (expected.isString()) {
            assertEquals(expected.asText(), actual.asText(), path);
        } else {
            assertEquals(expected.toString(), actual.toString(), path);
        }
    }

    static void assertClose(String path, double expected, double actual) {
        double diff = Math.abs(expected - actual);
        double scale = Math.max(1.0, Math.max(Math.abs(expected), Math.abs(actual)));
        assertTrue(diff <= REL * scale, () -> path + ": expected " + expected + " but was " + actual
                + " (diff " + diff + ", tol " + REL * scale + ")");
    }
}