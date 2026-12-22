package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.api.CompileOptions;
import com.shinoaki.wowsreplay.shipdata.api.CompileReport;
import com.shinoaki.wowsreplay.shipdata.api.ShipDataCompiler;
import com.shinoaki.wowsreplay.shipdata.emit.View;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.spi.HullGeometryQuery;
import com.shinoaki.wowsreplay.shipdata.spi.HullHardpointFacings;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.view.ViewBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P5：by-bearing 派生 + {@link HullHardpointFacings} SPI 的测试。
 *
 * <p>真实 hardpoint facing 来自 armor extract（GameParams 没有），这里用假 SPI 提供朝向：
 * 以 Hindenburg 的 aiming mount 硬点集合为键、全部给 0°（船头向），验证 SPI 被调用、coverage
 * 能建立、缺失 facing 时退回 {@code coverage: None} 语义。</p>
 */
class BearingTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static GameParamsIndex index;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
    }

    static Ship shipByIndex(String indexName) {
        return ShipMapper.toShip(index.byIndex(indexName), index, new Fields(new ArrayList<>()));
    }

    @Test
    void perBearingBestTieBreak() {
        assertEquals(90, PerBearing.uniform(1.0).best(), "全等 → 取正横 90°，不是 270°");
        assertEquals(180, PerBearing.fromFn(b -> b == 180 ? 1.0 : 0.0).best());
        // 30 与 330 同值同离正横 → 取较小角 30。
        assertEquals(30, PerBearing.fromFn(b -> (b == 30 || b == 330) ? 2.0 : 0.0).best());
        assertEquals(1.0, PerBearing.uniform(1.0).at(360), "at() 取模");
        var doubled = PerBearing.uniform(1.5).plus(PerBearing.uniform(2.0));
        assertEquals(3.5, doubled.at(123), 1e-12);
        assertEquals(2.0, PerBearing.uniform(1.0).max(PerBearing.uniform(2.0)).at(0), 1e-12);
    }

    @Test
    void mountAimCanFireAtFollowsTraverseDeadZoneAndAimOffsets() {
        var unlimited = new MountCoverage.MountAim("HP_X_1", true, new MountCoverage.YawSector(0, 0),
                List.of(), null, 3, List.of());
        assertTrue(unlimited.canFireAt(0), "两端相等 → 不限转");
        assertTrue(unlimited.canFireAt(179), "不限转任意角");
        assertTrue(unlimited.canFireAt(-123));

        var limited = new MountCoverage.MountAim("HP_X_1", false, new MountCoverage.YawSector(-90, 90),
                List.of(), null, 3, List.of());
        assertTrue(limited.canFireAt(0));
        assertTrue(limited.canFireAt(90), "两端包含");
        assertTrue(limited.canFireAt(-90));
        assertFalse(limited.canFireAt(100));

        var dead = new MountCoverage.MountAim("HP_X_1", false, new MountCoverage.YawSector(-90, 90),
                List.of(new MountCoverage.YawSector(0, 30)), null, 3, List.of());
        assertFalse(dead.canFireAt(10), "deadZone 内不能开火");
        assertTrue(dead.canFireAt(40));

        // 鱼雷 start maneuver（additionalAimSector [0,65]）：发射器可在 [yaw-65, yaw] 的朝向发射。
        // 有效 launcher 朝向 = (36,88]；yaw=88 → launcher ∈ [23,88] 有交集 → 可达；yaw=0 → [-65,0] 无交集。
        var aiming = new MountCoverage.MountAim("HP_X_1", false, new MountCoverage.YawSector(0, 88),
                List.of(new MountCoverage.YawSector(0, 36)), new MountCoverage.YawSector(0, 65), 5, List.of());
        assertTrue(aiming.canFireAt(88), "经转向后可达");
        assertFalse(aiming.canFireAt(0), "launcher 扇区与可发射扇区无交集");
    }

    @Test
    void spiFacingsEnableTheTenByBearingDerivedRows() {
        Ship ship = shipByIndex("PGSC110"); // Hindenburg：主炮 + 副炮 + 鱼雷 + reload buff 消耗品
        Selection sel = Selection.stock(ship);
        ShipStats stats = Orchestrator.shipStats(ship, index);
        var ranges = Derived.StockRanges.fromStockCard(stats);
        List<DerivedRow> base = Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index);
        assertTrue(base.stream().noneMatch(r -> r.stat() == DerivedStat.FiresPerMinuteTotal));
        assertTrue(base.stream().noneMatch(r -> r.stat() == DerivedStat.TorpedoesPerMinute));

        var hardpoints = new ArrayList<String>();
        for (String kind : List.of("GM", "GS", "GT")) {
            for (MountCoverage.MountAim m : MountCoverage.aimingMounts(ship, sel, kind)) hardpoints.add(m.hardpoint());
        }
        assertFalse(hardpoints.isEmpty());

        AtomicReference<HullGeometryQuery> seen = new AtomicReference<>();
        HullHardpointFacings facings = query -> {
            seen.set(query);
            var map = new LinkedHashMap<String, Double>();
            for (String hp : hardpoints) map.put(hp, 0.0);
            return map;
        };
        List<DerivedRow> rows = Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index, false,
                facings);

        assertNotNull(seen.get(), "SPI 应被调用");
        assertEquals(ship.id(), seen.get().shipId());
        assertEquals("PGSC110", seen.get().shipIndex());
        assertEquals(ship.name(), seen.get().shipName());
        assertEquals(sel.hull(), seen.get().hullUpgrade());

        // 原来缺的 10 项里，Hindenburg 应有的都出现了。
        for (DerivedStat stat : List.of(DerivedStat.FiresPerMinuteTotal, DerivedStat.FiresPerMinuteMainBattery,
                DerivedStat.FiresPerMinuteSecondary, DerivedStat.FiresPerMinuteSecondaryGroup,
                DerivedStat.TorpedoesPerMinute, DerivedStat.TorpedoesPerMinuteWithReloadBuff,
                DerivedStat.TorpedoDamagePerMinute, DerivedStat.TorpedoDamagePerMinuteWithReloadBuff)) {
            assertTrue(rows.stream().anyMatch(r -> r.stat() == stat), "missing " + stat);
        }
        // 没有 ReloadBooster 消耗品 → booster cadence 的 one-target 行不出。
        assertTrue(rows.stream().noneMatch(r -> r.stat() == DerivedStat.TorpedoesPerMinuteWithReloadBooster));

        DerivedRow total = find(rows, DerivedStat.FiresPerMinuteTotal, null);
        DerivedRow totalAll = find(rows, DerivedStat.FiresPerMinuteTotalAllMounts, null);
        assertNotNull(total);
        assertTrue(total.value() <= totalAll.value() + 1e-9, "by-bearing ≤ all-mounts 上限");
        assertTrue(total.value() > 0.0);

        DerivedRow one = find(rows, DerivedStat.TorpedoesPerMinute, null);
        DerivedRow all = find(rows, DerivedStat.TorpedoesPerMinuteAllLaunchers, null);
        assertNotNull(one);
        assertTrue(one.value() <= all.value() + 1e-9);
        assertTrue(one.value() > 0.0);

        // 主炮 by-bearing 只按有起火的弹种（HE）出，qualifier 与弹种一致。
        var mainRows = rows.stream().filter(r -> r.stat() == DerivedStat.FiresPerMinuteMainBattery).toList();
        assertFalse(mainRows.isEmpty());
        for (DerivedRow r : mainRows) assertNotNull(r.qualifier());
    }

    @Test
    void missingFacingFallsBackToCoverageNone() {
        Ship ship = shipByIndex("PGSC110");
        Selection sel = Selection.stock(ship);
        ShipStats stats = Orchestrator.shipStats(ship, index);
        var ranges = Derived.StockRanges.fromStockCard(stats);
        List<DerivedRow> base = Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index);

        String first = MountCoverage.aimingMounts(ship, sel, "GM").get(0).hardpoint();
        HullHardpointFacings partial = q -> Map.of(first, 0.0);
        List<DerivedRow> rows = Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index, false,
                partial);
        assertEquals(base.stream().map(r -> r.stat() + "|" + r.qualifier()).toList(),
                rows.stream().map(r -> r.stat() + "|" + r.qualifier()).toList(),
                "缺任一 aiming mount 的 facing → 整条 coverage 不可用，by-bearing 行不出");

        // 抛异常的 SPI 也按无数据处理。
        HullHardpointFacings throwing = q -> { throw new IllegalStateException("boom"); };
        List<DerivedRow> rows2 = Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index, false,
                throwing);
        assertEquals(base.size(), rows2.size());
    }

    @Test
    void byBearingDerivedRowsReachTheView() {
        Ship ship = shipByIndex("PGSC110");
        Selection sel = Selection.stock(ship);
        ShipStats stats = Orchestrator.shipStats(ship, index);
        var ranges = Derived.StockRanges.fromStockCard(stats);
        var hardpoints = new ArrayList<String>();
        for (String kind : List.of("GM", "GS", "GT")) {
            for (MountCoverage.MountAim m : MountCoverage.aimingMounts(ship, sel, kind)) hardpoints.add(m.hardpoint());
        }
        HullHardpointFacings facings = q -> {
            var map = new LinkedHashMap<String, Double>();
            for (String hp : hardpoints) map.put(hp, 0.0);
            return map;
        };

        View view = ViewBuilder.build(stats, Derived.core(ship, sel, stats, ModifierBundle.identity(), ranges, index,
                false, facings));
        var keys = viewKeys(view);
        assertTrue(keys.contains("derived.FiresPerMinuteTotal"), "by-bearing 行应有 view spec");
        assertTrue(keys.contains("derived.FiresPerMinuteTotalAllMounts"));
        assertTrue(keys.contains("derived.FiresPerMinuteSecondary"));
        assertTrue(keys.contains("derived.FiresPerMinuteMainBattery.HE"));
        assertTrue(keys.contains("derived.TorpedoesPerMinute"));
        assertTrue(keys.stream().anyMatch(k -> k.startsWith("derived.TorpedoDamagePerMinute.")),
                "鱼雷 by-bearing 伤害行");

        var baseKeys = viewKeys(ViewBuilder.build(stats, Derived.core(ship, sel, stats, ModifierBundle.identity(),
                ranges, index)));
        assertFalse(baseKeys.contains("derived.FiresPerMinuteTotal"));
        assertFalse(baseKeys.contains("derived.TorpedoesPerMinute"));
    }

    static HashSet<String> viewKeys(View view) {
        var keys = new HashSet<String>();
        for (View.Section s : view.sections()) {
            for (View.Block b : s.blocks()) {
                for (View.Row r : b.rows()) keys.add(r.key());
            }
        }
        return keys;
    }

    @Test
    void compileOptionsSpiEnablesByBearingRowsInOutput() throws Exception {
        Ship ship = shipByIndex("PGSC110");
        Selection sel = Selection.stock(ship);
        var hardpoints = new ArrayList<String>();
        for (String kind : List.of("GM", "GS", "GT")) {
            for (MountCoverage.MountAim m : MountCoverage.aimingMounts(ship, sel, kind)) hardpoints.add(m.hardpoint());
        }
        HullHardpointFacings facings = q -> {
            var map = new LinkedHashMap<String, Double>();
            for (String hp : hardpoints) map.put(hp, 0.0);
            return map;
        };
        Path tmp = Files.createTempDirectory("shipdata-spi-test-");
        try {
            CompileReport report = ShipDataCompiler.compile(new CompileOptions(SAMPLE, tmp.resolve("out"), null,
                    List.of("PGSC110"), false, facings));
            assertEquals(1, report.counts().shipFiles());
            Path outDir = tmp.resolve("out");
            Path shipJson;
            try (var list = Files.list(outDir)) {
                Path partial = list.filter(p -> p.getFileName().toString().startsWith(".partial-"))
                        .findFirst().orElse(outDir);
                shipJson = partial.resolve("ships").resolve(ship.id() + ".json");
            }
            String json = Files.readString(shipJson);
            assertTrue(json.contains("\"FiresPerMinuteTotal\""), "SPI 有数据 → 输出 by-bearing 派生");
            assertTrue(json.contains("\"FiresPerMinuteMainBattery\""));
            assertTrue(json.contains("\"TorpedoesPerMinute\""));
        } finally {
            try (var walk = Files.walk(tmp)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (java.io.IOException ignored) {
                        // best effort cleanup
                    }
                });
            }
        }
    }

    static DerivedRow find(List<DerivedRow> rows, DerivedStat stat, String qualifier) {
        return rows.stream().filter(r -> r.stat() == stat
                && java.util.Objects.equals(r.qualifier(), qualifier)).findFirst().orElse(null);
    }
}
