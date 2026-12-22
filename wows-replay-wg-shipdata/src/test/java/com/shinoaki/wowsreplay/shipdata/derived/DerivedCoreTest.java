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
                "TorpedoTubes|null|count",
                "ConsumableAllChargesTime|smokeGenerator|s",
                "ConsumableAllChargesTime|speedBoosters|s",
                "ConsumableAllChargesTime|auxTorpBooster|s",
                "FiresPerMinuteTotalAllMounts|null|fires/min",
                "TorpedoesPerMinuteAllLaunchers|null|torpedoes/min",
                "TorpedoDamagePerMinuteAllLaunchers|PAPT027_Mk_16_mod_1|hp/min",
                "FireChanceReduction|null|%",
                "FireZones|null|count",
                "FireDuration|null|s",
                "FireDamagePerSecond|null|%",
                "FireDamage|null|hp",
                "FloodDuration|null|s",
                "FloodDamagePerSecond|null|%",
                "FloodDamage|null|hp",
                "AaShortDps|null|hp/s",
                "AaMediumDps|null|hp/s",
                "AaLongDps|null|hp/s",
                "AaShortRange|null|km",
                "AaMediumRange|null|km",
                "AaLongRange|null|km",
                "AaShortMounts|null|count",
                "AaMediumMounts|null|count",
                "AaLongMounts|null|count",
                "AaFlakCount|null|count",
                "AaFlakDamage|null|hp",
                "AaRating|null|hp"),
                rows.stream().map(r -> r.stat() + "|" + r.qualifier() + "|" + r.unit().wire()).toList());
        // P5：起火/进水/消耗品总时长
        assertEquals(49.95, find(rows, DerivedStat.FireChanceReduction, null).value(), 1e-6);
        assertEquals(4.0, find(rows, DerivedStat.FireZones, null).value(), 1e-9);
        assertEquals(570.0, find(rows, DerivedStat.ConsumableAllChargesTime, "smokeGenerator").value(), 1e-9);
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
        assertEquals(19, rows.size(), "Bogue: 2 副炮散布 + 8 起火/进水 + 2 起火每分钟 + 7 AA（P5）");
        assertEquals(DerivedStat.SecondaryDispersionAtStockRange, rows.get(0).stat());
        assertEquals(DerivedStat.SecondaryVerticalDispersionAtStockRange, rows.get(1).stat());
        assertEquals("127 mm", rows.get(0).qualifier());
        assertEquals(258.000244140625, rows.get(0).value(), 1e-4);
        assertEquals(258.000244140625, rows.get(1).value(), 1e-4);
    }

    @Test
    void submarineAndCruiserAnchors() {
        List<DerivedRow> sub = core("PASS210_Balao");
        assertEquals(DerivedStat.TorpedoTubes, sub.get(0).stat());
        assertEquals(10.0, sub.get(0).value(), 1e-9);
        assertEquals(200.0, find(sub, DerivedStat.BatteryRechargeTime, null).value(), 1e-9);
        assertEquals(1.0, find(sub, DerivedStat.FireZones, null).value(), 1e-9, "潜艇只有 1 个起火区");
        assertEquals(225.0, find(sub, DerivedStat.ConsumableAllChargesTime, "crashCrew").value(), 1e-9);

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
    void antiAirDerivedAnchors() {
        List<DerivedRow> rows = core("PASD013_Gearing_1945");
        assertEquals(105.0, find(rows, DerivedStat.AaShortDps, null).value(), 1e-9);
        assertEquals(109.0, find(rows, DerivedStat.AaMediumDps, null).value(), 1e-9);
        assertEquals(63.0, find(rows, DerivedStat.AaLongDps, null).value(), 1e-9);
        assertEquals(2.0, find(rows, DerivedStat.AaShortRange, null).value(), 1e-9);
        assertEquals(3.5, find(rows, DerivedStat.AaMediumRange, null).value(), 1e-9);
        assertEquals(5.8, find(rows, DerivedStat.AaLongRange, null).value(), 1e-9);
        assertEquals(12.0, find(rows, DerivedStat.AaShortMounts, null).value(), 1e-9);
        assertEquals(4.0, find(rows, DerivedStat.AaMediumMounts, null).value(), 1e-9);
        assertEquals(3.0, find(rows, DerivedStat.AaLongMounts, null).value(), 1e-9);
        assertEquals(3.0, find(rows, DerivedStat.AaFlakCount, null).value(), 1e-9);
        assertEquals(1680.0, find(rows, DerivedStat.AaFlakDamage, null).value(), 1e-9);
        assertEquals(3708.0, find(rows, DerivedStat.AaRating, null).value(), 1e-9);

        // 潜艇没有防空 aura → 不出 Aa 行；Tianjin 的 AA 只有 medium/long。
        assertTrue(core("PASS210_Balao").stream().noneMatch(r -> r.stat().name().startsWith("Aa")));
        List<DerivedRow> tj = core("PZSC719_Tianjin");
        assertEquals(330.0, find(tj, DerivedStat.AaMediumDps, null).value(), 1e-9);
        assertEquals(6540.0, find(tj, DerivedStat.AaRating, null).value(), 1e-9);
    }

    static List<DerivedRow> indexedCore(String indexName) {
        Ship s = ShipMapper.toShip(index.byIndex(indexName), index, new Fields(new ArrayList<>()));
        ShipStats stats = Orchestrator.shipStats(s, index);
        return Derived.core(s, Selection.stock(s), stats, ModifierBundle.identity(),
                Derived.StockRanges.fromStockCard(stats), index);
    }

    @Test
    void torpedoCadenceAnchors() {
        // PGSB989：torpedoReloader（r=70 w=1）→ WithReloadBoosterAllLaunchers。
        List<DerivedRow> booster = indexedCore("PGSB989");
        assertEquals(4.0, find(booster, DerivedStat.TorpedoesPerMinuteAllLaunchers, null).value(), 1e-9);
        DerivedRow boostRow = find(booster, DerivedStat.TorpedoesPerMinuteWithReloadBoosterAllLaunchers, null);
        assertEquals(7.933884297520661, boostRow.value(), 1e-9);
        assertEquals("torpedoReloader", boostRow.consumable());
        assertEquals(84892.56198347108, find(booster,
                DerivedStat.TorpedoDamagePerMinuteWithReloadBoosterAllLaunchers,
                "PGPT989_G7_T1_ASF_A_PRINZ_SIGISMUND").value(), 1e-6);

        // PBSB998：auxTorpBooster buff（GTShotDelay=0.8）→ WithReloadBuffAllLaunchers。
        List<DerivedRow> buff = indexedCore("PBSB998");
        assertEquals(2.4, find(buff, DerivedStat.TorpedoesPerMinuteAllLaunchers, null).value(), 1e-9);
        DerivedRow buffRow = find(buff, DerivedStat.TorpedoesPerMinuteWithReloadBuffAllLaunchers, null);
        assertEquals(2.52, buffRow.value(), 1e-9);
        assertEquals("auxTorpBooster", buffRow.consumable());
        assertEquals(53088.0, find(buff, DerivedStat.TorpedoDamagePerMinuteWithReloadBuffAllLaunchers,
                "PBPT901_622MM_LAWRENCE").value(), 1e-6);

        // 无 index 的 5 参 core 不产出 cadence 行（向后兼容）。
        List<DerivedRow> plain = core(index.byIndex("PGSB989").name());
        assertTrue(plain.stream().noneMatch(r -> r.stat().name().contains("WithReload")));
    }

    @Test
    void aircraftFireAnchors() {
        List<DerivedRow> rows = indexedCore("PASA002");
        assertEquals(600.0, find(rows, DerivedStat.FiresPerMinuteAircraft, "PAAD004_Douglas_SBD2").value(), 1e-9);
        assertEquals(10.08, find(rows, DerivedStat.FiresPerMinuteAircraft, "PAAF104_Langley_stock").value(), 1e-9);
        assertEquals(100.0, find(rows, DerivedStat.AircraftFireChance, "PAAD004_Douglas_SBD2").value(), 1e-9);
        assertEquals(7.0, find(rows, DerivedStat.AircraftFireChance, "PAAF104_Langley_stock").value(), 1e-9);
        // 601.02857 = 副炮 1.02857 + 机队最佳 600（squadron 取最大；air strike 无）。
        assertRel(601.0285714285715, find(rows, DerivedStat.FiresPerMinuteTotalAllMounts, null).value());
        // 无 index 时无 aircraft 行（向后兼容）。
        assertTrue(core("PASA002_Bogue_1942").stream().noneMatch(r -> r.stat() == DerivedStat.FiresPerMinuteAircraft));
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