package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.MiniGameParams;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 主炮 / 鱼雷卡面读的是选中船体挂的组件，不是升级列表的第一个。 */
class MountedComponentTest {

    final GameParamsIndex index = MiniGameParams.index();
    final Ship ship = MiniGameParams.ship(index);

    /** 真实例子：Phoenix 的 stock 鱼雷是 44 秒，列表第一个组件是 B 船体的 66 秒。 */
    @Test
    void stockHullReadsItsOwnTorpedoes() {
        ShipStats card = Orchestrator.shipStats(ship, index);
        assertEquals(44.0, card.torpedoes().reloadTime(), 1e-9);
        assertEquals(6.5, card.artillery().reloadTime(), 1e-9);
    }

    @Test
    void switchingTheHullSwitchesGunsAndTorpedoes() {
        Selection b = MiniGameParams.withHull(ship, MiniGameParams.HULL_B);
        ShipStats card = Orchestrator.shipStats(ship, b, ModifierBundle.identity(), ship.tier(), index);
        assertEquals(66.0, card.torpedoes().reloadTime(), 1e-9);
        assertEquals(4.0, card.artillery().reloadTime(), 1e-9);

        double salvosPerMinute = 60.0 / 4.0;
        double dpm = Derived.core(ship, b, card, ModifierBundle.identity(), Derived.StockRanges.fromStockCard(card), index)
                .stream().filter(r -> r.stat() == DerivedStat.MainBatteryDamagePerMinute)
                .findFirst().orElseThrow().value();
        assertEquals(3 * 2000.0 * salvosPerMinute, dpm, 1e-6);
    }

    /** 没选船体时没有依据，退回列表第一个。 */
    @Test
    void withoutAHullTheFirstListedComponentIsUsed() {
        Components c = ComponentsFactory.build(ship, null);
        assertEquals(66.0, c.torpedoes("PXUT001_TORP").getFirst().shotDelay(), 1e-9);
        assertEquals(6.5, c.artillery("PXUA001_GUN").guns().getFirst().shotDelay(), 1e-9);
    }
}
