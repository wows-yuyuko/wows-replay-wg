package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P2 步骤 1：ComponentsFactory 从 Ship 构建强类型组件快照（真实 15.10 锚点）。
 * 覆盖：硬点识别/排序、ammoList(Tuple) 读取、floodProb 推导、Gun.traverse(horizSector)、
 * armor 原始表、可选 hull（B_Hull）与 Bogue EngineDefault。
 */
class ComponentsFactoryTest {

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
    void gearingComponents() {
        Ship ship = ship("PASD013_Gearing_1945");
        Components c = ComponentsFactory.build(ship);
        Selection sel = Selection.stock(ship);
        assertEquals(new Selection("PAUH911_Gearing_1945", "PAUE903_D10_ENG_STOCK", "PAUA903_D10_ART_STOCK",
                "PAUT902_D10_NEW_STOCK", "PAUS911_Suo"), sel);

        assertEquals(1, c.hulls().size());
        Components.Hull h = c.hull("PAUH911_Gearing_1945");
        assertNotNull(h);
        assertEquals(19400.0, h.health(), 1e-9);
        assertEquals(36.0, h.maxSpeed(), 1e-9);
        assertEquals(1.0, h.speedCoef(), 1e-9);
        assertEquals(640.0, h.turningRadius(), 1e-9);
        assertEquals(4.25, h.rudderTime(), 1e-9);
        assertEquals(7.33, h.visibilityFactor(), 1e-9);
        assertEquals(3.41, h.visibilityFactorByPeriscope(), 1e-9);
        assertEquals(2.83, h.visibilityCoefGkInSmoke(), 1e-9);
        // floodProb 不是原始字段：floodNodes[0][0]==0.333 → 0.0（PreprocessedHull.py:12）
        assertEquals(0.0, h.floodProb(), 1e-12);
        assertEquals(2, h.floodNodes().size());
        assertEquals(4, h.burnNodes().size());
        assertTrue(h.depthSpeedCoefs().isEmpty());
        assertEquals(20, h.armor().size());
        assertNull(h.batteryCapacity());

        // 引擎、火控
        assertNotNull(c.engine("PAUE903_D10_ENG_STOCK"));
        assertNotNull(c.engine("PAUE903_D10_ENG_STOCK").speedCoef());
        assertEquals(1.0, c.fireControlMaxDistCoef("PAUS911_Suo"), 1e-9);
        assertEquals(1.0, c.fireControlSigmaCountCoef("PAUS911_Suo"), 1e-9);

        // 主炮：3 个 HP_AGM 硬点（HP_AGM_1..3），Tuple ammoList；散布七字段齐全；horizSector → hasTraverse。
        Components.Artillery a = c.artillery("PAUA903_D10_ART_STOCK");
        assertNotNull(a);
        assertEquals(11120.0, a.maxDist(), 1e-9);
        assertEquals(2.0, a.sigmaCount(), 1e-9);
        assertEquals(3, a.guns().size());
        Components.Gun g = a.guns().get(0);
        assertEquals(3.0, g.shotDelay(), 1e-9);
        assertEquals(25.0, g.rotationSpeed(), 1e-9); // rotationSpeed[0]
        assertEquals(2.0, g.numBarrels(), 1e-9);    // Long 2 → double
        assertEquals(0.127, g.barrelDiameter(), 1e-9);
        assertEquals(0.2, g.radiusOnZero(), 1e-9);
        assertEquals(0.5, g.radiusOnDelim(), 1e-9);
        assertEquals(0.6, g.radiusOnMax(), 1e-9);
        assertEquals(0.5, g.delim(), 1e-9);
        assertEquals(java.util.List.of("PAPA044_Main_127mm_HE_C_Mk_32", "PAPA004_Shell_127mm_AP_SC_Mk_38"), g.ammo());
        assertTrue(g.hasTraverse(), "horizSector 存在（MountPoint::traverse 的 Some）");
        assertFalse(g.armor().isEmpty());
        assertTrue(g.hasDispersionCurve());
        assertTrue(a.guns().stream().allMatch(x -> x.hasDispersionCurve() && x.hasTraverse()));

        // 鱼雷：2 个槽位选项（stock + 备选，各自 2 具发射管）；numBarrels 是 Double 5.0。
        assertNull(c.secondaries("PAUH911_Gearing_1945"));
        assertEquals(2, c.torpedoes("PAUT902_D10_NEW_STOCK").size());
        Components.TorpedoLauncher l = c.torpedoes("PAUT902_D10_NEW_STOCK").get(0);
        assertEquals(103.0, l.shotDelay(), 1e-9);
        assertEquals(25.0, l.rotationSpeed(), 1e-9);
        assertEquals(5.0, l.numBarrels(), 1e-9);
        assertEquals(0.2, l.ammoSwitchCoeff(), 1e-9);
        assertEquals(java.util.List.of("PAPT027_Mk_16_mod_1"), l.ammo());
        assertEquals(116.0, c.torpedoes("PAUT901_D10_TORP_STOCK").get(0).shotDelay(), 1e-9);
        assertEquals(java.util.List.of("PAPT008_Mk_17"), c.torpedoes("PAUT901_D10_TORP_STOCK").get(0).ammo());
    }

    @Test
    void tianjinHullAndSecondaryAnchors() {
        Ship ship = ship("PZSC719_Tianjin");
        Components c = ComponentsFactory.build(ship);
        Components.Hull h = c.hull("PZUH819_HULL_TIANJIN");
        assertNotNull(h);
        assertEquals(50500.0, h.health(), 1e-9);
        assertEquals(33.5, h.maxSpeed(), 1e-9);
        assertEquals(920.0, h.turningRadius(), 1e-9);
        assertEquals(17.5, h.rudderTime(), 1e-9);
        assertEquals(69, h.armor().size());
        // floodNodes[0][0]=0.27 → (0.333-0.27)/0.333 = 0.189189...
        assertEquals((0.333 - 0.27) / 0.333, h.floodProb(), 1e-12);
        assertEquals(2.05, c.artillery("PZUA819_ART_TIANJIN").sigmaCount(), 1e-9);
        // atba 归副炮，按 hull 升级名索引；128mm 的 6 个硬点；不含鱼雷。
        Components.Secondaries s = c.secondaries("PZUH819_HULL_TIANJIN");
        assertNotNull(s);
        assertEquals(6950.0, s.maxDist(), 1e-9);
        assertEquals(6, s.guns().size());
        assertEquals("HP_ZGS_1", s.guns().get(0).hardpoint());
        assertTrue(c.torpedoes().isEmpty());
    }

    @Test
    void bogueHasNoArtilleryAndEngineDefaultName() {
        Ship ship = ship("PASA002_Bogue_1942");
        Components c = ComponentsFactory.build(ship);
        // 组件名不固定：引擎是 EngineDefault；engine 键仍是升级项 key。
        assertEquals("EngineDefault", ship.upgradeInfo().slot("engine").options().get(0).componentNames("engine").get(0));
        assertNotNull(c.engine("PAUE421_CV5_ENG_STOCK"));
        // 航母无 artillery/torpedoes/fireControl 槽；hull 有 A/B 两个选项 → 两套 Hull + 两套 Secondaries。
        assertTrue(c.artillery().isEmpty());
        assertTrue(c.torpedoes().isEmpty());
        assertTrue(c.fireControls().isEmpty());
        assertEquals(java.util.Set.of("PAUH431_Bogue_1942", "PAUH432_Bogue_1943"), c.hulls().keySet());
        assertEquals(java.util.Set.of("PAUH431_Bogue_1942", "PAUH432_Bogue_1943"), c.secondaries().keySet());
        assertEquals(34900.0, c.hull("PAUH431_Bogue_1942").health(), 1e-9);
        assertEquals(36500.0, c.hull("PAUH432_Bogue_1943").health(), 1e-9);
        var sec = c.secondaries("PAUH431_Bogue_1942");
        assertNotNull(sec);
        assertEquals(java.util.List.of("HP_AGS_1", "HP_AGS_2"),
                sec.guns().stream().map(Components.SecondaryGun::hardpoint).toList());
        // 按 hardpoint 字典序（Rust pickled::Dict 遍历顺序）：127mm 两个同 stats → 会合成一个 mount。
        assertTrue(sec.guns().get(0).gun().sameGunStats(sec.guns().get(1).gun()));
    }

    @Test
    void bHullOptionAndNagatoHullSwitch() {
        Ship ship = ship("PJSB010_Nagato_1944");
        Components c = ComponentsFactory.build(ship);
        assertEquals(2, c.hulls().size());
        assertEquals(49000.0, c.hull("PJUH611_Nagato_1941").health(), 1e-9);
        assertEquals(65000.0, c.hull("PJUH612_Nagato_1944").health(), 1e-9);
        assertEquals(19.8, c.hull("PJUH611_Nagato_1941").rudderTime(), 1e-9);
        assertEquals(17.88, c.hull("PJUH612_Nagato_1944").rudderTime(), 1e-9);
        assertEquals(java.util.Set.of("PJUH611_Nagato_1941", "PJUH612_Nagato_1944"), c.secondaries().keySet());
    }

    @Test
    void submarineUnderwaterBatteryAndDepthCoefs() {
        Ship ship = ship("PASS210_Balao");
        Components c = ComponentsFactory.build(ship);
        Components.Hull h = c.hull("PAUH900_S10_HULL_STOCK");
        assertNotNull(h);
        assertEquals(240.0, h.batteryCapacity(), 1e-9);
        assertEquals(1.2, h.batteryRegenRate(), 1e-9);
        assertEquals(26.07, h.buoyancyRudderTime(), 1e-9);
        assertEquals(3.3, h.maxBuoyancySpeed(), 1e-9);
        assertEquals(2.17, h.visibilityFactorByPeriscope(), 1e-9);
        assertEquals(3, h.depthSpeedCoefs().size());
        // depthSpeedCoefs 按 BuoyancyState 枚举序（SURFACE 在前）；每项是该深度状态的航速倍率。
        assertEquals(Components.BuoyancyState.SURFACE, h.depthSpeedCoefs().get(0).state());
        assertTrue(h.depthSpeedCoefs().stream().anyMatch(d -> d.state() == Components.BuoyancyState.PERISCOPE));
        assertTrue(h.depthSpeedCoefs().stream().anyMatch(d -> d.state() == Components.BuoyancyState.DEEP_WATER_INVUL));
        // 10 具发射管 × 1 管；两条鱼雷（普通+磁雷）。
        assertEquals(10, c.torpedoes("PAUT900_S10_TORP_STOCK").size());
        assertEquals(2, c.torpedoes("PAUT900_S10_TORP_STOCK").get(0).ammo().size());
    }

    @Test
    void hardpointPredicates() {
        assertTrue(ComponentsFactory.isMainGunHardpoint("HP_AGM_1"));
        assertTrue(ComponentsFactory.isMainGunHardpoint("HP_JGM_12"));
        assertTrue(ComponentsFactory.isSecondaryGunHardpoint("HP_BGS_2"));
        assertTrue(ComponentsFactory.isTorpedoHardpoint("HP_GGT_3"));
        assertFalse(ComponentsFactory.isMainGunHardpoint("HP_AGS_1"));
        assertFalse(ComponentsFactory.isMainGunHardpoint("HP_AGM1"));
        assertFalse(ComponentsFactory.isMainGunHardpoint("AGM_1"));
    }
}