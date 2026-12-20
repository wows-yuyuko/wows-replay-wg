package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.Components.BuoyancyState;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

/**
 * 水下机动分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code underwater_mobility}，284-345 行；
 * 客户端 {@code FactoryUnderwaterMobility.py:6-17}）。不能下潜的船（{@code depthSpeedCoefs} 为空）→ null。
 */
public final class UnderwaterMobilityFactory {

    private UnderwaterMobilityFactory() {
    }

    /**
     * <ul>
     *   <li>{@code periscopeSpeed} = {@code maxSpeed * buoyancyStates["PERISCOPE"][1] * coef("speedCoef")
     *       * coef("speedCoefBattery")}（{@code BuoyancyOwner.py:94}、{@code ShipPhysics.py:167-168}；
     *       modifier 为潜望镜深度的 {@code getShipSpeedCoef}，{@code ModifiersApply.py:538-541}）；
     *       {@code maxSpeed} 或 PERISCOPE 状态缺省 → null。</li>
     *   <li>{@code speed} = {@code maxSpeed * max(DEEP_WATER, DEEP_WATER_INVUL 的系数) * coef("speedCoef")
     *       * coef("speedCoefUW")}（{@code PreprocessedHull.py:26}、{@code BuoyancyCommon.py:35}；
     *       {@code ModifiersApply.py:543-544}）；两个深水状态都不存在 → null。</li>
     *   <li>{@code rudderTime} = {@code buoyancyRudderTime * 2.0 / 2.61 * coef("buoyancyRudderTimeCoeff")}
     *       （{@code PreprocessedHull.py:24}、{@code FactoryUnderwaterMobility.py:16}）。缺省 → null。</li>
     *   <li>{@code buoyancySpeed} = {@code hull.maxBuoyancySpeed} 直接透传
     *       （{@code FactoryUnderwaterMobility.py:17}，无 modifier）。</li>
     * </ul>
     */
    public static ShipStats.UnderwaterMobility underwaterMobility(Components.Hull hull, ModifierBundle modifiers) {
        if (hull == null) return null;
        if (hull.depthSpeedCoefs().isEmpty()) return null;

        Double maxSpeed = hull.maxSpeed();

        Double periscopeSpeed = null;
        Double periscopeCoef = stateCoef(hull, BuoyancyState.PERISCOPE);
        if (maxSpeed != null && periscopeCoef != null) {
            double base = maxSpeed * periscopeCoef;
            periscopeSpeed = base * modifiers.coef("speedCoef") * modifiers.coef("speedCoefBattery");
        }

        // Rust: [DEEP_WATER, DEEP_WATER_INVUL].filter_map(state_coef).reduce(f32::max)。
        Double deepWater = stateCoef(hull, BuoyancyState.DEEP_WATER);
        Double deepWaterInvul = stateCoef(hull, BuoyancyState.DEEP_WATER_INVUL);
        Double submergedCoef = deepWater;
        if (deepWaterInvul != null) {
            submergedCoef = submergedCoef == null ? deepWaterInvul : maxNum(submergedCoef, deepWaterInvul);
        }

        Double speed = null;
        if (maxSpeed != null && submergedCoef != null) {
            double base = maxSpeed * submergedCoef;
            speed = base * modifiers.coef("speedCoef") * modifiers.coef("speedCoefUW");
        }

        Double rudderTime = null;
        if (hull.buoyancyRudderTime() != null) {
            double base = hull.buoyancyRudderTime() * 2.0 / Constants.PORT_SHIP_TIME_SCALE;
            rudderTime = base * modifiers.coef("buoyancyRudderTimeCoeff");
        }

        Double buoyancySpeed = hull.maxBuoyancySpeed();
        return new ShipStats.UnderwaterMobility(periscopeSpeed, speed, rudderTime, buoyancySpeed);
    }

    /** Rust {@code state_coef}：{@code depth_speed_coefs.iter().find(|c| c.state == state)} 的第一项。 */
    private static Double stateCoef(Components.Hull hull, BuoyancyState state) {
        for (Components.DepthSpeedCoef c : hull.depthSpeedCoefs()) {
            if (c.state() == state) return c.speedCoef();
        }
        return null;
    }

    /** Rust {@code f32::max}：忽略 NaN（IEEE maxNum，任一为 NaN 返回另一个）。 */
    private static double maxNum(double a, double b) {
        if (Double.isNaN(a)) return b;
        if (Double.isNaN(b)) return a;
        return Math.max(a, b);
    }
}
