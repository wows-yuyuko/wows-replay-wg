package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ArmorFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ArtilleryFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.DurabilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.MobilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.SecondariesFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ShellStatsFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.TorpedoesFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.UnderwaterMobilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.VisibilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.WeaponTables;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** P2 步骤 2-4 的 factory 单测：真实 15.10 锚点 + modifier 折叠 + 边界。 */
class FactoriesTest {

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

    @Test
    void durabilityRoundsHealthAndFoldsModifiers() {
        var c = ComponentsFactory.build(ship("PASD013_Gearing_1945"));
        var hull = c.hull("PAUH911_Gearing_1945");
        var base = DurabilityFactory.durability(hull, 10, ModifierBundle.identity());
        assertEquals(19400.0, base.health(), 1e-9);
        assertEquals(0.0, base.torpedoProtection(), 1e-12);

        // (19400 + 1000*10) * 1.1 = 32340 → ceil(32340/50)*50 = 32350
        var mods = ModifierBundle.of(Map.of("healthHullCoeff", 1.1), Map.of("healthPerLevel", 1000.0), Map.of());
        var scaled = DurabilityFactory.durability(hull, 10, mods);
        assertEquals(32350.0, scaled.health(), 1e-6);

        // floodProb=0 → 0*2*100 + 5 = 5
        var tpMods = ModifierBundle.of(Map.of("uwCoeffMultiplier", 2.0), Map.of("uwCoeffBonus", 5.0), Map.of());
        assertEquals(5.0, DurabilityFactory.durability(hull, 10, tpMods).torpedoProtection(), 1e-9);
    }

    @Test
    void mobilityClampsSpeedCoefAndScalesRudderTime() {
        var c = ComponentsFactory.build(ship("PASD013_Gearing_1945"));
        var hull = c.hull("PAUH911_Gearing_1945");
        var engine = c.engine("PAUE903_D10_ENG_STOCK");
        var base = MobilityFactory.mobility(hull, engine, ModifierBundle.identity());
        assertEquals(36.0, base.speed(), 1e-9);            // 36 * clamp(1+1,0,1)
        assertEquals(640.0, base.turningRadius(), 1e-9);
        assertEquals(4.25 * 2.0 / 2.61, base.rudderTime(), 1e-9);

        assertEquals(18.0, MobilityFactory.mobility(hull, null,
                ModifierBundle.ofCoef(Map.of("speedCoef", 0.5))).speed(), 1e-9);
        // engine=null → 只有 hull.speedCoef(=1) → clamp 后 1
        assertEquals(36.0, MobilityFactory.mobility(hull, null, ModifierBundle.identity()).speed(), 1e-9);
    }

    @Test
    void armorExtremesAndDefaults() {
        var c = ComponentsFactory.build(ship("PASD013_Gearing_1945"));
        var hull = c.hull("PAUH911_Gearing_1945");
        var arty = c.artillery("PAUA903_D10_ART_STOCK");
        var armor = ArmorFactory.armor(hull.armor(), List.of(arty.guns().get(0).armor()));
        assertNotNull(armor);
        assertEquals(13.0, armor.min(), 1e-9);
        assertEquals(21.0, armor.max(), 1e-9);

        assertNull(ArmorFactory.armor(Map.of(), List.of()));
        // 无归类装甲（material 0 = "common" 不属任何装甲类型）→ 客户端默认 6/6
        var fallback = ArmorFactory.armor(Map.of(0L, 100.0, 1L, 0.0), List.of());
        assertEquals(6.0, fallback.min(), 1e-9);
        assertEquals(6.0, fallback.max(), 1e-9);
    }

    @Test
    void visibilityGearingGoldenAnchorAndBigGunCoef() {
        var c = ComponentsFactory.build(ship("PASD013_Gearing_1945"));
        var hull = c.hull("PAUH911_Gearing_1945");
        var vis = VisibilityFactory.visibility(hull, false, 11.12, null, ModifierBundle.identity());
        assertEquals(7.33, vis.seaDetection(), 1e-9);
        assertEquals(9.33, vis.seaDetectionOnFire(), 1e-9);
        assertEquals(3.41, vis.airDetection(), 1e-9);
        assertEquals(5.41, vis.airDetectionOnFire(), 1e-9);
        assertEquals(2.83, vis.detectionInSmoke(), 1e-9);
        assertEquals(11.12, vis.mainGunRangeDetection(), 1e-9);
        assertNull(vis.secondaryRangeDetection());
        assertEquals(3.41, vis.periscopeDepthDetection(), 1e-9);

        var mods = ModifierBundle.ofCoef(Map.of("GMBigGunVisibilityCoeff", 0.9));
        var big = VisibilityFactory.visibility(hull, true, null, null, mods);
        assertEquals(7.33 * 0.9, big.seaDetection(), 1e-9);
        assertNull(big.mainGunRangeDetection());
    }

    @Test
    void batteryAndUnderwaterMobility() {
        var c = ComponentsFactory.build(ship("PASS210_Balao"));
        var hull = c.hull("PAUH900_S10_HULL_STOCK");
        var b = com.shinoaki.wowsreplay.shipdata.ttx.factories.BatteryFactory.battery(hull, ModifierBundle.identity());
        assertNotNull(b);
        assertEquals(240.0, b.capacity(), 1e-9);
        assertEquals(1.2, b.regeneration(), 1e-9);
        var u = UnderwaterMobilityFactory.underwaterMobility(hull, ModifierBundle.identity());
        assertNotNull(u);
        assertEquals(30.0, u.periscopeSpeed(), 1e-6);
        assertEquals(26.01, u.speed(), 1e-6);
        assertEquals(26.07 * 2.0 / 2.61, u.rudderTime(), 1e-9);
        assertEquals(3.3, u.buoyancySpeed(), 1e-9);
        // 非潜艇：无 battery / underwater（hull 无字段）。
        var gear = ComponentsFactory.build(ship("PASD013_Gearing_1945")).hull("PAUH911_Gearing_1945");
        assertNull(com.shinoaki.wowsreplay.shipdata.ttx.factories.BatteryFactory.battery(gear, ModifierBundle.identity()));
        assertNull(UnderwaterMobilityFactory.underwaterMobility(gear, ModifierBundle.identity()));
    }

    @Test
    void dispersionEllipseAndRangeCap() {
        // North Carolina 锚点（constants.rs:240-245）：gun 2.0/12.0/1000.0，21.143 km → ~271 m。
        var curve = new Constants.DispersionCurve(2.0, 12.0, 1000.0, 1.0, 1.4, 1.8, 0.5);
        var e = Constants.dispersionEllipse(curve, 21.143, 21.143, 1.0);
        assertEquals(271.43, e.horizontalMeters(), 0.1);
        assertEquals(e.horizontalMeters() * 1.8, e.verticalMeters(), 1e-6); // max range → radiusOnMax

        var gearingShip = ship("PASD013_Gearing_1945");
        var ad = Orchestrator.artilleryDispersion(gearingShip, Selection.stock(gearingShip), ModifierBundle.identity());
        assertNotNull(ad);
        assertEquals(11.12, ad.maxRangeKm(), 1e-9);
        var ell = ad.atMaxRange();
        assertEquals(98.4, ell.horizontalMeters(), 1e-3);
        assertEquals(59.04, ell.verticalMeters(), 1e-3);

        var capped = ArtilleryFactory.artillery(ComponentsFactory.build(gearingShip).artillery("PAUA903_D10_ART_STOCK"),
                1.0, 10, index, ModifierBundle.of(Map.of(), Map.of(), Map.of("GMMaxDistAbsoluteCap", 9000.0)));
        assertEquals(9.0, capped.range(), 1e-9);
    }

    @Test
    void shellStatsStockAndWeaponTables() {
        assertEquals(WeaponTables.StatWeaponType.MainHe, WeaponTables.ammoToStatWeaponTable("HE"));
        assertEquals(WeaponTables.StatWeaponType.MainAp, WeaponTables.ammoToStatWeaponTable("AP"));
        assertEquals(WeaponTables.StatWeaponType.MainCs, WeaponTables.ammoToStatWeaponTable("CS"));
        assertEquals(WeaponTables.StatWeaponType.Other, WeaponTables.ammoToStatWeaponTable("torpedo"));
        assertEquals(1.0, WeaponTables.alphaDamageCoeff(WeaponTables.StatWeaponType.MainHe,
                ModifierBundle.identity(), false), 1e-12);
        assertEquals(1.0, WeaponTables.artilleryDamageCoeff(0.127, WeaponTables.StatWeaponType.MainAp,
                ModifierBundle.identity(), Constants.HEAVY_CRUISER_SHELL_DIAMETER_M), 1e-12);

        assertTrue(WeaponTables.isSmallProjectile(WeaponTables.BurnSpecies.Artillery, 0.127, 0.16));
        assertFalse(WeaponTables.isSmallProjectile(WeaponTables.BurnSpecies.Artillery, 0.203, 0.16));
        assertTrue(WeaponTables.isSmallProjectile(WeaponTables.BurnSpecies.Artillery, null, 0.16));
        assertFalse(WeaponTables.isSmallProjectile(WeaponTables.BurnSpecies.PlaneBomb, 0.05, 0.16));

        assertEquals(0.12, WeaponTables.calculateBurnChance(WeaponTables.BurnSpecies.Artillery, 10, 0.12,
                ModifierBundle.identity(), false), 1e-12);
        var mods = ModifierBundle.of(Map.of("burnChanceMultiplier", 0.5), Map.of("artilleryBurnChanceBonus", 0.01), Map.of());
        // bonus 在 multiplier 之前：(0.12 + 0.01) * 0.5 = 0.065
        assertEquals((0.12 + 0.01) * 0.5, WeaponTables.calculateBurnChance(WeaponTables.BurnSpecies.Artillery,
                10, 0.12, mods, false), 1e-12);

        // Gearing HE shell：damage 1800, burn 5%, pen floor(alphaPiercingHE), max_ammo=-1。
        var g = ship("PASD013_Gearing_1945");
        var art = Orchestrator.shipStats(g, index).artillery();
        assertEquals(2, art.shells().size());
        var he = art.shells().get(0);
        assertEquals("HE", he.ammo());
        assertEquals(1800.0, he.damage(), 1e-6);
        assertEquals(5.0, he.burnChance(), 1e-9);
        assertEquals(0.0, he.floodChance(), 1e-9);
        assertEquals(21.0, he.penetration(), 1e-9);
        assertEquals(-1, he.maxAmmo());
        assertEquals(127.0, he.caliber(), 1e-3);
        assertEquals(792.0, he.speed(), 1e-6);
        var ap = art.shells().get(1);
        assertEquals("AP", ap.ammo());
        assertNull(ap.penetration(), "AP 穿深为弹道模拟，无闭式值");
    }

    @Test
    void torpedoesAndSecondariesAnchors() {
        var gear = ship("PASD013_Gearing_1945");
        var gc = ComponentsFactory.build(gear);
        var t = TorpedoesFactory.torpedoes(gc.torpedoes("PAUT902_D10_NEW_STOCK"), index, ModifierBundle.identity());
        assertNotNull(t);
        assertEquals(103.0, t.reloadTime(), 1e-9);
        assertEquals(2, t.launchers().size());
        assertEquals(25.0, t.launchers().get(0).rotationSpeed(), 1e-9);
        assertEquals(7.2, t.launchers().get(0).rotationTime(), 1e-9);
        assertEquals(5, t.launchers().get(0).numBarrels());
        assertEquals(1, t.torpedoes().size());
        var tt = t.torpedoes().get(0);
        assertEquals("PAPT027_Mk_16_mod_1", tt.name());
        assertEquals(19033.333984375, tt.damage(), 1e-3);
        assertEquals(66.0, tt.speed(), 1e-9);
        assertEquals(10.5, tt.range(), 1e-9);
        assertEquals(1.4, tt.visibility(), 1e-6);
        assertNull(tt.distanceOfMaxDamage());
        assertNull(tt.isDamageIncreasing());

        var bogue = ComponentsFactory.build(ship("PASA002_Bogue_1942"));
        var s = SecondariesFactory.secondaries(bogue.secondaries("PAUH431_Bogue_1942"), 5, index, ModifierBundle.identity());
        assertNotNull(s);
        assertEquals(4.0, s.range(), 1e-9);
        assertEquals(1, s.mounts().size()); // 两门同 stats → 合成一个 mount
        assertEquals("127 mm", s.mounts().get(0).label());
        assertEquals(2, s.mounts().get(0).numMounts());
        assertEquals(1, s.mounts().get(0).numBarrels());
        assertEquals(List.of("HP_AGS_1", "HP_AGS_2"), s.mounts().get(0).hardpoints());
        assertEquals(7.0, s.mounts().get(0).reloadTime(), 1e-9);

        // Yamato 混合口径副炮：3 组，重复口径标签 "127 mm" / "127 mm (2)"。
        var yam = Orchestrator.shipStats(ship("PJSB018_Yamato_1944"), index).secondaries();
        assertEquals(List.of("155 mm", "127 mm", "127 mm (2)"),
                yam.mounts().stream().map(ShipStats.SecondaryMount::label).toList());
        assertEquals(List.of(2, 6, 6),
                yam.mounts().stream().map(ShipStats.SecondaryMount::numMounts).toList());
    }

    @Test
    void emptyArmsYieldNull() {
        assertNull(ArtilleryFactory.artillery(new Components.Artillery(1000.0, 2.0, List.of()), 1.0, 10, index,
                ModifierBundle.identity()));
        assertNull(TorpedoesFactory.torpedoes(List.of(), index, ModifierBundle.identity()));
        assertNull(SecondariesFactory.secondaries(new Components.Secondaries(1000.0, 1.0, List.of()), 10, index,
                ModifierBundle.identity()));
    }
    @Test
    void formulaLedgerCoversAllP2FormulaIds() {
        assertEquals(FormulaId.values().length, FormulaLedger.ENTRIES.size());
        var seen = java.util.EnumSet.noneOf(FormulaId.class);
        for (var e : FormulaLedger.ENTRIES) {
            assertTrue(seen.add(e.id()), "duplicate ledger id " + e.id());
            assertFalse(e.reference().isBlank(), e.id() + " reference blank");
            assertFalse(e.reference().contains("待补"), e.id() + " reference not filled");
            assertFalse(e.summary().isBlank());
        }
        assertEquals(FormulaId.values().length, seen.size());
    }
}
