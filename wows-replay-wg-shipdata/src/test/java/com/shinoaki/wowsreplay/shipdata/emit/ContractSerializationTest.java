package com.shinoaki.wowsreplay.shipdata.emit;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.ttx.TtxStat;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P0 契约自检：字段名、缺省省略、枚举完整性（05 文档 §3/§5）。 */
class ContractSerializationTest {

    @Test
    void shipVoFieldNamesAndNullOmission() {
        var ship = new ShipVo(ShipVo.SCHEMA, 3540956368L, "PZSC719", "IDS_PZSC719", 9, "special",
                "Cruiser", "Cruiser", "Pan_Asia", false,
                new Cost(0L, 0L, 0L),
                List.of(new ShipVo.NextShip("IDS_PZSC720", "PZSC720", new Cost(1000L, null, 0L))),
                new ShipVo.Blueprint(
                        new ShipVo.Durability(41500.0, 0.12),
                        null, null, null, null,
                        new ShipVo.Artillery(12.5, 17.8, 132.0, 66.0, 20.0,
                                new ShipVo.MainGun(310.0, 9, 3, 6.0, 30.0),
                                List.of(new ShipVo.Shell("PAHE_PZSC719", "HE", 5400.0, 310.0, 840.0,
                                        null, 0.31, null, 90, null)), 2.05, null, null),
                        null, null, null, null, null),
                new ShipVo.Modules(List.of(new ShipVo.Slot("hull", "PZUH819_HULL_TIANJIN", "PZUH819_HULL_TIANJIN",
                        List.of(new ShipVo.Option("PZUH819_HULL_TIANJIN", "IDS_PZUH819_HULL_TIANJIN",
                                new Cost(0L, null, 0L)))))),
                new ShipVo.Stats(new ShipVo.Stock(
                        List.of(new ShipVo.StatRow(TtxStat.Health.name(), null, 41500)),
                        List.of(new ShipVo.DerivedRow(DerivedStat.MainBatterySalvoDamage.name(), "HE", 48600,
                                "hp", null)))),
                new View(List.of(new View.Section("artillery", List.of(new View.Block("main",
                        "datatools.ship.blocks.mainGuns", List.of(new View.Row("artillery.reload",
                        "datatools.ship.labels.reload", null, 12.5, "sec2", "s", false))))))),
                null, null, null, null, null, null);

        String json = JsonMapper.toJson(ship);

        assertTrue(json.contains("\"isPaperShip\":false"), json);
        assertFalse(json.contains("\"paperShip\""), json);
        assertFalse(json.contains("underwaterMobility"), "null 字段应省略");
        assertFalse(json.contains("secondaries"), "null 字段应省略");
        assertTrue(json.contains("\"cost\":{\"xp\":0,\"cr\":0}"), "模块选项省略 null 的 gold");
        assertTrue(json.contains("\"requires\":{\"xp\":1000,\"cr\":0}"));
        assertFalse(json.contains("\"labelArgs\""), "null 的 labelArgs 应省略");
        assertEquals(1, json.split("\"schema\":1", -1).length - 1);
    }

    @Test
    void manifestOptionalFieldsOmitted() {
        var manifest = new Manifest(Manifest.SCHEMA, "15.10.0", "2026-12-21T02:00:00Z",
                new Manifest.Source("GameParams.data", 17424739L, "sha", "2026-12-19T12:00:00Z", 2),
                new Manifest.Counts(24496, 1246, 1246, 8, 0),
                new Manifest.Meta("meta/ships-index.json", null, null, null, null, null, null, null),
                List.of(), null, null, null);

        String json = JsonMapper.toJson(manifest);
        assertTrue(json.contains("\"shipsIndex\":\"meta/ships-index.json\""));
        assertFalse(json.contains("\"equipment\""), "未产出的 meta 表省略");
        assertFalse(json.contains("\"partial\""));
        assertFalse(json.contains("\"report\""));
    }

    @Test
    void modifierMetaWrappedWithSchema() {
        Map<String, ModifierMetaTable.Meta> map = new LinkedHashMap<>();
        map.put("GMMaxDistCoeff", new ModifierMetaTable.Meta("mul", 1.0, "coef", 2, true, null));
        String json = JsonMapper.toJson(new ModifierMetaTable(ModifierMetaTable.SCHEMA, map));
        assertEquals("{\"schema\":1,\"modifiers\":{\"GMMaxDistCoeff\":"
                + "{\"op\":\"mul\",\"base\":1.0,\"measure\":\"coef\",\"digits\":2,\"positive\":true}}}", json);
    }

    @Test
    void statEnumsMatchReference() {
        assertEquals(81, TtxStat.values().length);
        assertEquals("Health", TtxStat.values()[0].name());
        assertEquals("PeriscopeDepthDetection", TtxStat.values()[80].name());
        assertEquals(51, DerivedStat.values().length);
        assertEquals("MainBatteryBarrels", DerivedStat.values()[0].name());
        assertEquals("AaRating", DerivedStat.values()[50].name());
    }
}
