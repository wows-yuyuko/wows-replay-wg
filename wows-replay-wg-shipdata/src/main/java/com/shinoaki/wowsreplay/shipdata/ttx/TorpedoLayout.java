package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.derived.MountCoverage;
import com.shinoaki.wowsreplay.shipdata.derived.PerBearing;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 鱼雷发射管布局（P5；对齐 Rust {@code wows-ship-stats/src/torpedoes.rs} 的 {@code TorpedoLayout}）：
 * 选中的鱼雷组件里的硬点（{@code HP_*GT_*}）→ 发射管数；{@code groups}/{@code loaders} 的装填组
 * → {@code tubesPerReload}。仅 all-launchers 口径（无 bearing coverage → one-target 不出）。
 */
public final class TorpedoLayout {

    public record Group(int launchers, int tubes, int loaders) {
        public double tubesPerReload() {
            return tubes * (double) Math.min(loaders, launchers) / launchers;
        }
    }

    /** 一座鱼雷发射管：hardpoint 名、管数、所属装填组（-1 = 不在任何组）。 */
    public record Launcher(String hardpoint, int tubes, int group) {
    }

    private final int launchers;
    private final int tubes;
    private final List<Group> groups;
    private final double tubesPerReload;
    private final List<Launcher> mounts;

    private TorpedoLayout(int launchers, int tubes, List<Group> groups, double tubesPerReload,
                          List<Launcher> mounts) {
        this.launchers = launchers;
        this.tubes = tubes;
        this.groups = groups;
        this.tubesPerReload = tubesPerReload;
        this.mounts = mounts;
    }

    public List<Launcher> mounts() {
        return mounts;
    }

    /**
     * 各舷角上「一轮装填的管数」（Rust {@code tubes_per_reload_by_bearing}，torpedoes.rs:189-218）。
     * coverage 不覆盖鱼雷管（潜艇 / 空 coverage）→ null。
     */
    public PerBearing tubesPerReloadByBearing(MountCoverage coverage) {
        if (coverage == null || !coverage.coversLaunchers()) return null;
        PerBearing total = PerBearing.uniform(0.0);
        for (Launcher l : mounts) {
            if (l.group() < 0) total = total.plus(PerBearing.mount(coverage, l.hardpoint(), l.tubes()));
        }
        for (int gi = 0; gi < groups.size(); gi++) {
            final int g = gi;
            PerBearing groupLaunchers = PerBearing.uniform(0.0);
            PerBearing groupTubes = PerBearing.uniform(0.0);
            for (Launcher l : mounts) {
                if (l.group() != g) continue;
                groupLaunchers = groupLaunchers.plus(PerBearing.mount(coverage, l.hardpoint(), 1.0));
                groupTubes = groupTubes.plus(PerBearing.mount(coverage, l.hardpoint(), l.tubes()));
            }
            final PerBearing fl = groupLaunchers;
            final PerBearing ft = groupTubes;
            double loaders = groups.get(gi).loaders();
            total = total.plus(PerBearing.fromFn(b -> {
                double n = fl.at(b);
                return n > 0.0 ? ft.at(b) * Math.min(loaders, n) / n : 0.0;
            }));
        }
        return total;
    }

    public int launchers() {
        return launchers;
    }

    public int tubes() {
        return tubes;
    }

    public List<Group> groups() {
        return groups;
    }

    public double tubesPerReload() {
        return tubesPerReload;
    }

    public boolean loaderLimited() {
        return tubesPerReload < tubes;
    }

    /** 选中的鱼雷组件 → layout；没有鱼雷 / 无硬点 → null。 */
    public static TorpedoLayout of(Ship ship, Selection selection) {
        if (selection == null || selection.torpedoes() == null) return null;
        UpgradeSlot slot = ship.upgradeInfo().slot("torpedoes");
        if (slot == null) return null;
        UpgradeOption option = null;
        for (UpgradeOption o : slot.options()) if (o.key().equals(selection.torpedoes())) option = o;
        if (option == null) return null;
        // derived 侧用 component_on_hull：升级列表里该 hull 认领的组件（不是列表第一个）。
        String comp = ComponentResolution.componentOnHull(ship, selection, selection.torpedoes(), "torpedoes");
        if (comp == null) return null;
        var cu = ship.components().get(comp);
        if (cu == null) return null;
        return fromComponentFields(cu.fields());
    }

    static TorpedoLayout fromComponentFields(Map<String, Object> fields) {
        if (fields == null) return null;
        var mountHp = new ArrayList<String>();
        var mountTubes = new LinkedHashMap<String, Integer>();
        for (var e : fields.entrySet()) {
            if (!isTorpedoHardpoint(e.getKey())) continue;
            Map<String, Object> m = Fields.asMap(e.getValue());
            if (m == null) continue;
            Double nb = num(m.get("numBarrels"));
            if (nb == null) continue;
            mountHp.add(e.getKey());
            mountTubes.put(e.getKey(), (int) Math.round(nb));
        }
        if (mountHp.isEmpty()) return null;
        int totalTubes = 0;
        for (int t : mountTubes.values()) totalTubes += t;

        // groups: [[id, [hardpoint...]], ...]; loaders: [[count, [groupId...]], ...]
        Map<Long, List<String>> byGroupId = new LinkedHashMap<>();
        for (Object entry : asList(fields.get("groups"))) {
            List<Object> pair = asList(entry);
            if (pair == null || pair.size() < 2) continue;
            Double id = num(pair.get(0));
            if (id == null) continue;
            var hps = new ArrayList<String>();
            for (Object h : asList(pair.get(1))) if (h instanceof String s) hps.add(s);
            byGroupId.put(id.longValue(), hps);
        }

        var groupHps = new ArrayList<List<String>>();
        var groupLoaders = new ArrayList<Integer>();
        for (Object entry : asList(fields.get("loaders"))) {
            List<Object> pair = asList(entry);
            if (pair == null || pair.size() < 2) continue;
            Double cnt = num(pair.get(0));
            if (cnt == null) continue;
            var hps = new ArrayList<String>();
            for (Object ido : asList(pair.get(1))) {
                Double id = num(ido);
                if (id == null) continue;
                List<String> g = byGroupId.get(id.longValue());
                if (g != null) hps.addAll(g);
            }
            groupHps.add(hps);
            groupLoaders.add((int) Math.round(cnt));
        }

        var assigned = new HashSet<String>();
        var groups = new ArrayList<Group>();
        var groupMembers = new ArrayList<List<String>>();
        for (int i = 0; i < groupHps.size(); i++) {
            var members = new ArrayList<String>();
            for (String hp : mountHp) {
                if (!assigned.contains(hp) && groupHps.get(i).contains(hp)) members.add(hp);
            }
            if (members.isEmpty()) continue;
            assigned.addAll(members);
            int gt = 0;
            for (String hp : members) gt += mountTubes.get(hp);
            groups.add(new Group(members.size(), gt, groupLoaders.get(i)));
            groupMembers.add(List.copyOf(members));
        }
        double tpr = 0;
        for (String hp : mountHp) if (!assigned.contains(hp)) tpr += mountTubes.get(hp);
        for (Group g : groups) tpr += g.tubesPerReload();

        var mounts = new ArrayList<Launcher>(mountHp.size());
        for (String hp : mountHp) {
            int group = -1;
            for (int gi = 0; gi < groupMembers.size(); gi++) {
                if (groupMembers.get(gi).contains(hp)) {
                    group = gi;
                    break;
                }
            }
            mounts.add(new Launcher(hp, mountTubes.get(hp), group));
        }
        return new TorpedoLayout(mountHp.size(), totalTubes, List.copyOf(groups), tpr, List.copyOf(mounts));
    }

    private static boolean isTorpedoHardpoint(String key) {
        if (key == null || !key.startsWith("HP_")) return false;
        String rest = key.substring(3);
        return rest.length() > 3 && rest.startsWith("GT", 1) && rest.charAt(3) == '_';
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object v) {
        if (v instanceof List<?> l) return (List<Object>) l;
        if (v instanceof com.shinoaki.wowsreplay.shipdata.pickle.Tuple t) return t.values();
        return List.of();
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }
}
