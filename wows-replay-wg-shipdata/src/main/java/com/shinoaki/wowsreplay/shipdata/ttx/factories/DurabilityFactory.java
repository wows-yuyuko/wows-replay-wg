package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

/**
 * 存活性分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code durability}，94-143 行；
 * 客户端 {@code ma6320f36/ttx/FactoryDurability.py:5-8}）。
 */
public final class DurabilityFactory {

    private DurabilityFactory() {
    }

    /**
     * <ul>
     *   <li>{@code health} = {@code ceil(((hull.health + bonus("healthPerLevel") * level)
     *       * coef("healthHullCoeff")) / 50) * 50}（{@code ModifiersApply.py:142-143} 的
     *       {@code calculateVehicleHealth}，向上取整到 {@code HULL_HEALTH_ROUND = 50} 的倍数）。
     *       {@code hull.health} 缺省 → null。</li>
     *   <li>{@code torpedoProtection} = {@code hull.floodProb * coef("uwCoeffMultiplier") * 100
     *       + bonus("uwCoeffBonus")}（{@code FactoryDurability.py:8}；{@code floodProb} 由预处理期
     *       {@code floodNodes[0][0]} 推导，{@code PreprocessedHull.py:11-12}）。
     *       {@code hull.floodProb} 缺省 → null。</li>
     * </ul>
     *
     * <p>防御性约定：Rust 签名里 hull 非空；Java 侧 {@code hull == null} 视为两个字段都缺省。</p>
     */
    public static ShipStats.Durability durability(Components.Hull hull, int level, ModifierBundle modifiers) {
        if (hull == null) return new ShipStats.Durability(null, null);

        Double health = null;
        if (hull.health() != null) {
            double raw = (hull.health() + modifiers.bonus("healthPerLevel") * level)
                    * modifiers.coef("healthHullCoeff");
            // ceil(raw / round) * round（ModifiersApply.py:143）。
            health = Math.ceil(raw / Constants.HULL_HEALTH_ROUND) * Constants.HULL_HEALTH_ROUND;
        }

        Double torpedoProtection = null;
        if (hull.floodProb() != null) {
            torpedoProtection = hull.floodProb() * modifiers.coef("uwCoeffMultiplier") * 100.0
                    + modifiers.bonus("uwCoeffBonus");
        }

        return new ShipStats.Durability(health, torpedoProtection);
    }
}
