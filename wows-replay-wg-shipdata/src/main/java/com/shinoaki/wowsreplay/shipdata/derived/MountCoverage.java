package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.spi.HullGeometryQuery;
import com.shinoaki.wowsreplay.shipdata.spi.HullHardpointFacings;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 每个 aiming mount / 鱼雷发射管在 360 个舷角上「能不能打到」的表（对齐 Rust
 * {@code wows-ship-stats/src/bearing.rs MountCoverage}）。
 *
 * <p>硬点朝向（facing / yaw）是唯一外部输入：由 {@link HullHardpointFacings} SPI 提供
 * （来自 armor extract 的 {@code hull_models[].hardpoints[].yaw()}）。SPI 缺数据（或任一 aiming
 * mount 没有 facing）→ {@link #build} 返回 null → 调用方按 Rust {@code coverage: None} 跳过
 * by-bearing 派生。</p>
 */
public final class MountCoverage {

    public static final int BEARINGS = PerBearing.BEARINGS;

    /** 一条 yaw 弧：从 start 顺时针到 end（end 可小于 start → 绕 180 翻越）；两端包含。 */
    public record YawSector(double start, double end) {
        public boolean contains(double yaw) {
            double width = mod360(end - start);
            double offset = mod360(yaw - start);
            return offset <= width;
        }
    }

    /**
     * 一个 aiming mount 的瞄准数据（{@code horizSector} / {@code deadZone} /
     * {@code additionalAimSector} / {@code numBarrels} / {@code ammoList}）。
     *
     * @param traverseUnlimited horizSector 两端相等或跨满 360 → 不限转（Rust Traverse::Unlimited）
     */
    public record MountAim(String hardpoint, boolean traverseUnlimited, YawSector traverse,
                           List<YawSector> deadZones, YawSector aimOffsets, int numBarrels,
                           List<String> ammo) {

        boolean firesFrom(double launcher) {
            if (!traverseUnlimited && (traverse == null || !traverse.contains(launcher))) return false;
            for (YawSector zone : deadZones) if (zone.contains(launcher)) return false;
            return true;
        }

        /** 对齐 Rust {@code MountPoint::can_fire_at}(yaw)，yaw 为 mount 自身坐标系。 */
        boolean canFireAt(double yaw) {
            if (aimOffsets == null) return firesFrom(yaw);

            final double NUDGE = 0.01;
            YawSector launchers = new YawSector(yaw - aimOffsets.end(), yaw - aimOffsets.start());
            var ends = new ArrayList<Double>();
            if (!traverseUnlimited && traverse != null) {
                ends.add(traverse.start());
                ends.add(traverse.end());
            }
            for (YawSector zone : deadZones) {
                ends.add(zone.start());
                ends.add(zone.end());
            }
            var candidates = new ArrayList<Double>();
            candidates.add(launchers.start());
            candidates.add(launchers.end());
            for (double end : ends) {
                candidates.add(end - NUDGE);
                candidates.add(end + NUDGE);
            }
            for (double candidate : candidates) {
                if (launchers.contains(candidate) && firesFrom(candidate)) return true;
            }
            return false;
        }
    }

    private final Map<String, boolean[]> byHardpoint;
    private final boolean coversLaunchers;

    private MountCoverage(Map<String, boolean[]> byHardpoint, boolean coversLaunchers) {
        this.byHardpoint = byHardpoint;
        this.coversLaunchers = coversLaunchers;
    }

    /** Rust {@code MountCoverage::default()}：空表、不覆盖鱼雷管（全是飞机源时的 fallback）。 */
    public static MountCoverage empty() {
        return new MountCoverage(Map.of(), false);
    }

    /** hardpoint 的舷角表；无该硬点 → null。 */
    boolean[] row(String hardpoint) {
        return byHardpoint.get(hardpoint);
    }

    public boolean bears(String hardpoint, int bearing) {
        boolean[] row = byHardpoint.get(hardpoint);
        return row != null && row[Math.floorMod(bearing, BEARINGS)];
    }

    public boolean coversLaunchers() {
        return coversLaunchers;
    }

    /**
     * 用 SPI 的 hardpoint facing 建 coverage。
     *
     * @return null = SPI 无数据 / 任一 aiming mount 缺 facing（Rust {@code MountCoverage::new} 的 None）
     */
    public static MountCoverage build(Ship ship, Selection selection, HullHardpointFacings facings) {
        if (facings == null || selection == null || selection.hull() == null) return null;
        boolean submarine = "Submarine".equals(ship.species());

        Map<String, Double> yaws;
        try {
            yaws = facings.facings(new HullGeometryQuery(ship.id(), ship.index(), ship.name(), selection.hull()));
        } catch (RuntimeException e) {
            return null; // SPI 实现异常按无数据处理
        }
        if (yaws == null) return null;

        var byHardpoint = new LinkedHashMap<String, boolean[]>();
        var kinds = new ArrayList<String>();
        kinds.add("GM");
        kinds.add("GS");
        if (!submarine) kinds.add("GT");
        for (String kind : kinds) {
            for (MountAim mount : aimingMounts(ship, selection, kind)) {
                Double facing = yaws.get(mount.hardpoint());
                if (facing == null) return null; // Rust: facings.get(hp)? -> None
                boolean[] bears = new boolean[BEARINGS];
                for (int b = 0; b < BEARINGS; b++) bears[b] = mount.canFireAt(b - facing);
                byHardpoint.put(mount.hardpoint(), bears);
            }
        }
        return new MountCoverage(byHardpoint, !submarine);
    }

    // ── aiming mount parsing (provider.rs:1782-1820 with_aiming) ─────────────

    /**
     * 某类组件（GM=artillery / GS=atba / GT=torpedoes）的 aiming mounts（按 hardpoint 名排序）：
     * 有 {@code horizSector}（traverse）且 {@code numBarrels} 合法的 mount。
     */
    static List<MountAim> aimingMounts(Ship ship, Selection selection, String kind) {
        String compName = switch (kind) {
            case "GM" -> com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution
                    .componentOnHull(ship, selection, selection.artillery(), "artillery");
            case "GS" -> com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution
                    .hullComponent(ship, selection.hull(), "atba");
            case "GT" -> com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution
                    .componentOnHull(ship, selection, selection.torpedoes(), "torpedoes");
            default -> null;
        };
        if (compName == null) return List.of();
        Map<String, Object> fields = Fields.asMap(ship.fields().get(compName));
        if (fields == null) {
            var cu = ship.components().get(compName);
            if (cu != null) fields = cu.fields();
        }
        if (fields == null) return List.of();

        var keys = new ArrayList<>(fields.keySet());
        Collections.sort(keys);
        var out = new ArrayList<MountAim>();
        for (String key : keys) {
            if (!hardpointKindMatches(key, kind)) continue;
            Map<String, Object> m = Fields.asMap(fields.get(key));
            if (m == null) continue;

            YawSector traverse = readYawSector(m.get("horizSector"));
            if (traverse == null) continue; // traverse().is_none() -> not an aiming mount
            Integer barrels = count(m.get("numBarrels"));
            if (barrels == null) continue;

            double span = Math.abs(traverse.end() - traverse.start());
            boolean unlimited = traverse.start() == traverse.end() || span >= 360.0;

            var deadZones = new ArrayList<YawSector>();
            List<Object> rawDead = Fields.asList(m.get("deadZone"));
            if (rawDead != null) {
                for (Object o : rawDead) {
                    YawSector z = readYawSector(o);
                    if (z != null) deadZones.add(z);
                }
            }

            YawSector aimOffsets = readYawSector(m.get("additionalAimSector"));
            if (aimOffsets != null && aimOffsets.start() == 0.0 && aimOffsets.end() == 0.0) aimOffsets = null;

            var ammo = new ArrayList<String>();
            List<Object> rawAmmo = Fields.asList(m.get("ammoList"));
            if (rawAmmo != null) {
                for (Object o : rawAmmo) if (o instanceof String s) ammo.add(s);
            }

            out.add(new MountAim(key, unlimited, traverse, List.copyOf(deadZones), aimOffsets, barrels,
                    List.copyOf(ammo)));
        }
        return out;
    }

    private static String firstComponent(Ship ship, String slotName, String optionKey, String compKey) {
        if (optionKey == null) return null;
        UpgradeSlot slot = ship.upgradeInfo().slot(slotName);
        if (slot == null) return null;
        for (UpgradeOption o : slot.options()) {
            if (!o.key().equals(optionKey)) continue;
            List<String> names = o.componentNames(compKey);
            if (names != null && !names.isEmpty()) return names.get(0);
        }
        return null;
    }

    private static YawSector readYawSector(Object value) {
        List<Object> list = Fields.asList(value);
        if (list == null) return null;
        var numbers = new ArrayList<Double>();
        for (Object o : list) if (o instanceof Number n) numbers.add(n.doubleValue());
        if (numbers.size() != 2) return null;
        return new YawSector(numbers.get(0), numbers.get(1));
    }

    private static Integer count(Object v) {
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 0 && d == Math.floor(d)) return (int) Math.round(d);
        }
        return null;
    }

    private static double mod360(double deg) {
        return ((deg % 360.0) + 360.0) % 360.0;
    }

    /** 对齐 ComponentsFactory.hardpointKindMatches：HP_<nation><kind>_<idx>。 */
    static boolean hardpointKindMatches(String key, String kind) {
        if (key == null || !key.startsWith("HP_")) return false;
        String rest = key.substring(3);
        return rest.length() > 1 + kind.length()
                && rest.startsWith(kind, 1)
                && rest.charAt(1 + kind.length()) == '_';
    }
}
