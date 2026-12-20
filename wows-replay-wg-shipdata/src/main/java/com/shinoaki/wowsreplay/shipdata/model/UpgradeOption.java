package com.shinoaki.wowsreplay.shipdata.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一条升级项（ShipUpgradeInfo 里的一项）：ucType / prev / nextShips / components。
 *
 * @param key        升级项内部名（如 {@code PZUH819_HULL_TIANJIN}）
 * @param ucType     槽位类型（{@code _Hull}/{@code _Engine}/{@code _Artillery}/{@code _Torpedoes}/{@code _Suo}…）
 * @param prev       研究链前一项；空串 = stock
 * @param nextShips  该升级项的 nextShips（一般指向后继船名）
 * @param components 槽位键 → 组件名列表（hull/engine/artillery/atba/torpedoes/airDefense/…）
 */
public record UpgradeOption(String key, String ucType, String prev, List<String> nextShips,
                            Map<String, List<String>> components) {

    public UpgradeOption {
        nextShips = nextShips == null ? List.of() : List.copyOf(nextShips);
        components = components == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(components));
    }

    /** 某组件槽位（hull / engine / artillery / atba / torpedoes / fireControl / …）引用的组件名。 */
    public List<String> componentNames(String slotKey) {
        return components.getOrDefault(slotKey, List.of());
    }
}
