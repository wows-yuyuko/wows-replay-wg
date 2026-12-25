package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.aircraft.AircraftDetails;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.ttx.AntiAirDefense;
import com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 各型号的数值（05 文档 §3.8）：把 {@link Orchestrator} 对每个可装组合各算一次，按「谁决定谁」拆开存。
 *
 * <p>不做全组合：船体决定的值按船体存，主炮按（组件, 射控）存，鱼雷按组件存。
 * 所有数值都不含加成。只有一个型号的槽位也照样输出，页面不用分两套读法。</p>
 */
final class VariantsBuilder {

    private static final ModifierBundle NONE = ModifierBundle.identity();

    /** 船体字段 → 分段名。GameParams 里其余的 hitlocation（弹药库、转向舱外壳等）页面不用，不输出。 */
    private static final Map<String, String> SECTIONS = sections();

    /** 倒车航速经验式：最高航速 / 4 + 4.9（GameParams 没有这个值；口径沿用站内现有数据）。 */
    private static final double REVERSE_COEF = 0.25;
    private static final double REVERSE_BASE_KN = 4.9;

    private VariantsBuilder() {
    }

    private static Map<String, String> sections() {
        var m = new LinkedHashMap<String, String>();
        m.put("Cit", "citadel");
        m.put("Cas", "casemate");
        m.put("Bow", "bow");
        m.put("St", "stern");
        m.put("SS", "superstructure");
        m.put("SG", "auxiliaryRooms");
        m.put("Hull", "hull");
        return m;
    }

    static ShipVo.Variants build(Ship ship, GameParamsIndex index) {
        List<UpgradeOption> hulls = options(ship, "hull");
        if (hulls.isEmpty()) return null;
        var hullVariants = new ArrayList<ShipVo.HullVariant>(hulls.size());
        for (UpgradeOption hull : hulls) hullVariants.add(hull(ship, hull, index));
        return new ShipVo.Variants(List.copyOf(hullVariants), artillery(ship, hulls, index),
                torpedoes(ship, hulls, index));
    }

    // ── 船体 ─────────────────────────────────────────────────────────────

    private static ShipVo.HullVariant hull(Ship ship, UpgradeOption hull, GameParamsIndex index) {
        var card = Orchestrator.shipStats(ship, new Selection(hull.key(), null, null, null, null), NONE, index)
                .toBlueprint();
        Map<String, Object> fields = fieldsOf(ship, first(hull, "hull"));
        ShipVo.AirStrike airStrike = AircraftDetails.airStrike(ship, hull, index);
        return new ShipVo.HullVariant(hull.key(), card.durability(), mobility(ship, hull, fields, index),
                card.underwaterMobility(), card.armor(), card.battery(), card.secondaries(), card.visibility(),
                submarineVisibility(fields), survivability(fields), antiAir(ship, hull),
                airStrike == null ? List.of() : List.of(airStrike), AircraftDetails.depthCharges(ship, hull),
                hullSpec(fields), hullModuleHp(ship, hull));
    }

    private static List<ShipVo.MobilityVariant> mobility(Ship ship, UpgradeOption hull, Map<String, Object> fields,
                                                         GameParamsIndex index) {
        var engines = new ArrayList<String>();
        for (UpgradeOption e : options(ship, "engine")) engines.add(e.key());
        if (engines.isEmpty()) engines.add(null);
        Double top = fields == null ? null : num(fields.get("maxSpeed"));
        Double reverse = top == null || top <= 0.0 ? null : top * REVERSE_COEF + REVERSE_BASE_KN;
        var out = new ArrayList<ShipVo.MobilityVariant>(engines.size());
        for (String engine : engines) {
            var m = Orchestrator.shipStats(ship, new Selection(hull.key(), engine, null, null, null), NONE, index)
                    .mobility();
            if (m == null) continue;
            out.add(new ShipVo.MobilityVariant(engine, m.speed(), reverse, m.turningRadius(), m.rudderTime()));
        }
        return List.copyOf(out);
    }

    /** {@code visibilityFactorsBySubmarine}：深度状态 → 被潜艇发现的距离（km）；0 = 该深度看不见，照实输出。 */
    private static Map<String, Double> submarineVisibility(Map<String, Object> hull) {
        Map<String, Object> raw = hull == null ? null : Fields.asMap(hull.get("visibilityFactorsBySubmarine"));
        if (raw == null) return null;
        var out = new TreeMap<String, Double>();
        for (var e : raw.entrySet()) if (e.getValue() instanceof Number n) out.put(e.getKey(), n.doubleValue());
        return out.isEmpty() ? null : out;
    }

    private static ShipVo.Survivability survivability(Map<String, Object> hull) {
        if (hull == null) return null;
        Double health = num(hull.get("health"));
        var sections = new ArrayList<ShipVo.Section>();
        for (var e : SECTIONS.entrySet()) {
            Map<String, Object> part = Fields.asMap(hull.get(e.getKey()));
            if (part == null) continue;
            Double hp = num(part.get("maxHP"));
            // 部分船的上层建筑拆成 SS + SSC 两段，港口里显示的是合计。
            Map<String, Object> second = "SS".equals(e.getKey()) ? Fields.asMap(hull.get("SSC")) : null;
            Double secondHp = second == null ? null : num(second.get("maxHP"));
            if (hp != null && secondHp != null) hp = hp + secondHp;
            Double regen = num(part.get("regeneratedHPPart"));
            // 165500 / 1000000 之类是「不限」的占位：比全船血量还大的上限永远碰不到。
            if (hp != null && health != null && hp > health) hp = null;
            if (hp != null || regen != null) sections.add(new ShipVo.Section(e.getValue(), hp, regen));
        }
        var fire = nodes(hull.get("burnNodes"));
        var flood = nodes(hull.get("floodNodes"));
        if (sections.isEmpty() && fire.isEmpty() && flood.isEmpty()) return null;
        return new ShipVo.Survivability(List.copyOf(sections), fire, flood);
    }

    /** {@code [[系数, 每秒百分比, 持续秒数], …]}。 */
    private static List<ShipVo.DamageNode> nodes(Object raw) {
        List<Object> items = Fields.asList(raw);
        if (items == null) return List.of();
        var out = new ArrayList<ShipVo.DamageNode>(items.size());
        for (Object item : items) {
            List<Object> t = Fields.asList(item);
            if (t == null || t.size() != 3) continue;
            out.add(new ShipVo.DamageNode(num(t.get(0)), num(t.get(1)), num(t.get(2))));
        }
        return List.copyOf(out);
    }

    /** 船体尺寸、排水量、吃水、甲板高度、引擎功率；一个都没有 → null。 */
    static ShipVo.Hull hullSpec(Map<String, Object> hull) {
        if (hull == null) return null;
        List<Object> size = Fields.asList(hull.get("size"));
        Double tonnage = num(hull.get("tonnage"));
        Double length = at(size, 0), width = at(size, 1), height = at(size, 2);
        Double deck = num(hull.get("deckHeight")), draft = num(hull.get("draft")), power = num(hull.get("enginePower"));
        if (tonnage == null && length == null && width == null && height == null
                && deck == null && draft == null && power == null) return null;
        return new ShipVo.Hull(tonnage == null ? null : (int) Math.round(tonnage), length, width, height,
                deck, draft, power);
    }

    // ── 防空 ─────────────────────────────────────────────────────────────

    /** 高平两用炮的 aura 在主炮组件里，所以按主炮逐个算；全都一样时合成一条、不写 {@code artillery}。 */
    private static List<ShipVo.AntiAir> antiAir(Ship ship, UpgradeOption hull) {
        var arts = new ArrayList<String>();
        for (UpgradeOption a : options(ship, "artillery")) {
            if (ComponentResolution.componentOnHull(ship, hull.key(), a.key(), "artillery") != null) arts.add(a.key());
        }
        if (arts.isEmpty()) arts.add(null);
        var byCard = new LinkedHashMap<ShipVo.AntiAir, List<String>>();
        for (String art : arts) {
            ShipVo.AntiAir card = antiAirCard(ship, new Selection(hull.key(), null, art, null, null));
            if (card != null) byCard.computeIfAbsent(card, k -> new ArrayList<>()).add(art);
        }
        var out = new ArrayList<ShipVo.AntiAir>(byCard.size());
        for (var e : byCard.entrySet()) {
            ShipVo.AntiAir c = e.getKey();
            boolean all = e.getValue().size() == arts.size();
            out.add(all ? c : new ShipVo.AntiAir(List.copyOf(e.getValue()), c.bands(), c.flak(), c.prioritySector()));
        }
        return List.copyOf(out);
    }

    private static ShipVo.AntiAir antiAirCard(Ship ship, Selection selection) {
        AntiAirDefense.Defense d = AntiAirDefense.defense(ship, selection, NONE, null);
        if (d == null) return null;
        var bands = d.bands().stream().map(b -> new ShipVo.AntiAirBand(b.band().key(),
                b.auras().stream().map(a -> new ShipVo.AntiAirAura(a.damage(), a.dps(), a.hitChance(),
                        a.minRangeKm(), a.maxRangeKm())).toList(),
                b.mounts().stream().map(m -> new ShipVo.AntiAirMount(m.gun(), IdsKeys.unit(m.gun()), m.caliber(),
                        m.barrels(), m.count())).toList())).toList();
        List<ShipVo.Flak> flak = d.flak() == null ? List.of() : d.flak().auras().stream()
                .map(f -> new ShipVo.Flak(f.band().key(), f.bursts(), f.damage(), f.hitChance(), f.minRangeKm(),
                        f.maxRangeKm())).toList();
        if (bands.isEmpty() && flak.isEmpty()) return null;
        return new ShipVo.AntiAir(null, bands, flak, prioritySector(ship, selection));
    }

    static ShipVo.PrioritySector prioritySector(Ship ship, Selection selection) {
        var ps = AntiAirDefense.prioritySector(ship, selection, NONE);
        return ps == null ? null
                : new ShipVo.PrioritySector(ps.instantDamage(), ps.strength(), ps.duration(), ps.cooldown());
    }

    // ── 主炮 / 鱼雷 ──────────────────────────────────────────────────────

    private static List<ShipVo.ArtilleryVariant> artillery(Ship ship, List<UpgradeOption> hulls, GameParamsIndex index) {
        var fireControls = new ArrayList<String>();
        for (UpgradeOption f : options(ship, "fireControl")) fireControls.add(f.key());
        if (fireControls.isEmpty()) fireControls.add(null);
        var out = new ArrayList<ShipVo.ArtilleryVariant>();
        for (UpgradeOption art : options(ship, "artillery")) {
            for (var e : hullsByComponent(ship, hulls, art, "artillery").entrySet()) {
                List<ShipVo.ModuleHp> hp = moduleHp(fieldsOf(ship, e.getKey()), "GM", "artillery");
                for (String fc : fireControls) {
                    var card = Orchestrator.shipStats(ship,
                            new Selection(e.getValue().get(0), null, art.key(), null, fc), NONE, index)
                            .toBlueprint().artillery();
                    if (card == null) continue;
                    out.add(new ShipVo.ArtilleryVariant(art.key(), fc, List.copyOf(e.getValue()), card, hp));
                }
            }
        }
        return List.copyOf(out);
    }

    private static List<ShipVo.TorpedoesVariant> torpedoes(Ship ship, List<UpgradeOption> hulls, GameParamsIndex index) {
        var out = new ArrayList<ShipVo.TorpedoesVariant>();
        for (UpgradeOption torp : options(ship, "torpedoes")) {
            for (var e : hullsByComponent(ship, hulls, torp, "torpedoes").entrySet()) {
                var card = Orchestrator.shipStats(ship,
                        new Selection(e.getValue().get(0), null, null, torp.key(), null), NONE, index)
                        .toBlueprint().torpedoes();
                if (card == null) continue;
                Map<String, Object> fields = fieldsOf(ship, e.getKey());
                Boolean single = fields != null && fields.get("useOneShot") instanceof Boolean b ? b : null;
                out.add(new ShipVo.TorpedoesVariant(torp.key(), List.copyOf(e.getValue()), single, card,
                        moduleHp(fields, "GT", "torpedoes")));
            }
        }
        return List.copyOf(out);
    }

    /** 这个型号在各船体上实际装的组件 → 装它的船体；装不上的船体不出现。 */
    private static Map<String, List<String>> hullsByComponent(Ship ship, List<UpgradeOption> hulls,
                                                              UpgradeOption option, String compKey) {
        var out = new LinkedHashMap<String, List<String>>();
        for (UpgradeOption hull : hulls) {
            String comp = ComponentResolution.componentOnHull(ship, hull.key(), option.key(), compKey);
            if (comp != null) out.computeIfAbsent(comp, k -> new ArrayList<>()).add(hull.key());
        }
        return out;
    }

    // ── 炮座血量 ─────────────────────────────────────────────────────────

    /** 船体自带的副炮和防空炮。 */
    private static List<ShipVo.ModuleHp> hullModuleHp(Ship ship, UpgradeOption hull) {
        var out = new ArrayList<ShipVo.ModuleHp>();
        out.addAll(moduleHp(fieldsOf(ship, first(hull, "atba")), "GS", "secondary"));
        // 防空组件里的炮座不全叫 GA（英系 40 mm 就叫 GM），整个组件都算防空炮。
        out.addAll(moduleHp(fieldsOf(ship, first(hull, "airDefense")), "G[A-Z]", "aa"));
        return List.copyOf(out);
    }

    /** 白板配置的全部炮座血量（{@code extras.moduleHp}）。 */
    static List<ShipVo.ModuleHp> moduleHp(Ship ship, Selection s) {
        var out = new ArrayList<ShipVo.ModuleHp>();
        if (s.artillery() != null) {
            out.addAll(moduleHp(fieldsOf(ship, ComponentResolution.componentOnHull(ship, s, s.artillery(),
                    "artillery")), "GM", "artillery"));
        }
        if (s.torpedoes() != null) {
            out.addAll(moduleHp(fieldsOf(ship, ComponentResolution.componentOnHull(ship, s, s.torpedoes(),
                    "torpedoes")), "GT", "torpedoes"));
        }
        for (UpgradeOption hull : options(ship, "hull")) {
            if (hull.key().equals(s.hull())) out.addAll(hullModuleHp(ship, hull));
        }
        return out.isEmpty() ? null : List.copyOf(out);
    }

    /**
     * 组件里 {@code HP_<国别><kind>_n} 硬点（{@code kind} 是正则）的血量：炮座自带一个 {@code HitLocation*}，{@code maxHP} 就是它的血量。
     * 按（口径, 血量, 装填）合并计数，口径大的在前。
     */
    private static List<ShipVo.ModuleHp> moduleHp(Map<String, Object> component, String kind, String group) {
        if (component == null) return List.of();
        record Key(Double caliber, Double hp, Double reload) {
        }
        var counts = new LinkedHashMap<Key, Integer>();
        for (var e : new TreeMap<>(component).entrySet()) {
            if (!e.getKey().matches("HP_." + kind + "_.*")) continue;
            Map<String, Object> mount = Fields.asMap(e.getValue());
            if (mount == null) continue;
            Double hp = null;
            for (var m : mount.entrySet()) {
                if (!m.getKey().startsWith("HitLocation")) continue;
                Map<String, Object> loc = Fields.asMap(m.getValue());
                if (loc != null) hp = num(loc.get("maxHP"));
            }
            if (hp == null) continue;
            Double diameter = num(mount.get("barrelDiameter"));
            counts.merge(new Key(diameter == null ? null : diameter * 1000.0, hp, num(mount.get("shotDelay"))),
                    1, Integer::sum);
        }
        return counts.entrySet().stream()
                .sorted((a, b) -> Double.compare(or0(b.getKey().caliber()), or0(a.getKey().caliber())))
                .map(e -> new ShipVo.ModuleHp(group, e.getKey().caliber(), e.getKey().hp(), e.getKey().reload(),
                        e.getValue()))
                .toList();
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private static List<UpgradeOption> options(Ship ship, String slot) {
        UpgradeSlot s = ship.upgradeInfo().slot(slot);
        return s == null ? List.of() : s.options();
    }

    private static String first(UpgradeOption option, String compKey) {
        List<String> names = option.componentNames(compKey);
        return names.isEmpty() ? null : names.get(0);
    }

    private static Map<String, Object> fieldsOf(Ship ship, String component) {
        ComponentUnit cu = component == null ? null : ship.component(component);
        return cu == null ? null : cu.fields();
    }

    private static double or0(Double v) {
        return v == null ? 0.0 : v;
    }

    private static Double at(List<Object> list, int i) {
        return list == null || list.size() <= i ? null : num(list.get(i));
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }
}
