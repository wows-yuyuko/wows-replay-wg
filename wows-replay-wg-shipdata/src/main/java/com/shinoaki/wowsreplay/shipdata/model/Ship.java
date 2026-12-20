package com.shinoaki.wowsreplay.shipdata.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 舰船实体（02 文档 §2）：外壳字段 + 升级槽位 + 已解析组件。
 *
 * @param tier          等级（Ship.level，如 9）
 * @param group         分支组（special / research / premium…）
 * @param isPaperShip   图纸船标记
 * @param originShipName 原船名（空串归一为 null）
 * @param fields        Ship 实体的过滤后字段（A_Hull 等内嵌组件也在这）
 * @param components    升级选项引用到的组件名 → {@link ComponentUnit}（按需视图）
 */
public record Ship(long id, String index, String name, String species, String nation,
                   int tier, String group, boolean isPaperShip, String originShipName,
                   ShipUpgradeInfo upgradeInfo, Map<String, Object> fields,
                   Map<String, ComponentUnit> components) {

    public Ship {
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        components = components == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(components));
    }

    public ComponentUnit component(String name) {
        return components.get(name);
    }

    public UpgradeSlot slot(String slotName) {
        return upgradeInfo.slot(slotName);
    }
}
