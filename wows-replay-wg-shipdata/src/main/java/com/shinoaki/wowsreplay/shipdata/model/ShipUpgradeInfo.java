package com.shinoaki.wowsreplay.shipdata.model;

import java.util.List;
import java.util.Map;

/**
 * 舰船升级信息：5 个槽位（只含数据里出现过的槽位）+ 船级造价/前置/后继。
 *
 * @param slots        按 {@link #SLOT_ORDER} 排序的槽位
 * @param costXp / costGold / costCr  ShipUpgradeInfo 顶层的 costXP/costGold/costCR（可空）
 * @param requiredShip 前置船内部名（空串归一为 null）
 * @param nextShips    全舰升级项 nextShips 的并集（排序去重，船内部名）
 */
public record ShipUpgradeInfo(List<UpgradeSlot> slots, Long costXp, Long costGold, Long costCr,
                              String requiredShip, List<String> nextShips) {

    /** 槽位固定顺序（02 文档 §2.2）。 */
    public static final List<String> SLOT_ORDER = List.of("hull", "engine", "artillery", "torpedoes", "fireControl");

    /** ucType → 槽位名（只有这 5 类进槽位模型；_Fighter 等机队/其他类型忽略）。 */
    public static final Map<String, String> UC_TYPE_TO_SLOT = Map.of(
            "_Hull", "hull",
            "_Engine", "engine",
            "_Artillery", "artillery",
            "_Torpedoes", "torpedoes",
            "_Suo", "fireControl");

    public ShipUpgradeInfo {
        slots = slots == null ? List.of() : List.copyOf(slots);
        nextShips = nextShips == null ? List.of() : List.copyOf(nextShips);
    }

    /** 某槽位；没有该槽位（如航母无 artillery）返回 null。 */
    public UpgradeSlot slot(String slotName) {
        for (UpgradeSlot s : slots) {
            if (s.slot().equals(slotName)) return s;
        }
        return null;
    }

    public List<String> slotNames() {
        return slots.stream().map(UpgradeSlot::slot).toList();
    }
}
