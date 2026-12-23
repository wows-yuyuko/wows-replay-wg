package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.WeaponTables;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.WeaponTables.BurnSpecies;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * 飞机起火（P5；对齐 Rust {@code wows-ship-stats/src/fires.rs} 的 {@code squadrons()} /
 * {@code air_strikes()} / {@code aircraft()}）。
 *
 * <p>squadron：{@code ShipUpgradeInfo} 里的 4 个机队槽（{@code _Fighter}/{@code _DiveBomber}/
 * {@code _TorpedoBomber}/{@code _SkipBomber}）→ 组件 {@code planes} 列表；stock 模块优先、按
 * upgrade 名排序。air strike：hull 的 {@code airSupport} 组件 {@code ammoList}。</p>
 *
 * <p>起火概率：{@link WeaponTables#calculateBurnChance}（按弹药 species 加火箭弹 / 炸弹的技能加成）
 * 再 clamp 到 0..1；结果 {@code <= 0} 的弹药不出源。</p>
 */
public final class AircraftFires {

    private AircraftFires() {
    }

    /**
     * @param qualifier     飞机（Aircraft param）名
     * @param moduleUpgrade 研发机队模块（stock 模块为 false；air strike 恒 false）
     * @param airStrike     true = 空袭（AirStrike sortie）
     */
    public record Source(String qualifier, boolean moduleUpgrade, boolean airStrike,
                         double projectilesPerMinute, double fireChance, double firesPerMinute) {
    }

    /** 所有可起火源：squadron（stock 优先/按 upgrade 名）后接该 hull 的 air strike。 */
    public static List<Source> sources(Ship ship, Selection selection, GameParamsIndex index,
                                       ModifierBundle modifiers) {
        if (index == null) return List.of();
        var out = new ArrayList<Source>();

        List<UpgradeEntry> upgrades = squadronUpgrades(ship);
        upgrades.sort(Comparator.comparing((UpgradeEntry u) -> u.stock() ? 0 : 1).thenComparing(UpgradeEntry::key));
        var seenQualifiers = new HashSet<String>();
        for (UpgradeEntry up : upgrades) {
            for (String plane : up.planes()) {
                Source s = aircraft(ship, index, plane, false, null, modifiers);
                if (s == null) continue;
                if (!seenQualifiers.add(s.qualifier())) continue;
                if (!up.stock()) {
                    // Rust: module_upgrade = matches!(sortie, Sortie::Squadron { module_upgrade: true })
                    s = new Source(s.qualifier(), true, s.airStrike(), s.projectilesPerMinute(), s.fireChance(),
                            s.firesPerMinute());
                }
                out.add(s);
            }
        }

        AirStrike strike = airStrike(ship, selection);
        if (strike != null && strike.reloadTime() != null && strike.reloadTime() > 0) {
            for (String plane : strike.planes()) {
                Source s = aircraft(ship, index, plane, true, strike.reloadTime(), modifiers);
                if (s != null) out.add(s);
            }
        }
        return out;
    }

    /** 组件字段：先查 ship 顶层字段（多数组件在这），再退回 ship.components()。 */
    private static Map<String, Object> componentFields(Ship ship, String name) {
        Map<String, Object> f = Fields.asMap(ship.fields().get(name));
        if (f != null) return f;
        ComponentUnit cu = ship.components().get(name);
        return cu == null ? null : cu.fields();
    }

    private record UpgradeEntry(String key, boolean stock, List<String> planes) {
    }

    private record AirStrike(List<String> planes, Double reloadTime) {
    }

    /** 4 个机队槽的 upgrade → 机队组件的 planes 列表（stock = prev 为空）。 */
    static List<UpgradeEntry> squadronUpgrades(Ship ship) {
        Map<String, Object> sui = Fields.asMap(ship.fields().get("ShipUpgradeInfo"));
        if (sui == null) return List.of();
        var out = new ArrayList<UpgradeEntry>();
        for (var e : sui.entrySet()) {
            Map<String, Object> up = Fields.asMap(e.getValue());
            if (up == null) continue;
            if (!(up.get("ucType") instanceof String ucType)) continue;
            String compKey = switch (ucType) {
                case "_Fighter" -> "fighter";
                case "_DiveBomber" -> "diveBomber";
                case "_TorpedoBomber" -> "torpedoBomber";
                case "_SkipBomber" -> "skipBomber";
                default -> null;
            };
            if (compKey == null) continue;
            Map<String, Object> comps = Fields.asMap(up.get("components"));
            if (comps == null) continue;
            List<Object> names = Fields.asList(comps.get(compKey));
            if (names == null || names.isEmpty()) continue;
            // 机队组件（如 PAUD004_Douglas_SBD2）挂在 ship 顶层字段上（不是 ship.components()）。
            Map<String, Object> compFields = componentFields(ship, String.valueOf(names.get(0)));
            if (compFields == null) continue;
            List<Object> rawPlanes = Fields.asList(compFields.get("planes"));
            if (rawPlanes == null) continue;
            var planes = new ArrayList<String>();
            for (Object o : rawPlanes) if (o instanceof String s && !s.isEmpty()) planes.add(s);
            if (planes.isEmpty()) continue;
            boolean stock = up.get("prev") == null || "".equals(up.get("prev"));
            out.add(new UpgradeEntry(e.getKey(), stock, List.copyOf(planes)));
        }
        return out;
    }

    /** 选中 hull 的 airSupport 组件（ammoList + reloadTime）；没有 → null。 */
    static AirStrike airStrike(Ship ship, Selection selection) {
        if (selection == null || selection.hull() == null) return null;
        UpgradeSlot slot = ship.upgradeInfo().slot("hull");
        if (slot == null) return null;
        UpgradeOption hullOption = null;
        for (UpgradeOption o : slot.options()) if (o.key().equals(selection.hull())) hullOption = o;
        if (hullOption == null) return null;
        List<String> names = hullOption.componentNames("airSupport");
        if (names == null || names.isEmpty()) return null;
        Map<String, Object> f = componentFields(ship, names.get(0));
        if (f == null) return null;
        List<Object> rawPlanes = Fields.asList(f.get("ammoList"));
        if (rawPlanes == null) return null;
        var planes = new ArrayList<String>();
        for (Object o : rawPlanes) if (o instanceof String s && !s.isEmpty()) planes.add(s);
        if (planes.isEmpty()) return null;
        Double reload = f.get("reloadTime") instanceof Number n ? n.doubleValue() : null;
        return new AirStrike(List.copyOf(planes), reload);
    }

    /**
     * 一架飞机的起火输出（fires.rs:320-365）。缺失必需字段 → null（该 source 不产出）。
     *
     * @param airStrikeReload null = squadron；否则为 air strike 的 reloadTime（秒）
     */
    static Source aircraft(Ship ship, GameParamsIndex index, String plane, boolean airStrike,
                           Double airStrikeReload, ModifierBundle modifiers) {
        Param p = index.byName(plane);
        if (p == null) return null;
        Map<String, Object> f = Fields.asMap(p.fields());
        if (f == null) return null;

        if (!(f.get("bombName") instanceof String bombName) || bombName.isEmpty()) return null;
        Param ordnance = index.byName(bombName);
        if (ordnance == null) return null;
        Map<String, Object> of = Fields.asMap(ordnance.fields());
        Double burnProb = of == null ? null : num(of.get("burnProb"));
        if (burnProb == null) return null;
        BurnSpecies species = burnSpecies(ordnance.species());
        boolean isSmall = WeaponTables.isSmallProjectile(species, num(of.get("bulletDiametr")),
                Constants.SMALL_PROJECTILE_MAX_DIAMETER_M);
        double chance = Math.clamp(
                WeaponTables.calculateBurnChance(species, ship.tier(), burnProb, modifiers, isSmall), 0.0, 1.0);
        if (chance <= 0.0) return null;

        Integer squadronSize = count(f.get("numPlanesInSquadron"));
        Integer attackerSize = count(f.get("attackerSize"));
        Integer attackCount = count(f.get("attackCount"));
        Integer projectilesPerAttack = count(f.get("projectilesPerAttack"));
        Integer payloadPerPlane = attackCount == null || projectilesPerAttack == null
                ? null : attackCount * projectilesPerAttack;

        double ppm;
        if (airStrike) {
            if (airStrikeReload == null || airStrikeReload <= 0.0) return null;
            if (squadronSize == null || payloadPerPlane == null) return null;
            double perStrike = (double) squadronSize * payloadPerPlane;
            ppm = perStrike * 60.0 / airStrikeReload;
        } else {
            if (squadronSize == null || attackerSize == null || attackerSize == 0) return null;
            int attacksPerSortie = squadronSize / attackerSize;
            double interval;
            if (attacksPerSortie > 1) {
                Double cooldown = num(f.get("attackCooldown"));
                if (cooldown == null) return null;
                interval = cooldown;
            } else {
                Map<String, Object> hangar = Fields.asMap(f.get("hangarSettings"));
                if (hangar == null) return null;
                Integer restorePlanes = count(hangar.get("restoreAmount"));
                Double restoreTime = num(hangar.get("timeToRestore"));
                if (restorePlanes == null || restorePlanes <= 0 || restoreTime == null) return null;
                int restores = (int) Math.ceil(attackerSize / (double) restorePlanes);
                interval = restoreTime * restores;
            }
            if (interval <= 0.0) return null;
            Integer payloadPerAttack = payloadPerPlane == null || attackerSize == null
                    ? null : attackerSize * payloadPerPlane;
            if (payloadPerAttack == null) return null;
            ppm = payloadPerAttack * 60.0 / interval;
        }

        return new Source(plane, false, airStrike, ppm, chance, ppm * chance);
    }

    /** 弹药 species → calculateBurnChance 的分支（weapon_tables.rs {@code BurnSpecies::from_species}）。 */
    private static BurnSpecies burnSpecies(String species) {
        return switch (species) {
            case "Artillery" -> BurnSpecies.Artillery;
            case "Rocket" -> BurnSpecies.Rocket;
            case "Bomb", "SkipBomb" -> BurnSpecies.PlaneBomb;
            case null, default -> BurnSpecies.Other;
        };
    }

    private static Integer count(Object v) {
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 0 && d == Math.floor(d)) return (int) Math.round(d);
        }
        return null;
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }
}
