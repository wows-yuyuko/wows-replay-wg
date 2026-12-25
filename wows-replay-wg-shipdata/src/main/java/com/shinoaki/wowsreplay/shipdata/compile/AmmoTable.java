package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.Projectile;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.TorpedoesFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 单船弹药表（{@code ShipVo.ammo}）：本船任何型号、任何武器会用到的弹药各一份原始参数。
 *
 * <p>卡面（{@link ShipVo.Shell} / {@link ShipVo.Torpedo}）只有算好的伤害、穿深、起火率；
 * 弹道计算、跳弹、引信、伤害随航程变化这些要用原始参数，放在这里，按弹药内部名查。</p>
 */
final class AmmoTable {

    private AmmoTable() {
    }

    static Map<String, ShipVo.Ammo> build(ShipVo.Variants variants, ShipVo.Aircraft aircraft,
                                          ShipVo.SpecialAbilities special, GameParamsIndex index) {
        var names = new TreeSet<String>();
        if (variants != null) {
            for (var a : variants.artillery()) for (var g : a.card().mounts()) names.addAll(g.ammo());
            for (var t : variants.torpedoes()) for (var l : t.card().launchers()) names.addAll(l.ammo());
            for (var h : variants.hulls()) {
                if (h.secondaries() != null) for (var m : h.secondaries().mounts()) names.add(m.shell().name());
                for (var s : h.airStrikes()) addPlanes(names, s.aircraft());
                addDepthCharges(names, h.depthCharges());
            }
        }
        if (aircraft != null) for (var s : aircraft.squadrons()) addPlanes(names, s.planes());
        if (special != null && special.alternativeFireMode() != null
                && special.alternativeFireMode().secondaryAmmo() != null) {
            for (var a : special.alternativeFireMode().secondaryAmmo()) names.add(a.name());
        }
        var out = new TreeMap<String, ShipVo.Ammo>();
        for (String name : names) {
            ShipVo.Ammo ammo = ammo(index.byName(name));
            if (ammo != null) out.put(name, ammo);
        }
        return out.isEmpty() ? null : out;
    }

    private static void addPlanes(Set<String> names, List<ShipVo.Plane> planes) {
        for (var p : planes) if (p.ordnance() != null) names.add(p.ordnance().name());
    }

    private static void addDepthCharges(Set<String> names, ShipVo.DepthCharges d) {
        if (d != null) for (var l : d.launchers()) names.addAll(l.ammo());
    }

    private static ShipVo.Ammo ammo(Param param) {
        if (param == null || param.type() != ParamType.PROJECTILE) return null;
        Map<String, Object> f = param.fields();
        boolean torpedo = "Torpedo".equals(param.species());
        String ammoType = f.get("ammoType") instanceof String s && !s.isEmpty() ? s : null;

        // 鱼雷用节、炮弹 / 炸弹 / 火箭用初速 m/s。timeFactor 单列：弹道形状由原始初速决定，不能先乘进去。
        Double speed = num(f, torpedo ? "speed" : "bulletSpeed");
        Double timeFactor = torpedo ? null : num(f, "timeFactor");
        if (timeFactor != null && timeFactor == 1.0) timeFactor = null;

        // HE / SAP 是固定穿深；AP 的穿深要按弹道算，这里不给。
        Double penetration = "HE".equals(ammoType) ? num(f, "alphaPiercingHE")
                : "CS".equals(ammoType) ? num(f, "alphaPiercingCS") : null;

        Double diameter = num(f, "bulletDiametr");
        Double range = null, armingDistance = null;
        Double armingTime = null, visibility = null;
        Boolean deepWater = null;
        Integer torpedoType = null;
        List<ShipVo.DamagePoint> falloff = null;
        if (torpedo) {
            Projectile p = Projectile.of(param);
            range = p.maxDist() == null ? null : p.maxDist() * Constants.BW_TO_BALLISTIC / Constants.KM_TO_M;
            Double run = p.speed() == null ? null : TorpedoesFactory.torpedoArmingRun(p, p.speed());
            armingDistance = run == null ? null : run * Constants.BW_TO_BALLISTIC;
            armingTime = p.armingTime();
            visibility = p.visibilityFactor();
            deepWater = f.get("isDeepWater") instanceof Boolean b ? b : null;
            torpedoType = p.torpedoType() == null ? null : p.torpedoType().intValue();
            var points = new ArrayList<ShipVo.DamagePoint>();
            for (var d : p.distanceOfDamage()) {
                points.add(new ShipVo.DamagePoint(d.distance() * Constants.BW_TO_BALLISTIC, d.coeff()));
            }
            falloff = points.isEmpty() ? null : List.copyOf(points);
        }
        return new ShipVo.Ammo(IdsKeys.unit(param.name()), param.species(), ammoType,
                num(f, "alphaDamage"), num(f, "damage"), diameter == null ? null : diameter * 1000.0, speed, timeFactor,
                num(f, "bulletMass"), num(f, "bulletAirDrag"), num(f, "bulletKrupp"), penetration,
                num(f, "bulletDetonator"), num(f, "bulletDetonatorThreshold"),
                num(f, "bulletRicochetAt"), num(f, "bulletAlwaysRicochetAt"),
                f.get("bulletCap") instanceof Boolean b ? b : null, num(f, "bulletCapNormalizeMaxAngle"),
                num(f, "burnProb"), num(f, "uwCritical"), range, visibility, armingTime, armingDistance,
                deepWater, torpedoType, falloff);
    }

    private static Double num(Map<String, Object> f, String key) {
        return f.get(key) instanceof Number n ? n.doubleValue() : null;
    }
}
