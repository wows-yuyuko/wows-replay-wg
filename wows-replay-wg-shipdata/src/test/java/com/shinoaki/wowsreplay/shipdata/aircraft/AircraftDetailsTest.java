package com.shinoaki.wowsreplay.shipdata.aircraft;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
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

/** P5 收尾：机组 / 空袭 / 深弹明细（{@link AircraftDetails}）的手算锚点。 */
class AircraftDetailsTest {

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
    void bogueSquadronsAndOrdnance() {
        Ship ship = shipByIndex("PASA002"); // Bogue，航母
        ShipVo.Aircraft a = AircraftDetails.build(ship, index);
        assertNotNull(a);
        assertFalse(a.squadrons().isEmpty());
        // 4 个机队槽（fighter / diveBomber / torpedoBomber / skipBomber 中有的）→ 多个 upgrade
        assertTrue(a.squadrons().stream().anyMatch(s -> s.slot().equals("fighter") && s.stock()));

        ShipVo.Squadron f = a.squadrons().stream()
                .filter(s -> s.slot().equals("fighter") && s.stock()).findFirst().orElseThrow();
        assertEquals("PAUI401_CV5_F_STOCK", f.upgrade());
        assertEquals(1, f.planes().size());
        var p = f.planes().get(0);
        assertEquals("PAAF104_Langley_stock", p.name());
        assertEquals("fighter", p.role());
        assertEquals(6, p.squadronSize());
        assertEquals(3, p.attackFlightSize());
        assertEquals(4, p.attackCount());
        assertEquals(1, p.projectilesPerAttack());
        assertEquals(5.0, p.attackCooldown(), 1e-9);
        assertEquals(121.0, p.speedWithOrdnance(), 1e-9);
        assertEquals(-75.0, p.angleOfDive(), 1e-9);
        assertEquals(1, p.hangarRestore().planes());
        assertEquals(43.0, p.hangarRestore().time(), 1e-9);
        assertNotNull(p.ordnance());
        assertEquals("PAPR104_Langley_stock", p.ordnance().name());
        assertEquals("rocket", p.ordnance().kind());
        assertEquals("HE", p.ordnance().ammoType());
        assertEquals(0.07, p.ordnance().burnProb(), 1e-9);
        assertEquals(1900.0, p.ordnance().alphaDamage(), 1e-9);
        assertEquals(27.8, p.ordnance().hePenetration(), 1e-9);
        assertEquals(0.04, p.ordnance().bulletDiameter(), 1e-9);

        // 升级机队也存在（非 stock）
        assertTrue(a.squadrons().stream().anyMatch(s -> !s.stock() && s.slot().equals("fighter")));
    }

    @Test
    void tianjinAirStrikeAndGeorgiaDepthCharges() {
        // Tianjin：hull 的 airSupport → ammoList 一架 ASW 飞机 + chargesNum/reloadTime/maxDist/minDist
        Ship tianjin = shipByIndex("PZSC719");
        ShipVo.AirStrike st = AircraftDetails.build(tianjin, index).airStrikes().get(0);
        assertEquals(java.util.List.of("PZAD301_CN_ASW_T8"), st.planes());
        assertEquals(2, st.charges());
        assertEquals(30.0, st.reloadTime(), 1e-9);
        assertEquals(7000.0, st.maxDist(), 1e-9);
        assertEquals(500.0, st.minDist(), 1e-9);
        assertFalse(st.aircraft().isEmpty());
        assertEquals("PZAD301_CN_ASW_T8", st.aircraft().get(0).name());
        assertNotNull(st.aircraft().get(0).ordnance());

        // 深弹：PWSD907（Smaland）hull depthCharges → 2 launchers, numShots 5, maxPacks 2, reload 40
        Ship smaland = shipByIndex("PWSD907");
        ShipVo.DepthCharges dc = AircraftDetails.build(smaland, index).depthCharges();
        assertNotNull(dc);
        assertEquals(2, dc.maxPacks());
        assertEquals(40.0, dc.reloadTime(), 1e-9);
        assertEquals(5, dc.numShots());
        assertEquals(2, dc.launchers().size());
        assertEquals("HP_WGB_1", dc.launchers().get(0).hardpoint());
        assertEquals(1, dc.launchers().get(0).numBombs());
        assertEquals(java.util.List.of("PWPD013_mk6_mod3"), dc.launchers().get(0).ammo());
        assertTrue(dc.launchers().stream().anyMatch(l -> l.hardpoint().equals("HP_WGB_2")));

        // 无空袭 / 无深弹时对应字段为 null（Bogue：只有机队）
        ShipVo.Aircraft bogue = AircraftDetails.build(shipByIndex("PASA002"), index);
        assertTrue(bogue.airStrikes().isEmpty());
        assertNull(bogue.depthCharges());
    }
}
