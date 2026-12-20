package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Projectile 实体（炮弹/鱼雷/炸弹）的卡面字段快照；字段名见 {@link #of} 的读取键。
 */
public record Projectile(
        String name,
        String ammoType,
        Double alphaDamage,
        Double damage,
        Double speed,
        Double maxDist,
        Double visibilityFactor,
        List<FalloffPoint> distanceOfDamage,
        Double armingTime,
        Double maneuverDist,
        Double bulletDiametr,
        Double bulletSpeed,
        Double timeFactor,
        Double alphaPiercingHe,
        Double alphaPiercingCs,
        Double burnProb,
        Double uwCritical,
        Long torpedoType) {

    /** {@code distanceOfDamage} 的一项：距离(BW)/系数。 */
    public record FalloffPoint(double distance, double coeff) {
    }

    /** 由 GameParams Projectile 实体构建；非 Projectile 返回 null。 */
    public static Projectile of(Param param) {
        if (param == null || param.type() != ParamType.PROJECTILE) return null;
        Map<String, Object> f = param.fields();
        var fields = new Fields();

        List<FalloffPoint> falloff = new ArrayList<>();
        List<Object> pairs = fields.list(f, "distanceOfDamage");
        if (pairs != null) {
            for (Object o : pairs) {
                List<Object> pair = Fields.asList(o);
                if (pair != null && pair.size() >= 2
                        && pair.get(0) instanceof Number a && pair.get(1) instanceof Number b) {
                    falloff.add(new FalloffPoint(a.doubleValue(), b.doubleValue()));
                }
            }
        }

        return new Projectile(
                param.name(),
                fields.str(f, "ammoType"),
                fields.f64(f, "alphaDamage"),
                fields.f64(f, "damage"),
                fields.f64(f, "speed"),
                fields.f64(f, "maxDist"),
                fields.f64(f, "visibilityFactor"),
                falloff,
                fields.f64(f, "armingTime"),
                fields.f64(f, "maneuverDist"),
                fields.f64(f, "bulletDiametr"),
                fields.f64(f, "bulletSpeed"),
                fields.f64(f, "timeFactor"),
                fields.f64(f, "alphaPiercingHE"),
                fields.f64(f, "alphaPiercingCS"),
                fields.f64(f, "burnProb"),
                fields.f64(f, "uwCritical"),
                fields.l64(f, "torpedoType"));
    }
}
