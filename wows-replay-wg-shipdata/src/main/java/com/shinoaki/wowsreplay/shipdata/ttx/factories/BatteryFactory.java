package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

/**
 * 潜艇电池分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code battery}，241-264 行；
 * 客户端 {@code ma6320f36/ttx/FactoryBattery.py:4-11}）。
 *
 * <p>{@code capacity = hull.batteryCapacity * coef("batteryCapacityCoeff")}（FactoryBattery.py:10），
 * {@code regeneration = hull.batteryRegenRate * coef("batteryRegenCoeff")}（FactoryBattery.py:11）。
 * 两个系数都是乘性（MODIFIER_SETTINGS base_value 1.0）。客户端在 {@code batteryCapacity == 0}
 * 时返回 None（FactoryBattery.py:5）；任一字段缺省同样 → null。</p>
 */
public final class BatteryFactory {

    private BatteryFactory() {
    }

    /**
     * {@code capacity} / {@code regeneration} 缺省或 {@code capacity == 0} → null；
     * 否则两者都非 null 才返回（Rust {@code (hull.battery_capacity?, hull.battery_regen_rate?)}）。
     */
    public static ShipStats.Battery battery(Components.Hull hull, ModifierBundle modifiers) {
        if (hull == null) return null;

        Double capacity = hull.batteryCapacity();
        Double regen = hull.batteryRegenRate();
        if (capacity == null || regen == null) return null;
        if (capacity == 0.0) return null;

        double capacityValue = capacity * modifiers.coef("batteryCapacityCoeff");
        double regenerationValue = regen * modifiers.coef("batteryRegenCoeff");
        return new ShipStats.Battery(capacityValue, regenerationValue);
    }
}
