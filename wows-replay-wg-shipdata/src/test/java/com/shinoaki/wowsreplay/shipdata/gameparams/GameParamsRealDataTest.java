package com.shinoaki.wowsreplay.shipdata.gameparams;

import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.model.ShipUpgradeInfo;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** P1 真实样本验收（15.10 GameParams.data；文件不存在则整类跳过）。 */
class GameParamsRealDataTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    static GameParamsPickleReader.Decoded decoded;
    static GameParamsIndex index;
    static List<String> warnings;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        decoded = GameParamsPickleReader.read(content.pickle());
        var base = GameParamsRoot.baseDict(decoded.value());
        warnings = new ArrayList<>();
        index = GameParamsIndex.build(base, warnings);
    }

    @Test
    void decodesWholeFileAndTypeDistribution() {
        assertEquals(2, decoded.protocol());
        assertTrue(decoded.maxMemoIndex() > 1_000_000);
        assertEquals(List.of("GameParams.GPData", "GameParams.TypeInfo"), decoded.globals());
        assertEquals(24496, index.size());
        assertTrue(warnings.isEmpty(), "warnings: " + warnings);

        var tc = index.typeCounts();
        assertEquals(1246, tc.get("Ship"));
        assertEquals(7437, tc.get("Unit"));
        assertEquals(3310, tc.get("Projectile"));
        assertEquals(2469, tc.get("Gun"));
        assertEquals(2381, tc.get("Exterior"));
        assertEquals(894, tc.get("Aircraft"));
        assertEquals(670, tc.get("Crew"));
        assertEquals(209, tc.get("Ability"));
        assertEquals(136, tc.get("Modernization"));
    }

    @Test
    void tianjinParamAndNoiseFilter() {
        Param p = index.byName("PZSC719_Tianjin");
        assertNotNull(p);
        assertEquals(3540956368L, p.id());
        assertEquals("PZSC719", p.index());
        assertEquals("PZSC719_Tianjin", p.name());
        assertEquals(ParamType.SHIP, p.type());
        assertEquals("Cruiser", p.species());
        assertEquals("Pan_Asia", p.nation());
        assertNotNull(index.byId(3540956368L));
        assertNotNull(index.byIndex("PZSC719"));
        assertFalse(p.fields().containsKey("Cameras"));
        assertFalse(p.fields().containsKey("DockCamera"));
        assertFalse(p.fields().containsKey("UnderwaterCamera"));
        assertTrue(p.fields().containsKey("ShipUpgradeInfo"));
        assertTrue(p.fields().containsKey("A_Hull"));
    }

    @Test
    void tianjinShipUpgradeInfoSlotsAndStock() {
        var fields = new Fields(new ArrayList<>());
        Ship ship = ShipMapper.toShip(index.byName("PZSC719_Tianjin"), index, fields);
        assertEquals(9, ship.tier());
        assertEquals("special", ship.group());
        assertEquals("Cruiser", ship.species());
        assertEquals("Pan_Asia", ship.nation());
        assertTrue(ship.isPaperShip());

        ShipUpgradeInfo info = ship.upgradeInfo();
        assertEquals(List.of("hull", "engine", "artillery", "fireControl"), info.slotNames());
        assertEquals("PZUH819_HULL_TIANJIN", info.slot("hull").baseline());
        assertEquals("PZUE819_ENG_TIANJIN", info.slot("engine").baseline());
        assertEquals("PZUA819_ART_TIANJIN", info.slot("artillery").baseline());
        assertEquals("PZUS819_SUO_TIANJIN", info.slot("fireControl").baseline());
        assertNull(info.slot("torpedoes"));
        assertEquals(0L, info.costXp());
        assertEquals(18000L, info.costGold());
        assertEquals(0L, info.costCr());

        var hullOpt = info.slot("hull").options().getFirst();
        assertEquals("PZUH819_HULL_TIANJIN", hullOpt.key());
        assertEquals(List.of("A_Hull"), hullOpt.componentNames("hull"));
        assertEquals(List.of("A_Artillery"), hullOpt.componentNames("artillery"));
        assertEquals(List.of("A_ATBA"), hullOpt.componentNames("atba"));

        // 组件解析
        assertNotNull(ship.component("A_Hull"));
        assertEquals(50500.0, (Double) ship.component("A_Hull").fields().get("health"), 1e-9);
        assertEquals(2.05, (Double) ship.component("A_Artillery").fields().get("sigmaCount"), 1e-9);
        assertEquals(1.0, (Double) ship.component("A_FireControl").fields().get("maxDistCoef"), 1e-9);
    }

    @Test
    void carrierHasNoArtilleryOrTorpedoOrFireControlSlot() {
        Ship ship = ShipMapper.toShip(index.byName("PASA002_Bogue_1942"), index, new Fields(new ArrayList<>()));
        ShipUpgradeInfo info = ship.upgradeInfo();
        assertEquals(List.of("hull", "engine"), info.slotNames());
        assertNull(info.slot("artillery"));
        assertNull(info.slot("torpedoes"));
        assertNull(info.slot("fireControl"));
        assertEquals("PAUH431_Bogue_1942", info.slot("hull").baseline());
    }

    @Test
    void multiHullOptionsOrderedAndAtbaFollowsHull() {
        Ship ship = ShipMapper.toShip(index.byName("PASA002_Bogue_1942"), index, new Fields(new ArrayList<>()));
        UpgradeSlot hull = ship.upgradeInfo().slot("hull");
        assertEquals(List.of("PAUH431_Bogue_1942", "PAUH432_Bogue_1943"), hull.optionKeys());

        var stock = hull.options().get(0);
        var upgraded = hull.options().get(1);
        assertEquals(List.of("A_Hull"), stock.componentNames("hull"));
        assertEquals(List.of("A_ATBA"), stock.componentNames("atba"));
        assertEquals(List.of("B_Hull"), upgraded.componentNames("hull"));
        assertEquals(List.of("B_ATBA"), upgraded.componentNames("atba"));
        assertEquals(stock, hull.baselineOption());
        assertNotNull(ship.component("A_Hull"));
        assertNotNull(ship.component("B_Hull"));
        assertNotNull(ship.component("B_ATBA"));
    }

    @Test
    void torpedoChainFollowsPrevEvenWhenNamesSayStock() {
        Ship ship = ShipMapper.toShip(index.byName("PASD013_Gearing_1945"), index, new Fields(new ArrayList<>()));
        UpgradeSlot torp = ship.upgradeInfo().slot("torpedoes");
        assertNotNull(torp);
        assertEquals("PAUT902_D10_NEW_STOCK", torp.baseline());
        assertEquals(List.of("PAUT902_D10_NEW_STOCK", "PAUT901_D10_TORP_STOCK"), torp.optionKeys());
        assertEquals(List.of("A_Torpedoes"), torp.options().get(0).componentNames("torpedoes"));
        assertEquals(List.of("B_Torpedoes"), torp.options().get(1).componentNames("torpedoes"));
        assertEquals("PAUH911_Gearing_1945", ship.upgradeInfo().slot("hull").baseline());
        assertTrue(ship.upgradeInfo().nextShips().contains("PASD111_Joshua_Humphreys"));
    }

    @Test
    void everyShipMapsWithoutException() {
        var fields = new Fields(new ArrayList<>());
        int ships = 0;
        for (Param p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship s = ShipMapper.toShip(p, index, fields);
            assertNotNull(s.upgradeInfo());
            ships++;
        }
        assertEquals(1246, ships);
        assertEquals(0, fields.warningsCount(), "ship map warnings: " + fields.firstWarnings(3));
        System.out.println("ship map warnings: " + fields.warningsCount() + " first: "
                + fields.firstWarnings(3));
    }
}