package com.shinoaki.wowsreplay.shipdata.aircraft;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.special.SpecialAbilitiesBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P5 全量对拍（三）：{@code aircraft}（机组 / 空袭 / 深弹 + 399 架飞机明细）与 {@code specialAbilities}
 * （Combat Instructions 48 船 / alternative fire 36 船）== Rust golden。
 *
 * <p>金样本 {@code /golden/p5-details.json.gz}：golden-gen 用 wowsunpack 的
 * {@code ShipTtxComponents.squadrons / air_supports / depth_charges / combat_instructions / alternative_fire}
 * 与 {@code types::Aircraft} / {@code Projectile} 的 typed accessor 转储（非 Java 输出反推）。</p>
 */
class P5DetailsGoldenTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static final String GOLDEN_RESOURCE = "/golden/p5-details.json.gz";
    static final double REL = 1e-4;

    static GameParamsIndex index;
    static JsonNode golden;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
        try (InputStream in = P5DetailsGoldenTest.class.getResourceAsStream(GOLDEN_RESOURCE)) {
            assertTrue(in != null, "resource missing: " + GOLDEN_RESOURCE);
            try (GZIPInputStream gz = new GZIPInputStream(in)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(2 << 20);
                gz.transferTo(buf);
                golden = JsonMapper.readTree(buf.toByteArray());
            }
        }
    }

    // ── common helpers ───────────────────────────────────────────────────

    static JsonNode obj(JsonNode n, String k) {
        if (n == null) return null;
        JsonNode x = n.get(k);
        return x == null || x.isNull() ? null : x;
    }

    static Double num(JsonNode n, String k) {
        JsonNode x = obj(n, k);
        return x == null ? null : x.asDouble();
    }

    static Integer intg(JsonNode n, String k) {
        JsonNode x = obj(n, k);
        return x == null ? null : x.asInt();
    }

    static String str(JsonNode n, String k) {
        JsonNode x = obj(n, k);
        return x == null ? null : x.asText();
    }

    static boolean close(Double a, Double b) {
        if (a == null || b == null) return a == null && b == null;
        double scale = Math.max(1.0, Math.max(Math.abs(a), Math.abs(b)));
        return Math.abs(a - b) <= REL * scale;
    }

    static boolean eq(Object a, Object b) {
        return Objects.equals(a, b);
    }

    // ── aircraft ─────────────────────────────────────────────────────────

    @Test
    void allShipsAircraftDetailsMatchRustGolden() {
        JsonNode goldenAircraft = golden.get("aircraft");
        JsonNode goldenPlanes = golden.get("planes");
        var failures = new ArrayList<String>();
        var seenPlanes = new HashSet<String>();
        int ships = 0;
        int sqTotal = 0;
        int strikeShips = 0;
        int depthShips = 0;

        for (var p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship ship = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            ShipVo.Aircraft a = AircraftDetails.build(ship, index);
            JsonNode e = goldenAircraft.get(p.name());
            if (e == null) {
                failures.add(p.name() + ": golden aircraft 缺该船");
                continue;
            }
            ships++;
            boolean goldenEmpty = e.get("squadrons").isEmpty() && obj(e, "airStrike") == null && obj(e, "depthCharges") == null;
            if (goldenEmpty) {
                if (a != null) failures.add(p.name() + ": golden 空但 Java aircraft 非空");
                continue;
            }
            if (a == null) {
                failures.add(p.name() + ": golden 非空但 Java aircraft=null");
                continue;
            }

            // squadrons
            JsonNode esq = e.get("squadrons");
            if (esq.size() != a.squadrons().size()) {
                failures.add(p.name() + ": squadron 数 " + a.squadrons().size() + " vs " + esq.size());
            } else {
                for (int i = 0; i < esq.size(); i++) {
                    JsonNode g = esq.get(i);
                    ShipVo.Squadron s = a.squadrons().get(i);
                    sqTotal++;
                    String tag = p.name() + " sq[" + i + "] ";
                    if (!eq(g.get(0).asText(), s.slot())) failures.add(tag + "slot " + s.slot() + " vs " + g.get(0).asText());
                    if (!eq(g.get(1).asText(), s.upgrade())) failures.add(tag + "upgrade " + s.upgrade() + " vs " + g.get(1).asText());
                    if (g.get(2).asBoolean() != s.stock()) failures.add(tag + "stock " + s.stock() + " vs " + g.get(2).asBoolean());
                    var gn = new ArrayList<String>();
                    for (JsonNode n : g.get(3)) gn.add(n.asText());
                    var jn = new ArrayList<String>();
                    for (var pl : s.planes()) jn.add(pl.name());
                    if (!gn.equals(jn)) failures.add(tag + "planes " + jn + " vs " + gn);
                    for (var pl : s.planes()) {
                        if (!seenPlanes.add(pl.name())) continue;
                        JsonNode gp = goldenPlanes.get(pl.name());
                        if (gp == null) failures.add(p.name() + ": golden 无 plane " + pl.name());
                        else comparePlane(p.name(), pl, gp, failures);
                    }
                }
            }

            // air strike
            JsonNode est = obj(e, "airStrike");
            if ((est == null) != a.airStrikes().isEmpty()) {
                failures.add(p.name() + ": airStrike 有无不一致");
            } else if (est != null) {
                strikeShips++;
                var st = a.airStrikes().get(0);
                var gpn = new ArrayList<String>();
                for (JsonNode n : est.get("planes")) gpn.add(n.asText());
                if (!eq(gpn, st.planes())) failures.add(p.name() + " strike planes " + st.planes() + " vs " + gpn);
                if (!eq(intg(est, "charges"), st.charges())) failures.add(p.name() + " strike charges " + st.charges() + " vs " + intg(est, "charges"));
                if (!close(num(est, "reloadTime"), st.reloadTime())) failures.add(p.name() + " strike reload " + st.reloadTime() + " vs " + num(est, "reloadTime"));
                if (!close(num(est, "maxDist"), st.maxDist())) failures.add(p.name() + " strike maxDist " + st.maxDist() + " vs " + num(est, "maxDist"));
                for (var pl : st.aircraft()) {
                    if (!seenPlanes.add(pl.name())) continue;
                    JsonNode gp = goldenPlanes.get(pl.name());
                    if (gp == null) failures.add(p.name() + ": golden 无 plane " + pl.name());
                    else comparePlane(p.name(), pl, gp, failures);
                }
            }

            // depth charges
            JsonNode edc = obj(e, "depthCharges");
            if ((edc == null) != (a.depthCharges() == null)) {
                failures.add(p.name() + ": depthCharges 有无不一致");
            } else if (edc != null) {
                depthShips++;
                var dc = a.depthCharges();
                if (!eq(intg(edc, "maxPacks"), dc.maxPacks())) failures.add(p.name() + " depth maxPacks " + dc.maxPacks());
                if (!close(num(edc, "reloadTime"), dc.reloadTime())) failures.add(p.name() + " depth reload " + dc.reloadTime());
                if (!eq(intg(edc, "numShots"), dc.numShots())) failures.add(p.name() + " depth numShots " + dc.numShots());
                JsonNode el = edc.get("launchers");
                if (el.size() != dc.launchers().size()) {
                    failures.add(p.name() + " depth launchers " + dc.launchers().size() + " vs " + el.size());
                } else {
                    for (int i = 0; i < el.size(); i++) {
                        var jl = dc.launchers().get(i);
                        var gl = el.get(i);
                        if (!eq(intg(gl, "bombs"), jl.numBombs())) failures.add(p.name() + " launcher[" + i + "] bombs " + jl.numBombs());
                        var ga = new ArrayList<String>();
                        for (JsonNode n : gl.get("ammo")) ga.add(n.asText());
                        if (!ga.equals(jl.ammo())) failures.add(p.name() + " launcher[" + i + "] ammo " + jl.ammo() + " vs " + ga);
                    }
                }
            }
        }

        assertEquals(1246, ships, "ship count");
        assertEquals(1246, goldenAircraft.size(), "golden aircraft ships");
        assertEquals(399, goldenPlanes.size(), "golden planes");
        assertEquals(399, seenPlanes.size(), "planes covered");
        assertTrue(failures.isEmpty(), () -> "aircraft 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(20, failures.size()))));
    }

    static void comparePlane(String shipName, ShipVo.Plane p, JsonNode g, List<String> failures) {
        String tag = shipName + " plane " + p.name() + " ";
        // subtypes
        var gs = new ArrayList<String>();
        for (JsonNode n : g.get("subtypes")) gs.add(n.asText());
        if (!gs.equals(p.subtypes() == null ? List.of() : p.subtypes())) failures.add(tag + "subtypes " + p.subtypes() + " vs " + gs);
        if (!eq(intg(g, "squadronSize"), p.squadronSize())) failures.add(tag + "squadronSize " + p.squadronSize());
        if (!eq(intg(g, "attackFlightSize"), p.attackFlightSize())) failures.add(tag + "attackFlightSize " + p.attackFlightSize());
        if (!close(num(g, "attackCooldown"), p.attackCooldown())) failures.add(tag + "attackCooldown " + p.attackCooldown());
        if (!close(num(g, "speedWithOrdnance"), p.speedWithOrdnance())) failures.add(tag + "speedWithOrdnance " + p.speedWithOrdnance());
        if (!close(num(g, "angleOfDive"), p.angleOfDive())) failures.add(tag + "angleOfDive " + p.angleOfDive());
        // payloadPerPlane = attackCount * projectilesPerAttack
        Integer payload = (p.attackCount() != null && p.projectilesPerAttack() != null)
                ? p.attackCount() * p.projectilesPerAttack() : null;
        if (!eq(intg(g, "payloadPerPlane"), payload)) failures.add(tag + "payloadPerPlane " + payload + " vs " + intg(g, "payloadPerPlane"));
        // hangar restore
        JsonNode gh = obj(g, "hangarRestore");
        if ((gh == null) != (p.hangarRestore() == null)) {
            failures.add(tag + "hangarRestore 有无不一致");
        } else if (gh != null) {
            if (!eq(intg(gh, "planes"), p.hangarRestore().planes())) failures.add(tag + "hangar.planes " + p.hangarRestore().planes());
            if (!close(num(gh, "time"), p.hangarRestore().time())) failures.add(tag + "hangar.time " + p.hangarRestore().time());
        }
        // ordnance
        JsonNode go = obj(g, "ordnance");
        if ((go == null) != (p.ordnance() == null)) {
            failures.add(tag + "ordnance 有无不一致");
        } else if (go != null) {
            var o = p.ordnance();
            if (!eq(str(go, "name"), o.name())) failures.add(tag + "ord.name " + o.name());
            if (!eq(str(go, "kind"), o.kind())) failures.add(tag + "ord.kind " + o.kind() + " vs " + str(go, "kind"));
            if (!eq(str(go, "ammoType"), o.ammoType())) failures.add(tag + "ord.ammoType " + o.ammoType() + " vs " + str(go, "ammoType"));
            if (!close(num(go, "alphaDamage"), o.alphaDamage())) failures.add(tag + "ord.alphaDamage " + o.alphaDamage());
            if (!close(num(go, "damage"), o.damage())) failures.add(tag + "ord.damage " + o.damage());
            if (!close(num(go, "burnProb"), o.burnProb())) failures.add(tag + "ord.burnProb " + o.burnProb());
            if (!close(num(go, "floodChance"), o.floodChance())) failures.add(tag + "ord.floodChance " + o.floodChance());
            if (!close(num(go, "hePenetration"), o.hePenetration())) failures.add(tag + "ord.hePenetration " + o.hePenetration());
            if (!close(num(go, "bulletDiameter"), o.bulletDiameter())) failures.add(tag + "ord.bulletDiameter " + o.bulletDiameter());
            if (!close(num(go, "bulletMass"), o.bulletMass())) failures.add(tag + "ord.bulletMass " + o.bulletMass());
            if (!close(num(go, "bulletSpeed"), o.bulletSpeed())) failures.add(tag + "ord.bulletSpeed " + o.bulletSpeed());
            if (!close(num(go, "speed"), o.speed())) failures.add(tag + "ord.speed " + o.speed());
            if (!close(num(go, "maxDist"), o.maxDist())) failures.add(tag + "ord.maxDist " + o.maxDist());
            if (!close(num(go, "fallingTimeCoef"), o.fallingTimeCoef())) failures.add(tag + "ord.fallingTimeCoef " + o.fallingTimeCoef());
        }
    }

    // ── special abilities ────────────────────────────────────────────────

    @Test
    void allShipsSpecialAbilitiesMatchRustGolden() {
        JsonNode gs = golden.get("specialAbilities");
        var failures = new ArrayList<String>();
        int ships = 0;
        int ciCount = 0;
        int altCount = 0;

        for (var p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship ship = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            ShipVo.SpecialAbilities a = SpecialAbilitiesBuilder.build(ship, index);
            JsonNode e = gs.get(p.name());
            if (e == null) {
                failures.add(p.name() + ": golden specialAbilities 缺该船");
                continue;
            }
            ships++;
            JsonNode eci = obj(e, "combatInstructions");
            ShipVo.CombatInstructions ci = a == null ? null : a.combatInstructions();
            if ((eci == null) != (ci == null)) {
                failures.add(p.name() + ": combatInstructions 有无不一致 java=" + (ci != null));
            } else if (eci != null) {
                ciCount++;
                String tag = p.name() + " CI ";
                if (!eq(str(eci, "name"), ci.name())) failures.add(tag + "name");
                if (!eq(str(eci, "hull"), ci.hull())) failures.add(tag + "hull " + ci.hull() + " vs " + str(eci, "hull"));
                if (eci.get("automatic").asBoolean() != ci.automatic()) failures.add(tag + "automatic");
                if (!close(num(eci, "duration"), ci.duration())) failures.add(tag + "duration " + ci.duration() + " vs " + num(eci, "duration"));
                if (!close(num(eci, "preparation"), ci.preparation())) failures.add(tag + "preparation " + ci.preparation() + " vs " + num(eci, "preparation"));
                JsonNode ed = obj(eci, "decay");
                if ((ed == null) != (ci.decay() == null)) {
                    failures.add(tag + "decay 有无不一致");
                } else if (ed != null) {
                    if (!close(num(ed, "delay"), ci.decay().delay())) failures.add(tag + "decay.delay");
                    if (!close(num(ed, "loss"), ci.decay().loss())) failures.add(tag + "decay.loss");
                    if (!close(num(ed, "period"), ci.decay().period())) failures.add(tag + "decay.period");
                }
                compareModifiers(tag, eci.get("modifiers"), ci.modifiers(), ship.species(), failures);
                JsonNode et = eci.get("triggers");
                if (et.size() != ci.triggers().size()) {
                    failures.add(tag + "triggers count " + ci.triggers().size() + " vs " + et.size());
                } else {
                    for (int i = 0; i < et.size(); i++) {
                        JsonNode gt = et.get(i);
                        var jt = ci.triggers().get(i);
                        String tt = tag + "trigger[" + i + "] ";
                        if (!eq(str(gt, "event"), jt.event())) failures.add(tt + "event " + jt.event() + " vs " + str(gt, "event"));
                        if (!eq(str(gt, "progressName"), jt.progressName())) failures.add(tt + "progressName");
                        if (!close(num(gt, "gain"), jt.gain())) failures.add(tt + "gain");
                        if (!eq(intg(gt, "requiredCount"), jt.requiredCount())) failures.add(tt + "requiredCount");
                        if (!eq(intg(gt, "maxActivations"), jt.maxActivations())) failures.add(tt + "maxActivations");
                        if (!eq(obj(gt, "startsEnabled") == null ? null : gt.get("startsEnabled").asBoolean(), jt.startsEnabled()))
                            failures.add(tt + "startsEnabled");
                        JsonNode gd = obj(gt, "details");
                        if (gd != null) {
                            var gdm = new TreeSet<String>();
                            for (var en : gd.properties()) gdm.add(en.getKey());
                            var jdm = new TreeSet<String>(jt.details() == null ? List.of() : jt.details().keySet());
                            if (!gdm.equals(jdm)) failures.add(tt + "details keys " + jdm + " vs " + gdm);
                            for (String k : gdm) {
                                JsonNode gv = gd.get(k);
                                Object jv = jt.details() == null ? null : jt.details().get(k);
                                if (gv.isNumber()) {
                                    Double jd = jv instanceof Number n ? n.doubleValue() : null;
                                    if (!close(gv.asDouble(), jd)) failures.add(tt + "detail " + k + " " + jv + " vs " + gv);
                                } else if (gv.isBoolean()) {
                                    if (!eq(gv.asBoolean(), jv)) failures.add(tt + "detail " + k + " " + jv + " vs " + gv);
                                } else if (gv.isArray()) {
                                    var gl = new ArrayList<Object>();
                                    for (JsonNode n : gv) gl.add(n.isNumber() ? (Object) n.asLong() : (Object) n.asText());
                                    var jl = new ArrayList<Object>();
                                    if (jv instanceof List<?> l) for (Object o : l) jl.add(o instanceof Number n ? (Object) n.longValue() : (Object) String.valueOf(o));
                                    if (!gl.equals(jl)) failures.add(tt + "detail " + k + " " + jl + " vs " + gl);
                                } else if (gv.isString()) {
                                    if (!eq(gv.asText(), jv)) failures.add(tt + "detail " + k + " " + jv + " vs " + gv);
                                }
                            }
                        }
                    }
                }
            }

            JsonNode ealt = obj(e, "alternativeFireMode");
            ShipVo.AlternativeFireMode alt = a == null ? null : a.alternativeFireMode();
            if ((ealt == null) != (alt == null)) {
                failures.add(p.name() + ": alternativeFireMode 有无不一致 java=" + (alt != null));
            } else if (ealt != null) {
                altCount++;
                String tag = p.name() + " ALT ";
                if (!eq(str(ealt, "component"), alt.component())) failures.add(tag + "component " + alt.component() + " vs " + str(ealt, "component"));
                if (!eq(intg(ealt, "shotsCount"), alt.shotsCount())) failures.add(tag + "shotsCount");
                if (!close(num(ealt, "burstReloadTime"), alt.burstReloadTime())) failures.add(tag + "burstReloadTime");
                if (!close(num(ealt, "fullReloadTime"), alt.fullReloadTime())) failures.add(tag + "fullReloadTime");
                compareModifiers(tag, ealt.get("modifiers"), alt.modifiers(), ship.species(), failures);
                JsonNode ea = ealt.get("secondaryAmmo");
                if (ea.size() != alt.secondaryAmmo().size()) {
                    failures.add(tag + "secondaryAmmo count " + alt.secondaryAmmo().size() + " vs " + ea.size());
                } else {
                    for (int i = 0; i < ea.size(); i++) {
                        JsonNode g = ea.get(i);
                        var j = alt.secondaryAmmo().get(i);
                        if (!eq(str(g, "name"), j.name())) failures.add(tag + "ammo[" + i + "].name " + j.name() + " vs " + str(g, "name"));
                        JsonNode gl = obj(g, "limit");
                        Long jl = j.limit();
                        if (gl == null ? jl != null : (jl == null || gl.asLong() != jl))
                            failures.add(tag + "ammo[" + i + "].limit " + jl + " vs " + gl);
                    }
                }
            }
        }

        assertEquals(1246, ships, "ship count");
        assertEquals(1246, gs.size(), "golden specialAbilities ships");
        assertEquals(48, ciCount, "combat instructions ships");
        assertEquals(36, altCount, "alternative fire ships");
        assertTrue(failures.isEmpty(), () -> "specialAbilities 与 Rust golden 不一致 (" + failures.size() + " 处):\n"
                + String.join("\n", failures.subList(0, Math.min(20, failures.size()))));
    }

    /**
     * Rust golden 的 modifiers 是 {@code name -> CrewSkillModifier.get_for_species(species)} 标量；
     * Java 的 modifiers 是原始 GPData 表（值可能是标量，也可能是按舰种的子表，如 AAAuraDamage）。
     */
    static void compareModifiers(String tag, JsonNode gmods, Map<String, Object> jmods, String species, List<String> failures) {
        Map<String, Object> jm = jmods == null ? Map.of() : jmods;
        var gk = new TreeSet<String>();
        for (var e : gmods.properties()) gk.add(e.getKey());
        if (!gk.equals(new TreeSet<>(jm.keySet()))) {
            failures.add(tag + "modifier keys " + jm.keySet() + " vs " + gk);
            return;
        }
        for (var e : gmods.properties()) {
            Object jv = jm.get(e.getKey());
            if (jv instanceof Map<?, ?> m) jv = m.get(species);
            Double jd = jv instanceof Number n ? n.doubleValue() : null;
            if (!close(e.getValue().asDouble(), jd)) {
                failures.add(tag + "modifier " + e.getKey() + " " + jm.get(e.getKey()) + " vs " + e.getValue());
            }
        }
    }
}
