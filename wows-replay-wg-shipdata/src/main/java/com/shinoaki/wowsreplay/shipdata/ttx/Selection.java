package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

/**
 * 5 个槽位当前选中的升级项名（对齐 wows-toolkit {@code ShipUpgradeSelection}）。
 * 槽位缺省（航母无 artillery 等）为 null。
 */
public record Selection(String hull, String engine, String artillery, String torpedoes, String fireControl) {

    /** stock 选择：每个槽位 prev=="" 的链条根（{@link UpgradeSlot#baseline()}）。 */
    public static Selection stock(Ship ship) {
        if (ship == null || ship.upgradeInfo() == null) return new Selection(null, null, null, null, null);
        return new Selection(
                baseline(ship, "hull"),
                baseline(ship, "engine"),
                baseline(ship, "artillery"),
                baseline(ship, "torpedoes"),
                baseline(ship, "fireControl"));
    }

    private static String baseline(Ship ship, String slot) {
        UpgradeSlot s = ship.slot(slot);
        return s == null ? null : s.baseline();
    }
}
