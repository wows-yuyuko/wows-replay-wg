package com.shinoaki.wowsreplay.shipdata.model;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** {@link Param}（ParamType.SHIP）→ {@link Ship}：外壳 + {@code ShipUpgradeInfo} 槽位/stock + 组件解析。 */
public final class ShipMapper {

    private ShipMapper() {
    }

    public static Ship toShip(Param param, GameParamsIndex index, Fields fields) {
        if (param.type() != ParamType.SHIP) {
            throw new IllegalArgumentException("not a Ship param: " + param.name() + " (" + param.type() + ")");
        }
        Map<String, Object> f = param.fields();
        int tier = fields.i32(f, "level", 0);
        String group = fields.str(f, "group");
        boolean isPaperShip = fields.bool(f, "isPaperShip", false);
        String origin = fields.str(f, "originShipName");
        if (origin != null && origin.isEmpty()) origin = null;

        ShipUpgradeInfo upgradeInfo = parseUpgradeInfo(param.name(), f, fields);

        // 所有升级项引用到的组件名（保序）
        var names = new LinkedHashSet<String>();
        for (UpgradeSlot slot : upgradeInfo.slots()) {
            for (UpgradeOption opt : slot.options()) {
                for (List<String> list : opt.components().values()) names.addAll(list);
            }
        }
        var components = new LinkedHashMap<String, ComponentUnit>();
        for (String compName : names) {
            ComponentUnit cu = resolveComponent(compName, f, index);
            if (cu != null) {
                components.put(compName, cu);
            } else {
                fields.warn("missingComponent: " + param.name() + " 引用不存在的组件 " + compName);
            }
        }

        return new Ship(param.id(), param.index(), param.name(), param.species(), param.nation(),
                tier, group, isPaperShip, origin, upgradeInfo, f, components);
    }

    private static ComponentUnit resolveComponent(String name, Map<String, Object> shipFields,
                                                  GameParamsIndex index) {
        Object raw = shipFields.get(name);
        if (raw instanceof String ref) {
            Param unit = index == null ? null : index.byName(ref);
            if (unit != null && ComponentUnit.of(name, unit.fields()) != null) {
                return ComponentUnit.of(name, unit.fields());
            }
            return null;
        }
        ComponentUnit cu = ComponentUnit.of(name, raw);
        if (cu != null) return cu;
        if (index != null) {
            Param unit = index.byName(name);
            if (unit != null) return ComponentUnit.of(name, unit.fields());
        }
        return null;
    }

    static ShipUpgradeInfo parseUpgradeInfo(String shipName, Map<String, Object> shipFields, Fields fields) {
        Map<String, Object> sui = fields.map(shipFields, "ShipUpgradeInfo");
        if (sui == null) {
            return new ShipUpgradeInfo(List.of(), null, null, null, null, List.of());
        }
        Long costXp = fields.l64(sui, "costXP");
        Long costGold = fields.l64(sui, "costGold");
        Long costCr = fields.l64(sui, "costCR");
        String required = fields.str(sui, "requiredShip");
        if (required != null && required.isEmpty()) required = null;

        var bySlot = new LinkedHashMap<String, List<UpgradeOption>>();
        var nextShips = new TreeSet<String>();

        for (Map.Entry<String, Object> e : sui.entrySet()) {
            Map<String, Object> up = Fields.asMap(e.getValue());
            if (up == null) continue; // costXP 等标量项
            String ucType = fields.str(up, "ucType");
            if (ucType == null) continue;

            List<String> entryNext = fields.strList(up, "nextShips");
            nextShips.addAll(entryNext);

            String slotName = ShipUpgradeInfo.UC_TYPE_TO_SLOT.get(ucType);
            if (slotName == null) continue; // 机队/特殊等槽位不在 5 槽模型内

            String prev = fields.str(up, "prev", "");
            var comps = new LinkedHashMap<String, List<String>>();
            Map<String, Object> rawComps = fields.map(up, "components");
            if (rawComps != null) {
                for (String compKey : rawComps.keySet()) {
                    comps.put(compKey, fields.strList(rawComps, compKey));
                }
            }
            bySlot.computeIfAbsent(slotName, k -> new ArrayList<>())
                    .add(new UpgradeOption(e.getKey(), ucType, prev, entryNext, comps));
        }

        var slots = new ArrayList<UpgradeSlot>(ShipUpgradeInfo.SLOT_ORDER.size());
        for (String slotName : ShipUpgradeInfo.SLOT_ORDER) {
            List<UpgradeOption> raw = bySlot.get(slotName);
            if (raw == null || raw.isEmpty()) continue;

            // 多个 prev=='' 的候选时按 key 字典序取第一个——Rust pickled::Dict 是 BTreeMap，
            // stock_selection 的 get_or_insert_with 取的是字典序首个（PXSB027 有 3 个候选）。
            UpgradeOption baseline = null;
            for (UpgradeOption o : raw.stream().sorted(Comparator.comparing(UpgradeOption::key)).toList()) {
                if (o.prev().isEmpty()) {
                    baseline = o;
                    break;
                }
            }
            if (baseline == null) {
                baseline = raw.getFirst();
                fields.warn("stockFallback: " + shipName + " 槽位 " + slotName + " 无 prev=='' 的项，取 " + baseline.key());
            }
            slots.add(new UpgradeSlot(slotName, baseline.key(), orderChain(raw, baseline)));
        }

        return new ShipUpgradeInfo(slots, costXp, costGold, costCr, required, List.copyOf(nextShips));
    }

    /** 按 prev 链排序：stock 在前，沿链依次；链外项按原序补尾。 */
    private static List<UpgradeOption> orderChain(List<UpgradeOption> raw, UpgradeOption baseline) {
        var byPrev = new LinkedHashMap<String, List<UpgradeOption>>();
        for (UpgradeOption o : raw) {
            byPrev.computeIfAbsent(o.prev(), k -> new ArrayList<>()).add(o);
        }
        var ordered = new ArrayList<UpgradeOption>(raw.size());
        var used = new LinkedHashSet<String>();
        UpgradeOption cur = baseline;
        while (cur != null && used.add(cur.key())) {
            ordered.add(cur);
            UpgradeOption next = null;
            for (UpgradeOption cand : byPrev.getOrDefault(cur.key(), List.of())) {
                if (!used.contains(cand.key()) && !cand.key().equals(cur.key())) {
                    next = cand;
                    break;
                }
            }
            cur = next;
        }
        for (UpgradeOption o : raw) {
            if (!used.contains(o.key())) ordered.add(o);
        }
        return List.copyOf(ordered);
    }
}
