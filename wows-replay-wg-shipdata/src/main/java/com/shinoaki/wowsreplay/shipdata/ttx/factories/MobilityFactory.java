package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

/**
 * 机动分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code mobility}，161-232 行；
 * 客户端 {@code ma6320f36/ttx/FactoryMobility.py:6-10}）。
 */
public final class MobilityFactory {

    private MobilityFactory() {
    }

    /**
     * <ul>
     *   <li>{@code speed} = {@code hull.maxSpeed * clamp(hull.speedCoef + engine.speedCoef, 0, 1)
     *       * coef("speedCoef") * coef("speedCoefBattery")}（{@code FactoryMobility.py:8}；
     *       {@code ShipParams.py:348 calculateMaxSpeedKnots}）。engine 缺省或 {@code engine.speedCoef}
     *       缺省时只 clamp {@code hull.speedCoef}（加性单位元）；{@code hull.maxSpeed} 或
     *       {@code hull.speedCoef} 缺省 → null。</li>
     *   <li>{@code turningRadius} = {@code hull.turningRadius} 直接透传（{@code FactoryMobility.py:9}，无 modifier）。</li>
     *   <li>{@code rudderTime} = {@code hull.rudderTime * 2.0 / 2.61 * coef("SGRudderTime")}
     *       （{@code FactoryMobility.py:10}；预处理 {@code PreprocessedHull.py:25}，时间尺度
     *       {@code SHIP_TIME_SCALE = 2.61} / {@code m63fc2621.py:45}）。缺省 → null。</li>
     * </ul>
     *
     * <p>防御性约定：Rust 签名里 hull 非空；Java 侧 {@code hull == null} 视为三个字段都缺省。</p>
     */
    public static ShipStats.Mobility mobility(Components.Hull hull, Components.Engine engine,
                                              ModifierBundle modifiers) {
        if (hull == null) return new ShipStats.Mobility(null, null, null);

        Double speed = null;
        if (hull.maxSpeed() != null && hull.speedCoef() != null) {
            Double engineSpeedCoef = engine == null ? null : engine.speedCoef();
            double coef;
            if (engineSpeedCoef != null) {
                coef = clamp(hull.speedCoef() + engineSpeedCoef, 0.0, 1.0);
            } else {
                // 无引擎系数 = 加性单位元：只 clamp 船体系数。
                coef = clamp(hull.speedCoef(), 0.0, 1.0);
            }
            speed = hull.maxSpeed() * coef * modifiers.coef("speedCoef") * modifiers.coef("speedCoefBattery");
        }

        Double turningRadius = hull.turningRadius();

        Double rudderTime = null;
        if (hull.rudderTime() != null) {
            // 预处理：raw * 2.0 / SHIP_TIME_SCALE（PreprocessedHull.py:25），再乘 SGRudderTime。
            double scaled = hull.rudderTime() * 2.0 / Constants.PORT_SHIP_TIME_SCALE;
            rudderTime = scaled * modifiers.coef("SGRudderTime");
        }

        return new ShipStats.Mobility(speed, turningRadius, rudderTime);
    }

    /** Rust {@code f32::clamp(min, max)}：先升到 min、再降到 max；NaN 原样返回。 */
    private static double clamp(double value, double min, double max) {
        if (value < min) value = min;
        if (value > max) value = max;
        return value;
    }
}
