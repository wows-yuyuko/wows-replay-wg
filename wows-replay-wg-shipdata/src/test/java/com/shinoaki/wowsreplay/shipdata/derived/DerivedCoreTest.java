package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** P2 步骤 5：derived 核心（齐射/DPM/散布/σ/鱼雷管数）手算锚点 + 修改器。 */
class DerivedCoreTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");
    static GameParamsIndex index;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
    }

    static Ship ship(String name) {
        return ShipMapper.toShip(index.byName(name), index, new Fields(new ArrayList<>()));
    }

    static List<DerivedRow> core(String name) {
        Ship s = ship(name);
        ShipStats stats = Orchestrator.shipStats(s, index);
        return Derived.core(s, Selection.stock(s), stats, ModifierBundle.identity(),
                Derived.StockRanges.fromStockCard(stats));
    }

    static DerivedRow find(List<DerivedRow> rows, DerivedStat stat, String qualifier) {
        return rows.stream().filter(r -> r.stat() == stat
                && java.util.Objects.equals(r.qualifier(), qualifier)).findFirst().orElse(null);
    }

    @Test
    void gearingCoreRowsEqualGoldenHandCalculation() {
        List<DerivedRow> rows = core("PASD013_Gearing_1945");
        assertEquals(List.of(
                "MainBatteryBarrels|null|count",
                "MainBatterySalvoDamage|HE|hp",
                "MainBatterySalvoDamage|AP|hp",
                "MainBatteryDamagePerMinute|HE|hp/min",
                "MainBatteryDamagePerMinute|AP|hp/min",
                "MainBatteryDispersionAtStockRange|null|m",
                "MainBatteryVerticalDispersionAtStockRange|null|m",
                "MainBatterySigma|null|ratio",
                "TorpedoTubes|null|count"),
                rows.stream().map(r -> r.stat() + "|" + r.qualifier() + "|" + r.unit().wire()).toList());
        assertEquals(98.40000915527344, find(rows, DerivedStat.MainBatteryDispersionAtStockRange, null).value(), 1e-4);
        assertEquals(59.04000473022461, find(rows, DerivedStat.MainBatteryVerticalDispersionAtStockRange, null).value(), 1e-4);

        // 手算：3 座 × 2 管 = 6；HE 1800×6=10800；AP 2100×6=12600；DPM=齐射×60/3s。
        assertEquals(6.0, find(rows, DerivedStat.MainBatteryBarrels, null).value(), 1e-9);
        assertEquals(10800.0, find(rows, DerivedStat.MainBatterySalvoDamage, "HE").value(), 1e-9);
        assertEquals(12600.0, find(rows, DerivedStat.MainBatterySalvoDamage, "AP").value(), 1e-9);
        assertEquals(216000.0, find(rows, DerivedStat.MainBatteryDamagePerMinute, "HE").value(), 1e-9);
        assertEquals(252000.0, find(rows, DerivedStat.MainBatteryDamagePerMinute, "AP").value(), 1e-9);
        assertEquals(2.0, find(rows, DerivedStat.MainBatterySigma, null).value(), 1e-9);
        assertEquals(10.0, find(rows, DerivedStat.TorpedoTubes, null).value(), 1e-9);

        // StockRange 下主炮散布 == 卡面（stock）artillery.dispersion / dispersion_vertical
        ShipStats stats = Orchestrator.shipStats(ship("PASD013_Gearing_1945"), index);
        assertEquals(stats.artillery().dispersion(),
                find(rows, DerivedStat.MainBatteryDispersionAtStockRange, null).value(), 1e-9);
        assertEquals(stats.artillery().dispersionVertical(),
                find(rows, DerivedStat.MainBatteryVerticalDispersionAtStockRange, null).value(), 1e-9);

        // DerivedRow → ShipVo.DerivedRow（Count 用整数 / 其它 double，unit wire）。
        var vo = find(rows, DerivedStat.MainBatteryBarrels, null).toShipVo();
        assertEquals("MainBatteryBarrels", vo.stat());
        assertEquals("count", vo.unit());
        assertEquals(6L, vo.value());
        assertNull(vo.qualifier());
        assertNull(vo.consumable());
    }

    @Test
    void modifiersScaleSigmaAndDispersion() {
        Ship s = ship("PASD013_Gearing_1945");
        ShipStats stats = Orchestrator.shipStats(s, index);
        var stockRanges = Derived.StockRanges.fromStockCard(stats);

        var sigmaRows = Derived.core(s, Selection.stock(s), stats,
                ModifierBundle.ofCoef(Map.of("GMSigmaCount", 1.5)), stockRanges);
        assertEquals(3.0, find(sigmaRows, DerivedStat.MainBatterySigma, null).value(), 1e-9);

        var dispRows = Derived.core(s, Selection.stock(s), stats,
                ModifierBundle.ofCoef(Map.of("GMIdealRadius", 0.5)), stockRanges);
        assertEquals(49.2, find(dispRows, DerivedStat.MainBatteryDispersionAtStockRange, null).value(), 1e-3);
        assertEquals(29.52, find(dispRows, DerivedStat.MainBatteryVerticalDispersionAtStockRange, null).value(), 1e-3);
    }

    @Test
    void carrierHasOnlySecondaryDispersion() {
        List<DerivedRow> rows = core("PASA002_Bogue_1942");
        assertEquals(2, rows.size());
        assertEquals(DerivedStat.SecondaryDispersionAtStockRange, rows.get(0).stat());
        assertEquals(DerivedStat.SecondaryVerticalDispersionAtStockRange, rows.get(1).stat());
        assertEquals("127 mm", rows.get(0).qualifier());
        assertEquals(258.000244140625, rows.get(0).value(), 1e-4);
        assertEquals(258.000244140625, rows.get(1).value(), 1e-4);
    }

    @Test
    void submarineAndCruiserAnchors() {
        List<DerivedRow> sub = core("PASS210_Balao");
        assertEquals(1, sub.size());
        assertEquals(DerivedStat.TorpedoTubes, sub.get(0).stat());
        assertEquals(10.0, sub.get(0).value(), 1e-9);

        List<DerivedRow> ca = core("PGSC110_Hindenburg");
        assertEquals(12.0, find(ca, DerivedStat.MainBatteryBarrels, null).value(), 1e-9);
        assertEquals(30000.0, find(ca, DerivedStat.MainBatterySalvoDamage, "HE").value(), 1e-9);
        assertEquals(70800.0, find(ca, DerivedStat.MainBatterySalvoDamage, "AP").value(), 1e-9);
        assertRel(183673.46875, find(ca, DerivedStat.MainBatteryDamagePerMinute, "HE").value());
        assertRel(433469.375, find(ca, DerivedStat.MainBatteryDamagePerMinute, "AP").value());
        assertEquals(2.05, find(ca, DerivedStat.MainBatterySigma, null).value(), 1e-6);
        assertEquals(16.0, find(ca, DerivedStat.TorpedoTubes, null).value(), 1e-9);
        assertEquals(503.1004638671875, find(ca, DerivedStat.SecondaryDispersionAtStockRange, "105 mm").value(), 1e-3);
    }

    @Test
    void mountSalvoFollowsRustSemantics() {
        var he = shell("PAPA001_HE", 2100.0);
        var alt = shell("PAPA002_HE", 1800.0);
        var noDamage = shell("PAPA003_HE", null);
        assertEquals(5400.0, Derived.mountSalvo(List.of("PAPA003_HE", "PAPA002_HE", "PAPA001_HE"), 3,
                List.of(he, alt, noDamage)), 1e-9);
        assertNull(Derived.mountSalvo(List.of("PAPA003_HE"), 3, List.of(he, noDamage)));
        assertNull(Derived.mountSalvo(List.of("PAPA001_HE"), 2, List.of()));
        assertNull(Derived.mountSalvo(List.of(), 2, List.of(he)));
    }

    @Test
    void stockRangesAndEmptyArtillery() {
        ShipStats g = Orchestrator.shipStats(ship("PASD013_Gearing_1945"), index);
        var sr = Derived.StockRanges.fromStockCard(g);
        assertEquals(11.12, sr.mainBatteryKm(), 1e-9);
        assertNull(sr.secondaryKm());

        Ship bogue = ship("PASA002_Bogue_1942");
        ShipStats bs = Orchestrator.shipStats(bogue, index);
        var bsr = Derived.StockRanges.fromStockCard(bs);
        assertNull(bsr.mainBatteryKm());
        assertEquals(4.0, bsr.secondaryKm(), 1e-9);

        // 无主炮：不产出 MainBattery* 行（Bogue 只有副炮散布）。
        List<DerivedRow> rows = core("PASA002_Bogue_1942");
        assertTrue(rows.stream().noneMatch(r -> r.stat().name().startsWith("MainBattery")));
        // 无 selection 防御：空 selection 下无主炮派生。
        var none = Derived.core(bogue, new Selection(null, null, null, null, null), bs,
                ModifierBundle.identity(), bsr);
        assertTrue(none.stream().noneMatch(r -> r.stat().name().startsWith("MainBattery")));
    }

    static void assertRel(double expected, double actual) {
        double scale = Math.max(1.0, Math.max(Math.abs(expected), Math.abs(actual)));
        assertTrue(Math.abs(expected - actual) <= 1e-4 * scale, () -> "expected " + expected + " but was " + actual);
    }

    static ShipStats.Shell shell(String name, Double damage) {
        return new ShipStats.Shell(name, "HE", damage, 127.0, 800.0, null, null, null, -1, null);
    }
}