package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.Cost;
import com.shinoaki.wowsreplay.shipdata.emit.TechTreeTable;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.model.ShipUpgradeInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 科技树全局表（05 §5.6 / 04 §3.4）：{@code GameParamsIndex} 的全部 Ship → {@link TechTreeTable}。
 *
 * <p>不过滤：15.10 的 1246 艘 Ship 全部收（含 special / premium / disabled / Events 等 group；
 * 05 §5.6 没有要求筛，前端按 group 自行隐藏）。每艘船经 P1 的 {@link ShipMapper#toShip} 映射，
 * 直接复用 {@code Ship} / {@code ShipUpgradeInfo}：</p>
 * <ul>
 *   <li>{@code name} = {@code IDS_<index>}（{@link IdsKeys#ship}，原始 IDS key）；{@code tier} = level；{@code group} / species / nation 原样。</li>
 *   <li>{@code cost} = {@code ShipUpgradeInfo.costXp / costGold / costCr} → {@link Cost}（字段缺失 → null → JSON 省略）。</li>
 *   <li>{@code next} = {@code nextShips} 内部名经 {@code byName}（回退 {@code byIndex}）解析成 shipId，去重、按 id 升序；
 *       解析不到 / 非 Ship / 未映射 → 忽略该引用并记 warning（15.10 恰有 1 条：PRSD108 → PRSD309_Pr_48 不存在）。</li>
 * </ul>
 *
 * <p>分组与排序（确定性）：{@code nations[]} 按 (nation, species) 升序（String 自然序，null 末尾）；
 * 每个组内 {@code ships[]} 按 (tier, id) 升序（科技树等级顺序，同 tier 用 id 破平）。
 * 组 = 同一 nation 下的同一 species（15.10：66 组 / 14 个 nation）。</p>
 *
 * <p>坏数据不抛异常：单艘 Ship 映射抛 {@link RuntimeException} → 跳过 + warning；
 * 缺失 next 引用同样只记 warning，不中断全表（04 §5.5 的「跳过 + 告警」口径）。</p>
 */
public final class TechTree {

    /** 组内排序：(tier, id) 升序；null 的 nation/species 排末尾（15.10 实测无 null）。 */
    private static final Comparator<TechTreeTable.Ship> SHIP_ORDER = (a, b) -> {
        int c = compareNullsLast(a.nation(), b.nation());
        if (c != 0) return c;
        c = compareNullsLast(a.species(), b.species());
        if (c != 0) return c;
        c = Integer.compare(a.tier(), b.tier());
        if (c != 0) return c;
        return Long.compare(a.id(), b.id());
    };

    private TechTree() {
    }

    /** 全量构建（丢弃 warnings）；需要审计告警时用 {@link #build(GameParamsIndex, List)}。 */
    public static TechTreeTable build(GameParamsIndex index) {
        return build(index, null);
    }

    /**
     * 全量构建 TechTree（05 §5.6）。
     *
     * @param index    P1 索引（{@code ParamType.SHIP} 全部参与，不筛）
     * @param warnings 可空；传入可变 List 时追加 ShipMapper 的告警与本表的引用缺失告警
     */
    public static TechTreeTable build(GameParamsIndex index, List<String> warnings) {
        Objects.requireNonNull(index, "index");
        Fields fields = new Fields(warnings);

        // id → Ship（TreeMap：按 id 去重 + 稳定；同 id 保留先出现者）。15.10：1246 艘、无重复。
        var byId = new TreeMap<Long, Ship>();
        for (Param param : index.all()) {
            if (param.type() != ParamType.SHIP) continue;
            try {
                Ship ship = ShipMapper.toShip(param, index, fields);
                Ship previous = byId.putIfAbsent(ship.id(), ship);
                // 同一个 Param 可能因 byName 别名被 all() 返回两次（name 相同）→ 不算重复。
                if (previous != null && !Objects.equals(previous.name(), ship.name())) {
                    fields.warn("techTree: 重复 shipId " + ship.id() + "（" + previous.name() + " / " + param.name()
                            + "），保留先出现者");
                }
            } catch (RuntimeException e) {
                // 单艘坏数据不能中断全量提取（04 §5.5）。
                fields.warn("techTree: 跳过无法映射的 Ship " + param.name() + ": " + e.getMessage());
            }
        }

        var rows = new ArrayList<TechTreeTable.Ship>(byId.size());
        for (Ship ship : byId.values()) {
            ShipUpgradeInfo info = ship.upgradeInfo();
            String indexValue = ship.index();
            String name = indexValue == null ? null : IdsKeys.ship(indexValue);
            Cost cost = new Cost(info.costXp(), info.costGold(), info.costCr());
            List<Long> next = resolveNext(ship, info, index, byId, fields);
            rows.add(new TechTreeTable.Ship(ship.id(), indexValue, name, ship.tier(), ship.group(),
                    ship.species(), ship.nation(), cost, next));
        }
        rows.sort(SHIP_ORDER);

        // 按 (nation, species) 连续分段（rows 已按 nation → species 排序）。
        var nations = new ArrayList<TechTreeTable.Nation>();
        int start = 0;
        for (int i = 1; i <= rows.size(); i++) {
            if (i == rows.size() || !sameGroup(rows.get(start), rows.get(i))) {
                TechTreeTable.Ship first = rows.get(start);
                nations.add(new TechTreeTable.Nation(first.nation(), first.species(),
                        List.copyOf(rows.subList(start, i))));
                start = i;
            }
        }
        return new TechTreeTable(TechTreeTable.SCHEMA, List.copyOf(nations));
    }

    /** nextShips 内部名 → shipId（byName 优先，找不到再试 byIndex）；缺失 / 非 Ship → 忽略 + warning。 */
    private static List<Long> resolveNext(Ship ship, ShipUpgradeInfo info, GameParamsIndex index,
                                           TreeMap<Long, Ship> byId, Fields fields) {
        var ids = new TreeSet<Long>();
        for (String nextName : info.nextShips()) {
            if (nextName == null || nextName.isBlank()) continue;
            Param param = index.byName(nextName);
            if (param == null) param = index.byIndex(nextName);
            if (param == null) {
                fields.warn("techTree: nextShips 引用未知船 '" + nextName + "'（来自 " + ship.name() + "）");
                continue;
            }
            if (param.type() != ParamType.SHIP) {
                fields.warn("techTree: nextShips 引用非 Ship 实体 '" + nextName + "'（" + param.type()
                        + "，来自 " + ship.name() + "）");
                continue;
            }
            if (!byId.containsKey(param.id())) {
                fields.warn("techTree: nextShips 引用未能映射的船 '" + nextName + "'（来自 " + ship.name() + "）");
                continue;
            }
            ids.add(param.id());
        }
        return ids.isEmpty() ? List.of() : List.copyOf(ids);
    }

    private static boolean sameGroup(TechTreeTable.Ship a, TechTreeTable.Ship b) {
        return Objects.equals(a.nation(), b.nation()) && Objects.equals(a.species(), b.species());
    }

    private static <T extends Comparable<? super T>> int compareNullsLast(T a, T b) {
        if (a == null) return b == null ? 0 : 1;
        if (b == null) return -1;
        return a.compareTo(b);
    }
}
