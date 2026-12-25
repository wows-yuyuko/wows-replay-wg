package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipUpgradeInfo;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 从 {@link Ship} 构建 {@link Components}（对齐 wows-toolkit 解析期的 TTX 组件预处理，
 * 见 {@code wowsunpack/src/game_params/provider.rs} 的 build_ship TTX 段）。
 *
 * <p>遍历 {@code ShipUpgradeInfo} 各槽位的每个 {@link UpgradeOption}，用 {@code option.components()}
 * 给出的组件名找 {@code Ship.component(name)}。键与 wows-toolkit 一致：hull/engine/artillery/
 * torpedoes/fireControl 用升级项 key（如 PZUH819_HULL_TIANJIN）；secondaries 按 hull 升级项 key。
 * 槽位只取 components 列表的**第一个**组件名；例外是主炮和鱼雷：它们的列表是「每种船体一个」，
 * {@link #build(Ship, Selection)} 取选中船体实际挂的那个
 * （{@link ComponentResolution#componentOnHull}）。Rust 的卡面这里也只取第一个，换船体后会读错，
 * 这是有意的偏差（09 §11.2）。</p>
 */
public final class ComponentsFactory {

    private ComponentsFactory() {
    }

    /** 按 stock 船体取主炮 / 鱼雷组件。 */
    public static Components build(Ship ship) {
        return build(ship, Selection.stock(ship), null);
    }

    /** 按选中船体取主炮 / 鱼雷组件；selection 没有船体时退回升级列表的第一个。 */
    public static Components build(Ship ship, Selection selection) {
        return build(ship, selection, null);
    }

    /** @param warnings 非 null 时收集缺组件告警（"missingComponent: ..."）。 */
    public static Components build(Ship ship, Selection selection, List<String> warnings) {
        Fields f = warnings == null ? new Fields() : new Fields(warnings);
        if (ship == null || ship.upgradeInfo() == null) {
            return new Components(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }

        String hullKey = selection == null ? null : selection.hull();
        var hulls = new LinkedHashMap<String, Components.Hull>();
        var engines = new LinkedHashMap<String, Components.Engine>();
        var artillery = new LinkedHashMap<String, Components.Artillery>();
        var secondaries = new LinkedHashMap<String, Components.Secondaries>();
        var torpedoes = new LinkedHashMap<String, List<Components.TorpedoLauncher>>();
        var fireControls = new LinkedHashMap<String, Components.FireControl>();

        for (UpgradeSlot slot : ship.upgradeInfo().slots()) {
            for (UpgradeOption option : slot.options()) {
                String key = option.key();
                switch (slot.slot()) {
                    case "hull" -> {
                        String hullComp = firstComponent(option, "hull");
                        if (hullComp != null) {
                            ComponentUnit cu = ship.component(hullComp);
                            if (cu != null) hulls.put(key, buildHull(cu.fields(), f));
                            else missing(f, "hull", hullComp, key);
                        }
                        String atbaComp = firstComponent(option, "atba");
                        if (atbaComp != null) {
                            ComponentUnit cu = ship.component(atbaComp);
                            if (cu != null) {
                                Components.Secondaries s = buildSecondaries(cu.fields(), f);
                                if (s != null) secondaries.put(key, s);
                            } else missing(f, "atba", atbaComp, key);
                        }
                    }
                    case "engine" -> {
                        String comp = firstComponent(option, "engine");
                        if (comp != null) {
                            ComponentUnit cu = ship.component(comp);
                            if (cu != null) engines.put(key, new Components.Engine(f.f64(cu.fields(), "speedCoef")));
                            else missing(f, "engine", comp, key);
                        }
                    }
                    case "artillery" -> {
                        String comp = mountedComponent(ship, hullKey, option, "artillery");
                        if (comp != null) {
                            ComponentUnit cu = ship.component(comp);
                            if (cu != null) {
                                Components.Artillery a = buildArtillery(cu.fields(), f);
                                if (a != null) artillery.put(key, a);
                            } else missing(f, "artillery", comp, key);
                        }
                    }
                    case "torpedoes" -> {
                        String comp = mountedComponent(ship, hullKey, option, "torpedoes");
                        if (comp != null) {
                            ComponentUnit cu = ship.component(comp);
                            if (cu != null) {
                                List<Components.TorpedoLauncher> l = buildTorpedoes(cu.fields(), f);
                                if (!l.isEmpty()) torpedoes.put(key, l);
                            } else missing(f, "torpedoes", comp, key);
                        }
                    }
                    case "fireControl" -> {
                        String comp = firstComponent(option, "fireControl");
                        if (comp != null) {
                            ComponentUnit cu = ship.component(comp);
                            if (cu != null) {
                                Components.FireControl fc = buildFireControl(cu.fields(), f);
                                if (fc != null) fireControls.put(key, fc);
                            } else missing(f, "fireControl", comp, key);
                        }
                    }
                    default -> {
                        // 非 5 槽位（P1 已经过滤）不处理。
                    }
                }
            }
        }
        return new Components(hulls, engines, artillery, secondaries, torpedoes, fireControls);
    }

    private static void missing(Fields f, String kind, String component, String upgrade) {
        f.warn("missingComponent: " + kind + " component '" + component + "' (upgrade " + upgrade + ") not found");
    }

    private static String firstComponent(UpgradeOption option, String key) {
        List<String> names = option.components().get(key);
        return names == null || names.isEmpty() ? null : names.get(0);
    }

    /** 选中船体实际挂的组件；没有选船体、或该升级项不适配这个船体 → 列表第一个。 */
    private static String mountedComponent(Ship ship, String hullKey, UpgradeOption option, String key) {
        String mounted = hullKey == null ? null
                : ComponentResolution.componentOnHull(ship, hullKey, option.key(), key);
        return mounted != null ? mounted : firstComponent(option, key);
    }

    // ── Hull ────────────────────────────────────────────────────────────────────────────────

    private static Components.Hull buildHull(Map<String, Object> h, Fields f) {
        List<double[]> burn = triples(h, "burnNodes");
        List<double[]> flood = triples(h, "floodNodes");
        List<Components.BurnNode> burnNodes = new ArrayList<>(burn.size());
        for (double[] t : burn) burnNodes.add(new Components.BurnNode(t[0], t[1], t[2]));
        List<Components.FloodNode> floodNodes = new ArrayList<>(flood.size());
        for (double[] t : flood) floodNodes.add(new Components.FloodNode(t[0], t[1], t[2]));

        // floodProb = (DEFAULT_UW_DAMAGE_COEFF - floodNodes[0][0]) / DEFAULT_UW_DAMAGE_COEFF
        // (PreprocessedHull.py:11-12); 节点系数恰为常量时 0.0。
        Double floodProb = null;
        if (!flood.isEmpty()) {
            double n0 = flood.get(0)[0];
            floodProb = n0 == Constants.DEFAULT_UW_DAMAGE_COEFF ? 0.0
                    : (Constants.DEFAULT_UW_DAMAGE_COEFF - n0) / Constants.DEFAULT_UW_DAMAGE_COEFF;
        }

        Double smoke = f.f64(h, "visibilityCoefGKInSmoke");
        if (smoke != null && smoke <= 0.01) smoke = null; // read_visibility_in_smoke 的 MINIMAL_VALID_VALUE 门

        Double periscope = null;
        Map<String, Object> subVis = f.map(h, "visibilityFactorsBySubmarine");
        if (subVis != null) periscope = f.f64(subVis, "PERISCOPE");

        Map<String, Object> battery = f.map(h, "SubmarineBattery");
        Double batteryCapacity = battery == null ? null : f.f64(battery, "capacity");
        Double batteryRegen = battery == null ? null : f.f64(battery, "regenRate");

        Double maxBuoyancyLevel = f.f64(h, "maxBuoyancyLevel");
        boolean canDive = maxBuoyancyLevel != null && maxBuoyancyLevel != 0.0;
        List<Components.DepthSpeedCoef> depthCoefs = canDive ? depthSpeedCoefs(h, f) : List.of();
        Double buoyancyRudder = canDive ? f.f64(h, "buoyancyRudderTime") : null;
        Double maxBuoyancySpeed = canDive ? f.f64(h, "maxBuoyancySpeed") : null;

        return new Components.Hull(
                f.f64(h, "health"),
                f.f64(h, "maxSpeed"),
                f.f64(h, "speedCoef"),
                f.f64(h, "turningRadius"),
                f.f64(h, "rudderTime"),
                f.f64(h, "visibilityFactor"),
                f.f64(h, "visibilityFactorByPlane"),
                f.f64(h, "visibilityCoefFire"),
                f.f64(h, "visibilityCoefFireByPlane"),
                smoke,
                periscope,
                floodProb,
                batteryCapacity,
                batteryRegen,
                burnNodes,
                floodNodes,
                depthCoefs,
                buoyancyRudder,
                maxBuoyancySpeed,
                armorMap(h, "armor"));
    }

    private static List<Components.DepthSpeedCoef> depthSpeedCoefs(Map<String, Object> h, Fields f) {
        Map<String, Object> states = f.map(h, "buoyancyStates");
        if (states == null) return List.of();
        List<Components.DepthSpeedCoef> out = new ArrayList<>();
        for (Components.BuoyancyState st : Components.BuoyancyState.values()) {
            Object value = states.get(st.name());
            if (value == null) continue;
            List<Object> pair = Fields.asList(value);
            if (pair == null || pair.size() < 2 || !(pair.get(1) instanceof Number n)) continue;
            out.add(new Components.DepthSpeedCoef(st, n.doubleValue()));
        }
        return out;
    }

    /** 全有或全无的三元组列表：任一项非三数值 → 返回空（对齐 node_triples）。 */
    private static List<double[]> triples(Map<String, Object> h, String key) {
        Object raw = h.get(key);
        if (raw == null) return List.of();
        List<Object> items = Fields.asList(raw);
        if (items == null) return List.of();
        List<double[]> out = new ArrayList<>(items.size());
        for (Object item : items) {
            List<Object> t = Fields.asList(item);
            if (t == null || t.size() != 3) return List.of();
            double[] v = new double[3];
            for (int i = 0; i < 3; i++) {
                if (!(t.get(i) instanceof Number n)) return List.of();
                v[i] = n.doubleValue();
            }
            out.add(v);
        }
        return out;
    }

    // ── Gun / artillery / secondaries ────────────────────────────────────────────────────────

    private static Components.Artillery buildArtillery(Map<String, Object> m, Fields f) {
        List<Components.Gun> guns = new ArrayList<>();
        for (Map.Entry<String, Object> e : sortedEntries(m)) {
            if (!isMainGunHardpoint(e.getKey())) continue;
            Map<String, Object> gun = Fields.asMap(e.getValue());
            if (gun != null) guns.add(buildGun(gun, f));
        }
        if (guns.isEmpty()) return null;
        return new Components.Artillery(f.f64(m, "maxDist"), f.f64(m, "sigmaCount"), guns);
    }

    private static Components.Secondaries buildSecondaries(Map<String, Object> m, Fields f) {
        List<Components.SecondaryGun> guns = new ArrayList<>();
        for (Map.Entry<String, Object> e : sortedEntries(m)) {
            if (!isSecondaryGunHardpoint(e.getKey())) continue;
            Map<String, Object> gun = Fields.asMap(e.getValue());
            if (gun != null) guns.add(new Components.SecondaryGun(e.getKey(), buildGun(gun, f)));
        }
        if (guns.isEmpty()) return null;
        return new Components.Secondaries(f.f64(m, "maxDist"), f.f64(m, "sigmaCount"), guns);
    }

    private static Components.Gun buildGun(Map<String, Object> m, Fields f) {
        return new Components.Gun(
                f.f64(m, "shotDelay"),
                firstNumber(m.get("rotationSpeed")),
                f.f64(m, "numBarrels"),
                f.f64(m, "barrelDiameter"),
                f.f64(m, "ammoSwitchCoeff"),
                f.f64(m, "minRadius"),
                f.f64(m, "idealRadius"),
                f.f64(m, "idealDistance"),
                f.f64(m, "radiusOnZero"),
                f.f64(m, "radiusOnDelim"),
                f.f64(m, "radiusOnMax"),
                f.f64(m, "delim"),
                f.strList(m, "ammoList"),
                armorMap(m, "armor"),
                hasTraverse(m.get("horizSector")),
                maxElevation(m.get("vertSector")));
    }

    /** {@code vertSector = [最低, 最高]}（度）→ 最高；形状不对 → null。 */
    private static Double maxElevation(Object vertSector) {
        List<Object> pair = Fields.asList(vertSector);
        return pair != null && pair.size() == 2 && pair.get(1) instanceof Number n ? n.doubleValue() : null;
    }

    private static boolean hasTraverse(Object horizSector) {
        List<Object> pair = Fields.asList(horizSector);
        if (pair == null) return false;
        int count = 0;
        for (Object o : pair) {
            if (o instanceof Number) count++;
        }
        return count == 2; // read_yaw_sector 的 [start, end] 长度要求
    }

    private static List<Components.TorpedoLauncher> buildTorpedoes(Map<String, Object> m, Fields f) {
        List<Components.TorpedoLauncher> launchers = new ArrayList<>();
        for (Map.Entry<String, Object> e : sortedEntries(m)) {
            if (!isTorpedoHardpoint(e.getKey())) continue;
            Map<String, Object> gun = Fields.asMap(e.getValue());
            if (gun == null) continue;
            launchers.add(new Components.TorpedoLauncher(
                    f.f64(gun, "shotDelay"),
                    firstNumber(gun.get("rotationSpeed")),
                    f.f64(gun, "numBarrels"),
                    f.f64(gun, "ammoSwitchCoeff"),
                    f.strList(gun, "ammoList")));
        }
        return launchers;
    }

    /** Rust pickled::Dict 的遍历顺序 = key 字典序；按 hardpoint 排序以保持 guns 顺序与金样本一致。 */
    private static List<Map.Entry<String, Object>> sortedEntries(Map<String, Object> m) {
        List<Map.Entry<String, Object>> entries = new ArrayList<>(m.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        return entries;
    }

    private static Components.FireControl buildFireControl(Map<String, Object> m, Fields f) {
        Double maxDistCoef = f.f64(m, "maxDistCoef");
        if (maxDistCoef == null) return null; // 与 Rust 一致：读不到 maxDistCoef 不入表
        Double sigma = f.f64(m, "sigmaCountCoef");
        return new Components.FireControl(maxDistCoef, sigma == null ? 1.0 : sigma);
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────

    /** 任一国别硬点：HP_<nation><kind>_<idx>，对齐 keys.rs hardpoint_kind_matches。 */
    static boolean hardpointKindMatches(String key, String kind) {
        if (key == null || !key.startsWith("HP_")) return false;
        String rest = key.substring(3);
        return rest.length() > 1 + kind.length()
                && rest.startsWith(kind, 1)
                && rest.charAt(1 + kind.length()) == '_';
    }

    static boolean isMainGunHardpoint(String key) {
        return hardpointKindMatches(key, "GM");
    }

    static boolean isSecondaryGunHardpoint(String key) {
        return hardpointKindMatches(key, "GS");
    }

    static boolean isTorpedoHardpoint(String key) {
        return hardpointKindMatches(key, "GT");
    }

    /** rotationSpeed 取第一个数值（可能是 Tuple/List，也可能直接是数字）。 */
    private static Double firstNumber(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        List<Object> l = Fields.asList(v);
        if (l == null) return null;
        for (Object o : l) {
            if (o instanceof Number n) return n.doubleValue();
        }
        return null;
    }

    /** 原始装甲表 {key(=(model<<16)|material) → 厚度 mm}；key 可能是 Long 或数字字符串。 */
    static Map<Long, Double> armorMap(Map<String, Object> fields, String key) {
        Object raw = fields.get(key);
        if (!(raw instanceof Map<?, ?> map)) return Map.of();
        var out = new LinkedHashMap<Long, Double>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            Long k = toLong(e.getKey());
            Double v = e.getValue() instanceof Number n ? n.doubleValue() : null;
            if (k != null && v != null) out.put(k, v);
        }
        return out;
    }

    private static Long toLong(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}