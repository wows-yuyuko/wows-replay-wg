package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.aircraft.AircraftDetails;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.emit.Cost;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipUpgradeInfo;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.special.SpecialAbilitiesBuilder;
import com.shinoaki.wowsreplay.shipdata.ttx.AntiAirDefense;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.view.ViewBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * {@link Ship} + stock 卡 → {@link ShipVo}（05 文档 §3.1；P4）。
 *
 * <p>纯函数式装配：cost / nextShips / modules / stats / view / extras。
 * 输入与数值都来自同一次 stock 计算（{@link ShipStats} 与 {@link DerivedRow}）。</p>
 */
public final class ShipVoAssembler {

    private ShipVoAssembler() {
    }

    /**
     * @param ship    P1 实体
     * @param stats   stock {@link ShipStats}
     * @param derived stock 核心 derived 行
     * @param index   GameParams 索引（解析 nextShips）
     */
    public static ShipVo assemble(Ship ship, ShipStats stats, List<DerivedRow> derived, GameParamsIndex index) {
        ShipUpgradeInfo ui = ship.upgradeInfo();
        Cost cost = new Cost(ui.costXp(), ui.costGold(), ui.costCr());
        List<ShipVo.NextShip> nextShips = nextShips(ship, index);
        ShipVo.Modules modules = modules(ship);
        List<ShipVo.DerivedRow> derivedVo = derived == null ? List.of()
                : derived.stream().map(DerivedRow::toShipVo).toList();
        List<ShipVo.StatRow> rows = stats == null ? List.of() : stats.rows();
        ShipVo.Stats statsVo = new ShipVo.Stats(new ShipVo.Stock(rows, derivedVo));
        var view = ViewBuilder.build(stats, derived);
        return new ShipVo(
                ShipVo.SCHEMA,
                ship.id(),
                ship.index(),
                IdsKeys.ship(ship.index()),
                ship.tier(),
                ship.group(),
                ship.species(),
                ship.species(),
                ship.nation(),
                ship.isPaperShip(),
                cost,
                nextShips,
                stats == null ? null : stats.toBlueprint(),
                modules,
                statsVo,
                view,
                extras(ship),
                AircraftDetails.build(ship, index),
                SpecialAbilitiesBuilder.build(ship, index),
                prioritySector(ship));
    }

    /** nextShips：升级项并集里的内部名 → 目标船 Param（byName）→ ShipVo.NextShip。解析不到的跳过。 */
    private static List<ShipVo.NextShip> nextShips(Ship ship, GameParamsIndex index) {
        var out = new ArrayList<ShipVo.NextShip>();
        var seen = new java.util.HashSet<String>();
        for (String name : ship.upgradeInfo().nextShips()) {
            if (!seen.add(name)) continue;
            var target = index.byName(name);
            if (target == null) continue; // TechTree 层会记 warning；VO 不输出悬空引用
            out.add(new ShipVo.NextShip(IdsKeys.ship(target.index()), target.index(), null));
        }
        out.sort(Comparator.comparing(ShipVo.NextShip::index, Comparator.nullsLast(String::compareTo)));
        return List.copyOf(out);
    }

    private static ShipVo.Modules modules(Ship ship) {
        var slots = new ArrayList<ShipVo.Slot>();
        for (UpgradeSlot s : ship.upgradeInfo().slots()) {
            var options = new ArrayList<ShipVo.Option>(s.options().size());
            for (UpgradeOption o : s.options()) {
                options.add(new ShipVo.Option(o.key(), IdsKeys.unit(o.key()), null));
            }
            slots.add(new ShipVo.Slot(s.slot(), s.baseline(), List.copyOf(options)));
        }
        return new ShipVo.Modules(List.copyOf(slots));
    }

    /**
     * extras（05 §3.6）：只用 GameParams 可得的旁路字段。当前实现 hull（stock hull 的
     * tonnage / size[length,width,height]）；moduleHp 暂无可靠来源 → null（省略）。
     */
    public static ShipVo.Extras extras(Ship ship) {
        var hullSlot = ship.upgradeInfo().slot("hull");
        if (hullSlot == null) return null;
        UpgradeOption baseline = hullSlot.baselineOption();
        if (baseline == null) return null;
        List<String> compNames = baseline.componentNames("hull");
        if (compNames.isEmpty()) return null;
        ComponentUnit cu = ship.components().get(compNames.get(0));
        if (cu == null) return null;
        Map<String, Object> f = cu.fields();
        Double tonnage = asDouble(f.get("tonnage"));
        List<Object> size = asList(f.get("size"));
        Double length = null, width = null, height = null;
        if (size != null) {
            length = size.size() > 0 ? asDouble(size.get(0)) : null;
            width = size.size() > 1 ? asDouble(size.get(1)) : null;
            height = size.size() > 2 ? asDouble(size.get(2)) : null;
        }
        if (tonnage == null && length == null && width == null && height == null) return null;
        Integer ton = tonnage == null ? null : (int) Math.round(tonnage);
        return new ShipVo.Extras(new ShipVo.Hull(ton, length, width, height), null);
    }

    /** P5 收尾：防空优先扇区（stock、无 modifier）；无 phases → null。 */
    private static ShipVo.PrioritySector prioritySector(Ship ship) {
        var ps = AntiAirDefense.prioritySector(ship, Selection.stock(ship), ModifierBundle.identity());
        if (ps == null) return null;
        return new ShipVo.PrioritySector(ps.instantDamage(), ps.strength(), ps.duration(), ps.cooldown());
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object v) {
        if (v instanceof List<?> l) return (List<Object>) l;
        if (v instanceof com.shinoaki.wowsreplay.shipdata.pickle.Tuple t) return t.values();
        return null;
    }

    private static Double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }
}
