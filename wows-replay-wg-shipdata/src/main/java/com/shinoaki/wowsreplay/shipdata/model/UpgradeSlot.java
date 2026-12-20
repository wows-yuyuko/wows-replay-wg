package com.shinoaki.wowsreplay.shipdata.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一个升级槽位：{@code options} 已按 prev 链排序（stock 在前，其余按原序补齐）。
 *
 * @param slot     槽位名：hull / engine / artillery / torpedoes / fireControl
 * @param baseline stock 项的 key（prev=="" 的链条根）
 * @param options  该槽全部选项（有序）
 */
public record UpgradeSlot(String slot, String baseline, List<UpgradeOption> options) {

    public UpgradeSlot {
        options = options == null ? List.of() : List.copyOf(options);
    }

    public UpgradeOption baselineOption() {
        for (UpgradeOption o : options) {
            if (o.key().equals(baseline)) return o;
        }
        return null;
    }

    public List<String> optionKeys() {
        var keys = new ArrayList<String>(options.size());
        for (UpgradeOption o : options) keys.add(o.key());
        return keys;
    }
}
