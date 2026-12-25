package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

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
            dropOwnFields(exp, act);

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
            // golden 只有 P2 核心 9 项；P5 新增的行（起火/进水/电池/消耗品）不在此对拍范围。
            Map<String, Double> got = new LinkedHashMap<>();
            for (DerivedRow row : ours) {
                String key = derivedKey(row.stat().name(), row.qualifier(), row.unit().wire());
                if (!exp.containsKey(key)) continue;
                assertTrue(got.put(key, row.value()) == null, name + ": duplicate derived key " + key);
            }
            assertEquals(exp.keySet(), got.keySet(), name + ": derived keys differ");
            for (String k : exp.keySet()) {
                assertClose(name + " derived " + k, exp.get(k), got.get(k));
            }
        }
    }

    /**
     * P5：8 船金样本的 consumables（golden 结构：{consumable,label,stats{...}} → Java ShipVo.Consumable）。
     * 覆盖 8 船全部 31 张消耗品卡的所有数值字段 + charges（Infinite ↔ -1）。
     */
    @Test
    void allEightSamplesMatchGoldenConsumables() throws Exception {
        for (String name : SHIPS) {
            Ship s = ship(name);
            ShipStats stats = Orchestrator.shipStats(s, index);
            JsonNode expected = golden(name).get("stats").get("consumables");
            var got = stats.consumables();
            assertNotNull(got, name);
            assertEquals(expected.size(), got.size(), name + ": consumable count");

            for (int i = 0; i < expected.size(); i++) {
                JsonNode e = expected.get(i);
                JsonNode st = e.get("stats");
                var c = got.get(i);
                String tag = name + " " + e.get("label").asText();
                assertEquals(e.get("label").asText(), c.type(), tag + ": label");
                assertNullableClose(tag + " reload_time", st.get("reload_time"), c.reloadTime());
                assertNullableClose(tag + " work_time", st.get("work_time"), c.workTime());
                assertNullableClose(tag + " preparation_time", st.get("preparation_time"), c.preparationTime());
                assertNullableClose(tag + " detection_radius", st.get("detection_radius"), c.detectionRadius());
                assertNullableClose(tag + " regeneration_hp_speed", st.get("regeneration_hp_speed"), c.regenerationHpSpeed());
                assertNullableClose(tag + " smoke_radius", st.get("smoke_radius"), c.smokeRadius());
                assertNullableClose(tag + " smoke_lifetime", st.get("smoke_lifetime"), c.smokeLifetime());
                assertNullableClose(tag + " fighters_count", st.get("fighters_count"), c.fightersCount());
                assertNullableClose(tag + " min_work_time", st.get("min_work_time"), c.minWorkTime());
                assertNullableClose(tag + " capacity_regen", st.get("capacity_regen"), c.capacityRegen());
                assertNullableClose(tag + " call_fighters_radius", st.get("call_fighters_radius"), c.callFightersRadius());
                assertNullableClose(tag + " call_fighters_time_delay", st.get("call_fighters_time_delay"), c.callFightersTimeDelay());
                assertNullableClose(tag + " call_fighters_time_from_heaven", st.get("call_fighters_time_from_heaven"), c.callFightersTimeFromHeaven());
                assertNullableClose(tag + " plane_regeneration_rate", st.get("plane_regeneration_rate"), c.planeRegenerationRate());

                JsonNode charges = st.get("charges");
                if (charges.isTextual()) {
                    assertEquals("Infinite", charges.asText());
                    assertEquals(-1, c.charges(), tag + ": 无限 charges = -1");
                } else {
                    assertEquals(charges.get("Finite").asInt(), c.charges(), tag + ": charges");
                }
            }
        }
    }

    static void assertNullableClose(String path, JsonNode expected, Double actual) {
        if (expected == null || expected.isNull()) {
            assertNull(actual, path + ": expected null but was " + actual);
            return;
        }
        assertNotNull(actual, path + ": missing, expected " + expected);
        assertClose(path, expected.asDouble(), actual);
    }

    @Test
    void consumableModifiersFoldIntoTheCard() {
        Ship gear = ship("PASD013_Gearing_1945");
        ModifierBundle bundle = ModifierBundle.of(
                Map.of("ConsumableReloadTime", 0.9, "crashCrewReloadCoeff", 0.95,
                        "ConsumablesWorkTime", 0.8, "smokeGeneratorWorkTimeCoeff", 0.5,
                        "smokeGeneratorLifeTime", 1.2, "smokeScreenRadiusCoefficient", 1.2),
                Map.of("additionalConsumables", 1.0, "smokeGeneratorAdditionalConsumables", 1.0),
                Map.of());
        ShipStats stats = Orchestrator.shipStats(gear, Selection.stock(gear), bundle, gear.tier(), index);
        Map<String, ShipVo.Consumable> byType = new LinkedHashMap<>();
        for (ShipVo.Consumable c : stats.consumables()) byType.put(c.type(), c);

        ShipVo.Consumable crash = byType.get("crashCrew");
        assertEquals(40.0 * 0.9 * 0.95, crash.reloadTime(), 1e-9);
        assertEquals(5.0 * 0.8, crash.workTime(), 1e-9);
        assertEquals(-1, crash.charges(), "无限 charges 不被 additive 变成有限");

        ShipVo.Consumable smoke = byType.get("smokeGenerator");
        assertEquals(160.0 * 0.9, smoke.reloadTime(), 1e-9);
        assertEquals(30.0 * 0.8 * 0.5, smoke.workTime(), 1e-9);
        assertEquals(5, smoke.charges(), "3 + additionalConsumables 1 + smokeGeneratorAdditionalConsumables 1");
        assertEquals(130.0 * 1.2, smoke.smokeLifetime(), 1e-9);
        assertEquals(0.45 * 1.2, smoke.smokeRadius(), 1e-9);

        // 无 modifier → 原值不变。
        ShipStats plain = Orchestrator.shipStats(gear, index);
        assertEquals(40.0, plain.consumables().get(0).reloadTime(), 1e-12);
    }

    @Test
    void firePreventionExpertMergesOneFireZone() {
        Ship gear = ship("PASD013_Gearing_1945");
        ShipStats stats = Orchestrator.shipStats(gear, index);
        Selection sel = Selection.stock(gear);
        var ranges = Derived.StockRanges.fromStockCard(stats);
        var base = Derived.core(gear, sel, stats, ModifierBundle.identity(), ranges, index);
        var merged = Derived.core(gear, sel, stats, ModifierBundle.identity(), ranges, index, true);
        assertEquals(4.0, base.stream().filter(r -> r.stat() == DerivedStat.FireZones).findFirst().orElseThrow().value(), 1e-9);
        assertEquals(3.0, merged.stream().filter(r -> r.stat() == DerivedStat.FireZones).findFirst().orElseThrow().value(), 1e-9);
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
        assertNotNull(bp.consumables());
        assertEquals(5, bp.consumables().size(), "Tianjin 5 个消耗品（P5）");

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

    /** 我们自己加的字段，参考实现没有（flatten 之后的 snake_case 路径，整段匹配）。 */
    static final Pattern OWN_FIELDS = Pattern.compile(
            "artillery\\.(sigma|dispersion_curve(\\..+)?|mounts(\\[.+)?)"
                    + "|secondaries\\.(sigma|mounts\\[\\d+]\\.dispersion_curve(\\..+)?)"
                    + "|torpedoes\\.launchers\\[\\d+]\\.(reload_time|ammo_kind(\\[\\d+])?)");

    /** 去掉自有字段；golden 里一旦出现同名字段就照常比较，不会被这里放过。 */
    static void dropOwnFields(Map<String, JsonNode> exp, Map<String, JsonNode> act) {
        act.keySet().removeIf(k -> !exp.containsKey(k) && OWN_FIELDS.matcher(k).matches());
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

    /**
     * 15.10 的 GameParams 中没有任何船的 ShipAbilities 挂 Defensive AA Fire
     * （consumableType=airDefenseDisp）→ wows-query 的 with-barrage 分支在 15.10 也是空。
     * Java 的 AntiAirDefense.defense(..., barrage) 路径保留（仅 barrage≠null 时生效），stock 产物无此数据。
     * 未来版本若挂上，本测试会失败提醒。
     */
    @Test
    void noShipCarriesDefensiveAaFireIn1510() {
        int refs = 0;
        for (var p : index.all()) {
            if (p.type() != com.shinoaki.wowsreplay.shipdata.gameparams.ParamType.SHIP) continue;
            Ship s = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            for (var c : ConsumablesBuilder.facts(s, index)) {
                if ("airDefenseDisp".equals(c.type())) refs++;
            }
        }
        assertEquals(0, refs, "15.10 应有 0 艘船挂 Defensive AA Fire（airDefenseDisp）");
    }
}