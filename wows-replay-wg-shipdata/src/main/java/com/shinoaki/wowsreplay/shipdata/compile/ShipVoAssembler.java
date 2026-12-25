package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.aircraft.AircraftDetails;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.emit.Cost;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipUpgradeInfo;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.special.SpecialAbilitiesBuilder;
import com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.view.ViewBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * {@link Ship} + stock 卡 → {@link ShipVo}（05 文档 §3.1；P4）。
 *
 * <p>纯函数式装配：cost / nextShips / modules / stats / view / extras 都是白板配置，
 * 来自同一次 stock 计算（{@link ShipStats} 与 {@link DerivedRow}）；各型号数值见 {@link VariantsBuilder}，
 * 弹药参数见 {@link AmmoTable}。</p>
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
        ShipVo.Modules modules = modules(ship, index);
        List<ShipVo.DerivedRow> derivedVo = derived == null ? List.of()
                : derived.stream().map(DerivedRow::toShipVo).toList();
        List<ShipVo.StatRow> rows = stats == null ? List.of() : stats.rows();
        ShipVo.Stats statsVo = new ShipVo.Stats(new ShipVo.Stock(rows, derivedVo));
        var view = ViewBuilder.build(stats, derived);
        ShipVo.Aircraft aircraft = AircraftDetails.build(ship, index);
        ShipVo.SpecialAbilities special = SpecialAbilitiesBuilder.build(ship, index);
        ShipVo.Variants variants = VariantsBuilder.build(ship, index);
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
                aircraft,
                special,
                VariantsBuilder.prioritySector(ship, Selection.stock(ship)),
                variants,
                AmmoTable.build(variants, aircraft, special, index));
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

    private static ShipVo.Modules modules(Ship ship, GameParamsIndex index) {
        var slots = new ArrayList<ShipVo.Slot>();
        for (UpgradeSlot s : ship.upgradeInfo().slots()) {
            var options = new ArrayList<ShipVo.Option>(s.options().size());
            for (UpgradeOption o : s.options()) {
                options.add(new ShipVo.Option(o.key(), IdsKeys.unit(o.key()), unitCost(index.byName(o.key()))));
            }
            slots.add(new ShipVo.Slot(s.slot(), s.baseline(), top(s), List.copyOf(options)));
        }
        return new ShipVo.Modules(List.copyOf(slots));
    }

    /** 研发链最深的一项；一样深时取排在后面的。 */
    private static String top(UpgradeSlot slot) {
        var prev = new HashMap<String, String>();
        for (UpgradeOption o : slot.options()) prev.put(o.key(), o.prev());
        String best = slot.baseline();
        int bestDepth = 0;
        for (UpgradeOption o : slot.options()) {
            int depth = 0;
            // 步数以选项数为上限，数据里真出现环也不会死循环。
            for (String p = o.prev(); prev.containsKey(p) && depth < prev.size(); p = prev.get(p)) depth++;
            if (depth >= bestDepth) {
                best = o.key();
                bestDepth = depth;
            }
        }
        return best;
    }

    /** 型号造价：Unit 实体的 costXP / costCR（没有 gold）；查不到 → null。 */
    private static Cost unitCost(Param unit) {
        if (unit == null) return null;
        Long xp = asLong(unit.fields().get("costXP"));
        Long cr = asLong(unit.fields().get("costCR"));
        return xp == null && cr == null ? null : new Cost(xp, null, cr);
    }

    /** extras（05 §3.6）：白板船体的尺寸 / 排水量等，以及白板各炮座血量。都没有 → null。 */
    public static ShipVo.Extras extras(Ship ship) {
        Selection stock = Selection.stock(ship);
        String component = ComponentResolution.hullComponent(ship, stock.hull(), "hull");
        ComponentUnit cu = component == null ? null : ship.component(component);
        ShipVo.Hull hull = cu == null ? null : VariantsBuilder.hullSpec(cu.fields());
        List<ShipVo.ModuleHp> moduleHp = VariantsBuilder.moduleHp(ship, stock);
        return hull == null && moduleHp == null ? null : new ShipVo.Extras(hull, moduleHp);
    }

    private static Long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }
}
