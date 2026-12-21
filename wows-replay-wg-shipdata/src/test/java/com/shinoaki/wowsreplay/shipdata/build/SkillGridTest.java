package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.SkillGridTable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P3：SkillGrid（内置技能网格布局 + minBuild 选择 + species 映射 + 15.10 抽样）。 */
class SkillGridTest {

    static final List<String> SIX_SPECIES = List.of(
            "AirCarrier", "Auxiliary", "Battleship", "Cruiser", "Destroyer", "Submarine");

    @Test
    void resourceLoadsAllFiveLayoutsSortedByMinBuild() {
        try (var in = SkillGrid.class.getResourceAsStream(SkillGrid.RESOURCE)) {
            assertNotNull(in, "skill-grids.json resource missing");
            JsonNode root = JsonMapper.readTree(in.readAllBytes());
            assertTrue(root.isArray());
            assertEquals(5, root.size());
        } catch (IOException e) {
            throw new AssertionError(e);
        }

        var layouts = SkillGrid.layouts();
        assertEquals(5, layouts.size());
        assertEquals(List.of(3343484L, 3912232L, 4365481L, 6359964L, 12116141L),
                layouts.stream().map(SkillGrid.Layout::minBuild).toList());
        assertEquals(List.of("10.0.0", "10.4.0", "10.7.2", "0.11.9", "15.2.0"),
                layouts.stream().map(SkillGrid.Layout::version).toList());
        assertEquals("15.2.0", SkillGrid.latest().version());
        assertEquals(12116141L, SkillGrid.latest().minBuild());
        assertEquals(layouts.getLast(), SkillGrid.latest());
        assertSame(SkillGrid.latest().table(), SkillGrid.table());
        assertEquals(6, SkillGrid.SPECIES.size());
        assertEquals(SIX_SPECIES, SkillGrid.SPECIES);
    }

    @Test
    void sixSpeciesEachHaveFourRowsWithSixOrFiveColumns() {
        SkillGridTable table = SkillGrid.table();
        assertEquals(SkillGridTable.SCHEMA, table.schema());
        assertEquals(6, table.grids().size());
        assertEquals(SIX_SPECIES, new ArrayList<>(table.grids().keySet()));

        for (Map.Entry<String, SkillGridTable.Grid> e : table.grids().entrySet()) {
            String species = e.getKey();
            List<List<SkillGridTable.Cell>> rows = e.getValue().rows();
            int expectedColumns = "Submarine".equals(species) ? 5 : 6;
            assertEquals(4, rows.size(), species + " rows");
            var keys = new HashSet<String>();
            int total = 0;
            for (int r = 0; r < rows.size(); r++) {
                List<SkillGridTable.Cell> row = rows.get(r);
                assertEquals(expectedColumns, row.size(), species + " row " + r + " width");
                for (int c = 0; c < row.size(); c++) {
                    SkillGridTable.Cell cell = row.get(c);
                    assertNotNull(cell, species + " " + r + "/" + c);
                    assertNotNull(cell.key(), species + " " + r + "/" + c + " key");
                    assertFalse(cell.key().isBlank());
                    assertEquals(r, cell.tier(), species + " " + r + "/" + c + " tier");
                    assertEquals(c + 1, cell.column(), species + " " + r + "/" + c + " column");
                    assertTrue(Set.of("Attack", "Defence", "Support", "Acumen").contains(cell.group()),
                            species + " " + r + "/" + c + " group=" + cell.group());
                    assertTrue(keys.add(cell.key()), species + " duplicate skill key: " + cell.key());
                    total++;
                }
            }
            assertEquals(expectedColumns * 4, total, species);
            assertEquals("Submarine".equals(species) ? 20 : 24, total, species);
        }
        // 05 §5.4：潜艇 5 列，其余 6 列（15.2.0 实测：5 个 24 cell + 1 个 20 cell）。
        assertEquals(140, table.grids().values().stream().mapToInt(g -> g.rows().stream().mapToInt(List::size).sum()).sum());
    }

    @Test
    void sampledCellsMatchToolkit15_2_0Layout() {
        var grids = SkillGrid.table().grids();
        assertCell(grids.get("AirCarrier"), 0, 0, "PlanesForsageRenewal", "Attack");
        assertCell(grids.get("AirCarrier"), 0, 5, "PlanesConsumablesCallfightersRange", "Support");
        assertCell(grids.get("AirCarrier"), 3, 2, "AtbaUpgrade", "Attack");
        assertCell(grids.get("Cruiser"), 0, 0, "GmTurn", "Attack");
        assertCell(grids.get("Cruiser"), 3, 5, "AaDamageConstantBubbles", "Defence");
        // 同一 GmTurn 在 Battleship 是第 1 行（与 Cruiser 第 0 行不同）→ 不能做全局 skill→tier。
        assertCell(grids.get("Battleship"), 1, 0, "GmTurn", "Attack");
        assertCell(grids.get("Destroyer"), 2, 0, "GmReloadAaDamageConstant", "Attack");
        assertCell(grids.get("Auxiliary"), 3, 5, "AaDamageConstantBubbles", "Defence");
        assertCell(grids.get("Submarine"), 0, 4, "DetectionAlert", "Defence");
        assertCell(grids.get("Submarine"), 3, 4, "SubmarineSpeed", "Defence");
        // 非潜艇有 6 列，潜艇到第 5 列为止。
        assertEquals("PlanesConsumablesCallfightersRange", grids.get("AirCarrier").rows().get(0).get(5).key());
        assertEquals("DetectionAlert", grids.get("Submarine").rows().get(0).getLast().key());
    }

    /** row / columnIndex 都是 0-based；断言 cell 的 tier / column 字段与位置一致。 */
    private static void assertCell(SkillGridTable.Grid grid, int row, int columnIndex, String key, String group) {
        SkillGridTable.Cell cell = grid.rows().get(row).get(columnIndex);
        assertEquals(key, cell.key());
        assertEquals(row, cell.tier());
        assertEquals(columnIndex + 1, cell.column());
        assertEquals(group, cell.group());
    }

    @Test
    void minBuildSelectionUsesLatestApplicableLayout() {
        // 15.10 样本 build = 13533378（temp/wows-data/data-15.10.0.0.13533378）> 12116141 → 15.2.0。
        assertSame(SkillGrid.table(), SkillGrid.table(13533378L));
        assertSame(SkillGrid.latest().table(), SkillGrid.table(12116141L));

        assertEquals("0.11.9", SkillGrid.layoutFor(12116140L).version());
        assertEquals("0.11.9", SkillGrid.layoutFor(12000000L).version());
        assertEquals("0.11.9", SkillGrid.layoutFor(6359964L).version());
        assertEquals("10.7.2", SkillGrid.layoutFor(6359963L).version());
        assertEquals("10.7.2", SkillGrid.layoutFor(4365481L).version());
        assertEquals("10.4.0", SkillGrid.layoutFor(4365480L).version());
        assertEquals("10.0.0", SkillGrid.layoutFor(3343484L).version());
        assertNull(SkillGrid.layoutFor(3343483L));
        assertNull(SkillGrid.layoutFor(0L));

        SkillGridTable none = SkillGrid.table(0L);
        assertEquals(SkillGridTable.SCHEMA, none.schema());
        assertTrue(none.grids().isEmpty());

        // 10.0.0 的潜艇还是 4×6（24 cell）；10.7.2 起改成 4×5（20 cell）。
        var old = SkillGrid.table(3343484L);
        assertEquals(6, old.grids().get("Submarine").rows().get(0).size());
        assertEquals(24, old.grids().get("Submarine").rows().stream().mapToInt(List::size).sum());
        var newer = SkillGrid.table(4365481L);
        assertEquals(5, newer.grids().get("Submarine").rows().get(0).size());
        assertEquals(20, newer.grids().get("Submarine").rows().stream().mapToInt(List::size).sum());
        for (SkillGrid.Layout layout : SkillGrid.layouts()) {
            assertEquals(6, layout.table().grids().size(), layout.version());
        }
        // 10.0.0 → 15.2.0 不是逐格相同：0.11.9 → 15.2.0 有 1 个格位变化。
        assertFalse(SkillGrid.table(3343484L).equals(SkillGrid.table(6359964L)));
    }

    @Test
    void skillTiersArePerSpeciesBecauseGlobalSkillToTierConflicts() {
        var bySpecies = SkillGrid.skillTierBySpecies();
        assertEquals(SIX_SPECIES, new ArrayList<>(bySpecies.keySet()));
        assertEquals(24, bySpecies.get("AirCarrier").size());
        assertEquals(24, bySpecies.get("Cruiser").size());
        assertEquals(20, bySpecies.get("Submarine").size());

        assertEquals(0, bySpecies.get("AirCarrier").get("PlanesForsageRenewal"));
        assertEquals(0, bySpecies.get("Cruiser").get("GmTurn"));
        assertEquals(1, bySpecies.get("Battleship").get("GmTurn"));
        assertEquals(0, bySpecies.get("Destroyer").get("GmTurn"));
        assertEquals(1, bySpecies.get("Destroyer").get("Maneuverability"));
        assertFalse(bySpecies.get("AirCarrier").containsKey("GmTurn"));
        assertNull(bySpecies.get("AirCarrier").get("GmTurn"));
        assertEquals(0, SkillGrid.tierOf("Cruiser", "GmTurn"));
        assertEquals(1, SkillGrid.tierOf("Battleship", "GmTurn"));
        assertNull(SkillGrid.tierOf("Cruiser", "NoSuchSkill"));
        assertNull(SkillGrid.tierOf("NoSuchSpecies", "GmTurn"));
        assertSame(bySpecies, SkillGrid.skillTierBySpecies());
        assertSame(bySpecies.get("Cruiser"), SkillGrid.skillTierBySpecies("Cruiser"));
        assertEquals(Map.of(), SkillGrid.skillTierBySpecies("NoSuchSpecies"));
        assertEquals(Map.of(), SkillGrid.skillTierBySpecies(null));

        Set<String> union = new HashSet<>();
        bySpecies.values().forEach(m -> union.addAll(m.keySet()));
        assertEquals(82, union.size(), "distinct skill keys in 15.2.0 grids");

        // 同一 key 在不同舰种可以有不同 tier：统计冲突，锁住「不提供全局 skill→tier」的理由。
        var tiersBySkill = new HashMap<String, Set<Integer>>();
        var speciesBySkill = new HashMap<String, Set<String>>();
        for (var e : SkillGrid.table().grids().entrySet()) {
            for (var row : e.getValue().rows()) {
                for (SkillGridTable.Cell cell : row) {
                    tiersBySkill.computeIfAbsent(cell.key(), k -> new HashSet<>()).add(cell.tier());
                    speciesBySkill.computeIfAbsent(cell.key(), k -> new HashSet<>()).add(e.getKey());
                }
            }
        }
        assertEquals(26, speciesBySkill.values().stream().filter(s -> s.size() > 1).count());
        assertEquals(10, tiersBySkill.values().stream().filter(s -> s.size() > 1).count());
    }

    @Test
    void tableIsCachedStableImmutableAndSerializesAsContractShape() {
        assertSame(SkillGrid.table(), SkillGrid.table());
        assertEquals(SkillGrid.table(), SkillGrid.table());
        assertSame(SkillGrid.layouts(), SkillGrid.layouts());

        var grids = SkillGrid.table().grids();
        assertThrows(UnsupportedOperationException.class, () -> grids.put("X", null));
        assertThrows(UnsupportedOperationException.class, () -> grids.get("Cruiser").rows().get(0).clear());
        assertThrows(UnsupportedOperationException.class, () -> grids.get("Cruiser").rows().clear());

        String json = JsonMapper.toJson(SkillGrid.table());
        JsonNode tree = JsonMapper.readTree(json);
        assertEquals(1, tree.get("schema").asInt());
        assertEquals(6, tree.get("grids").size());
        JsonNode air = tree.get("grids").get("AirCarrier");
        assertEquals(4, air.get("rows").size());
        JsonNode first = air.get("rows").get(0).get(0);
        assertEquals("PlanesForsageRenewal", first.get("key").asText());
        assertEquals(0, first.get("tier").asInt());
        assertEquals(1, first.get("column").asInt());
        assertEquals("Attack", first.get("group").asText());
        assertFalse(json.contains("null"), "no null values in the serialized table");
    }
}
