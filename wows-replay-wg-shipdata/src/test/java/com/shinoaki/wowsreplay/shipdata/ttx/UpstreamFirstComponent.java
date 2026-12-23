package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rust golden 的卡面总是取升级列表的第一个组件。stock 船体挂的不是它时，golden 里这个武器的值是错的
 * （Phoenix 的鱼雷：golden 66 秒 6 管，实际 44 秒 4 管），这些船的对应字段不参与 golden 比较（09 §11.2）。
 */
public final class UpstreamFirstComponent {

    private UpstreamFirstComponent() {
    }

    /**
     * @param weapon {@code artillery} 或 {@code torpedoes}
     * @return golden 里这个武器取错组件的船名
     */
    public static Set<String> wrongShips(GameParamsIndex index, String weapon) {
        var out = new TreeSet<String>();
        for (var p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship ship = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            UpgradeSlot slot = ship.upgradeInfo().slot(weapon);
            Selection stock = Selection.stock(ship);
            if (slot == null || stock.hull() == null) continue;
            for (UpgradeOption o : slot.options()) {
                if (!o.key().equals(slot.baseline())) continue;
                List<String> listed = o.componentNames(weapon);
                String mounted = ComponentResolution.componentOnHull(ship, stock.hull(), o.key(), weapon);
                if (mounted != null && !mounted.equals(listed.getFirst())) out.add(p.name());
            }
        }
        return out;
    }
}
