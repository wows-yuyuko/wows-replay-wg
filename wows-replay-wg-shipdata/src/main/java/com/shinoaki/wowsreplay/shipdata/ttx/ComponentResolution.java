package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

import java.util.List;

/**
 * 选中升级项 → 该 hull 实际挂载的组件名，对齐 Rust {@code ShipTtxComponents::component_on_hull}
 * （wowsunpack {@code game_params/ttx/components.rs:668}）。
 *
 * <p>背景：一个 {@code _Artillery} / {@code _Torpedoes} 升级会按 hull 列出多个备选组件
 * （如 Phoenix 的 {@code [A1_152_50, B1_152_50, C1_152_50]}），hull 选中的是它自己
 * {@code components["artillery"]} 里的那个；直接取升级列表第一个会拿错组件。</p>
 *
 * <p>卡面（{@link ComponentsFactory#build(Ship, Selection)}）和 derived 侧（aiming mounts / AA 组件 /
 * 鱼雷 layout）都走这里。Rust 的卡面仍取升级列表第一个组件，是上游的错，不照搬。</p>
 */
public final class ComponentResolution {

    private ComponentResolution() {
    }

    /** 选中 hull 的 {@code compKey} 组件列表：第一个是 hull 的默认组件，其余是 alternatives。 */
    public static List<String> hullComponents(Ship ship, String hullOptionKey, String compKey) {
        if (ship == null || ship.upgradeInfo() == null || hullOptionKey == null) return List.of();
        UpgradeSlot slot = ship.upgradeInfo().slot("hull");
        if (slot == null) return List.of();
        for (UpgradeOption o : slot.options()) {
            if (!o.key().equals(hullOptionKey)) continue;
            List<String> names = o.componentNames(compKey);
            return names == null ? List.of() : names;
        }
        return List.of();
    }

    /** hull 的默认组件名（Rust {@code hull.component_name(compKey)}）。 */
    public static String hullComponent(Ship ship, String hullOptionKey, String compKey) {
        List<String> names = hullComponents(ship, hullOptionKey, compKey);
        return names.isEmpty() ? null : names.get(0);
    }

    /**
     * component_on_hull：升级项 {@code optionKey} 的 {@code compKey} 列表里，第一个被该 hull 认领的
     * （== hull 默认组件，或在 hull 的 alternatives 里）。升级项存在但都不匹配 → null（Rust 同）。
     * 升级项缺失 → 退回 hull 默认组件。
     */
    public static String componentOnHull(Ship ship, Selection selection, String optionKey, String compKey) {
        return componentOnHull(ship, selection == null ? null : selection.hull(), optionKey, compKey);
    }

    public static String componentOnHull(Ship ship, String hullOptionKey, String optionKey, String compKey) {
        List<String> hullList = hullComponents(ship, hullOptionKey, compKey);
        String fallback = hullList.isEmpty() ? null : hullList.get(0);
        if (optionKey == null || ship == null || ship.upgradeInfo() == null) return fallback;
        for (UpgradeSlot slot : ship.upgradeInfo().slots()) {
            for (UpgradeOption o : slot.options()) {
                if (!o.key().equals(optionKey)) continue;
                for (String n : o.componentNames(compKey)) {
                    if (hullList.contains(n)) return n;
                }
                return null;
            }
        }
        return fallback;
    }
}
