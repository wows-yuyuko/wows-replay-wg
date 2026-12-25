package com.shinoaki.wowsreplay.shipdata.aircraft;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.ttx.ConsumablesBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 机组 / 空袭 / 深弹 明细（P5 收尾；参考 wows-query {@code aircraft.rs} 的字段，但只出数据、不做查询层描述）。
 *
 * <ul>
 *   <li>squadrons：ShipUpgradeInfo 的 4 个机队槽（_Fighter/_DiveBomber/_TorpedoBomber/_SkipBomber）→
 *       各自的机队组件 {@code planes} 列表（含 stock 与研发模块）。</li>
 *   <li>airStrikes：hull 的 {@code airSupport} 组件 → {@code ammoList} 飞机 + chargesNum/reloadTime/maxDist/minDist。</li>
 *   <li>depthCharges：hull 的 {@code depthCharges} 组件 → maxPacks/reloadTime/numShots + HP_* 发射器。</li>
 * </ul>
 */
public final class AircraftDetails {

    private AircraftDetails() {
    }

    private static final String[] SLOT_UC = {"_Fighter", "_DiveBomber", "_TorpedoBomber", "_SkipBomber"};
    private static final String[] SLOT_KEY = {"fighter", "diveBomber", "torpedoBomber", "skipBomber"};

    public static ShipVo.Aircraft build(Ship ship, GameParamsIndex index) {
        if (index == null) return null;
        List<ShipVo.Squadron> squadrons = squadrons(ship, index);
        ShipVo.AirStrike airStrike = airStrike(ship, index);
        ShipVo.DepthCharges depthCharges = depthCharges(ship);
        if (squadrons.isEmpty() && airStrike == null && depthCharges == null) return null;
        return new ShipVo.Aircraft(squadrons,
                airStrike == null ? List.of() : List.of(airStrike), depthCharges);
    }

    // ── squadrons ─────────────────────────────────────────────────────────

    public static List<ShipVo.Squadron> squadrons(Ship ship, GameParamsIndex index) {
        Map<String, Object> sui = Fields.asMap(ship.fields().get("ShipUpgradeInfo"));
        if (sui == null) return List.of();

        record Raw(int order, String slot, String upgrade, boolean stock, List<String> planes) {
        }
        var raw = new ArrayList<Raw>();
        int order = 0;
        for (var e : sui.entrySet()) {
            Map<String, Object> up = Fields.asMap(e.getValue());
            if (up == null) continue;
            if (!(up.get("ucType") instanceof String ucType)) continue;
            String slot = null;
            for (int i = 0; i < SLOT_UC.length; i++) if (SLOT_UC[i].equals(ucType)) slot = SLOT_KEY[i];
            if (slot == null) continue;
            Map<String, Object> comps = Fields.asMap(up.get("components"));
            if (comps == null) continue;
            List<Object> names = Fields.asList(comps.get(slot));
            if (names == null || names.isEmpty()) continue;
            Map<String, Object> compFields = componentFields(ship, String.valueOf(names.get(0)));
            if (compFields == null) continue;
            List<String> planes = strList(compFields.get("planes"));
            if (planes.isEmpty()) continue;
            boolean stock = up.get("prev") == null || "".equals(up.get("prev"));
            raw.add(new Raw(order++, slot, e.getKey(), stock, planes));
        }
        // slot 顺序 → stock 优先 → upgrade 名
        raw.sort((a, b) -> {
            int c = Integer.compare(slotIndex(a.slot()), slotIndex(b.slot()));
            if (c != 0) return c;
            c = Boolean.compare(!a.stock(), !b.stock());
            if (c != 0) return c;
            return a.upgrade().compareTo(b.upgrade());
        });

        var out = new ArrayList<ShipVo.Squadron>(raw.size());
        for (Raw r : raw) {
            var planes = new ArrayList<ShipVo.Plane>(r.planes().size());
            for (String pn : r.planes()) {
                ShipVo.Plane p = plane(pn, index, r.slot());
                if (p != null) planes.add(p);
            }
            out.add(new ShipVo.Squadron(r.slot(), r.upgrade(), r.stock(), List.copyOf(planes)));
        }
        return List.copyOf(out);
    }

    private static int slotIndex(String slot) {
        for (int i = 0; i < SLOT_KEY.length; i++) if (SLOT_KEY[i].equals(slot)) return i;
        return 99;
    }

    // ── aircraft ──────────────────────────────────────────────────────────

    /** 一架飞机（Aircraft param）→ Plane；param 不存在 → null。 */
    public static ShipVo.Plane plane(String name, GameParamsIndex index, String role) {
        if (name == null || index == null) return null;
        Param p = index.byName(name);
        if (p == null) return null;
        Map<String, Object> f = Fields.asMap(p.fields());
        if (f == null) return null;

        ShipVo.HangarRestore hangar = null;
        Map<String, Object> hs = Fields.asMap(f.get("hangarSettings"));
        if (hs != null) {
            Integer rp = intOf(hs.get("restoreAmount"));
            Double tt = num(hs.get("timeToRestore"));
            if (rp != null && tt != null) hangar = new ShipVo.HangarRestore(rp, tt);
        }
        Double angle = num(f.get("angleOfDive"));
        if (angle != null && angle == 0.0) angle = null; // Rust: 0 = 不俯冲 → None

        String bombName = f.get("bombName") instanceof String s && !s.isEmpty() ? s : null;
        ShipVo.Ordnance ordnance = bombName == null ? null : ordnance(bombName, index);

        // 航速：speedMoveWithBomb 是巡航航速，speedMin / speedMax 是对它的倍率；加速时长 = 燃料量，回满 = 燃料量 / 每秒回复。
        Double cruise = num(f.get("speedMoveWithBomb"));
        Double boostTime = num(f.get("maxForsageAmount"));
        Double boostRegen = num(f.get("forsageRegeneration"));
        List<ShipVo.Consumable> consumables = ConsumablesBuilder.planeConsumables(f, index);

        return new ShipVo.Plane(name, role, strList(f.get("planeSubtype")),
                intOf(f.get("numPlanesInSquadron")), intOf(f.get("attackerSize")),
                intOf(f.get("attackCount")), intOf(f.get("projectilesPerAttack")),
                num(f.get("attackCooldown")), cruise, angle, hangar, ordnance,
                IdsKeys.unit(name), num(f.get("maxHealth")),
                times(cruise, num(f.get("speedMin"))), times(cruise, num(f.get("speedMax"))),
                boostTime, boostTime == null || boostRegen == null || boostRegen <= 0.0 ? null : boostTime / boostRegen,
                num(f.get("visibilityFactor")),
                num(f.get("preparationTime")), num(f.get("aimingTime")), num(f.get("attackInterval")),
                hs == null ? null : intOf(hs.get("maxValue")), hs == null ? null : intOf(hs.get("startValue")),
                num(f.get("damageTakenMultiplier")), num(f.get("attackerDamageTakenMultiplier")),
                consumables.isEmpty() ? null : consumables);
    }

    /** 机载弹药（Projectile param）→ Ordnance。 */
    public static ShipVo.Ordnance ordnance(String name, GameParamsIndex index) {
        Param p = index.byName(name);
        if (p == null) return null;
        Map<String, Object> f = Fields.asMap(p.fields());
        if (f == null) return null;
        return new ShipVo.Ordnance(name,
                str(f.get("planeAmmoType")), p.species(), str(f.get("ammoType")),
                num(f.get("alphaDamage")), num(f.get("damage")), num(f.get("burnProb")),
                num(f.get("uwCritical")), num(f.get("alphaPiercingHE")),
                num(f.get("bulletDiametr")), num(f.get("bulletMass")), num(f.get("bulletSpeed")),
                num(f.get("speed")), num(f.get("maxDist")), num(f.get("fallingTimeCoef")));
    }

    // ── air strike ────────────────────────────────────────────────────────

    public static ShipVo.AirStrike airStrike(Ship ship, GameParamsIndex index) {
        return airStrike(ship, baselineHullOption(ship), index);
    }

    public static ShipVo.AirStrike airStrike(Ship ship, UpgradeOption hull, GameParamsIndex index) {
        if (hull == null) return null;
        List<String> comps = hull.componentNames("airSupport");
        if (comps.isEmpty()) return null;
        Map<String, Object> f = componentFields(ship, comps.get(0));
        if (f == null) return null;
        List<String> planeNames = strList(f.get("ammoList"));
        if (planeNames.isEmpty()) return null;
        var aircraft = new ArrayList<ShipVo.Plane>();
        for (String pn : planeNames) {
            ShipVo.Plane p = plane(pn, index, "airStrike");
            if (p != null) aircraft.add(p);
        }
        return new ShipVo.AirStrike(planeNames, List.copyOf(aircraft), intOf(f.get("chargesNum")),
                num(f.get("reloadTime")), num(f.get("maxDist")), num(f.get("minDist")),
                num(f.get("maxPlaneFlightDist")), num(f.get("timeBetweenShots")), num(f.get("timeFromHeaven")),
                num(f.get("flyAwayTime")), num(f.get("climbAngle")));
    }

    // ── depth charges ────────────────────────────────────────────────────

    public static ShipVo.DepthCharges depthCharges(Ship ship) {
        return depthCharges(ship, baselineHullOption(ship));
    }

    public static ShipVo.DepthCharges depthCharges(Ship ship, UpgradeOption hull) {
        if (hull == null) return null;
        List<String> comps = hull.componentNames("depthCharges");
        if (comps.isEmpty()) return null;

        Integer maxPacks = null;
        Double reloadTime = null;
        Integer numShots = null;
        var launchers = new ArrayList<ShipVo.DepthChargeLauncher>();

        for (String cn : comps) {
            Map<String, Object> f = componentFields(ship, cn);
            if (f == null) continue;
            if (maxPacks == null) maxPacks = intOf(f.get("maxPacks"));
            if (reloadTime == null) reloadTime = num(f.get("reloadTime"));
            if (numShots == null) numShots = intOf(f.get("numShots"));

            var keys = new ArrayList<>(f.keySet());
            Collections.sort(keys);
            for (String key : keys) {
                if (!key.startsWith("HP_")) continue;
                Map<String, Object> l = Fields.asMap(f.get(key));
                if (l == null) continue;
                launchers.add(new ShipVo.DepthChargeLauncher(key, intOf(l.get("numBombs")),
                        strList(l.get("ammoList"))));
            }
        }
        if (maxPacks == null && reloadTime == null && launchers.isEmpty()) return null;
        launchers.sort((a, b) -> a.hardpoint().compareTo(b.hardpoint()));
        return new ShipVo.DepthCharges(maxPacks, reloadTime, numShots, List.copyOf(launchers));
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private static UpgradeOption baselineHullOption(Ship ship) {
        UpgradeSlot slot = ship.upgradeInfo().slot("hull");
        return slot == null ? null : slot.baselineOption();
    }

    static Map<String, Object> componentFields(Ship ship, String name) {
        Map<String, Object> f = Fields.asMap(ship.fields().get(name));
        if (f != null) return f;
        ComponentUnit cu = ship.components().get(name);
        return cu == null ? null : cu.fields();
    }

    static List<String> strList(Object v) {
        List<Object> l = Fields.asList(v);
        if (l == null) return List.of();
        var out = new ArrayList<String>();
        for (Object o : l) if (o instanceof String s && !s.isEmpty()) out.add(s);
        return List.copyOf(out);
    }

    static String str(Object v) {
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    private static Double times(Double a, Double b) {
        return a == null || b == null ? null : a * b;
    }

    static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    static Integer intOf(Object v) {
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 0 && d == Math.floor(d)) return (int) Math.round(d);
        }
        return null;
    }
}
