package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.Cost;
import com.shinoaki.wowsreplay.shipdata.emit.TechTreeTable;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** P3：TechTree（15.10 全量 1246 Ship → (nation, species) 分组 + cost + next）。 */
class TechTreeTest {

    static final Path SAMPLE =
            Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    static GameParamsIndex index;
    static TechTreeTable table;
    static List<String> warnings;
    static List<TechTreeTable.Ship> allShips;
    static Map<Long, TechTreeTable.Ship> byId;
    static Map<String, TechTreeTable.Ship> byIndex;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
        warnings = new ArrayList<>();
        table = TechTree.build(index, warnings);
        allShips = table.nations().stream().flatMap(n -> n.ships().stream()).toList();
        byId = new HashMap<>();
        byIndex = new HashMap<>();
        for (TechTreeTable.Ship ship : allShips) {
            byId.put(ship.id(), ship);
            byIndex.put(ship.index(), ship);
        }
    }

    static TechTreeTable.Nation group(String nation, String species) {
        return table.nations().stream()
                .filter(n -> Objects.equals(n.nation(), nation) && Objects.equals(n.species(), species))
                .findFirst().orElse(null);
    }

    @Test
    void buildsAll1246ShipsGroupedByNationAndSpecies() {
        assertEquals(TechTreeTable.SCHEMA, table.schema());
        assertEquals(1246, allShips.size());
        assertEquals(66, table.nations().size());
        assertEquals(1246, byId.size());
        assertEquals(1246, byIndex.size());

        // 不筛：index.all() 的 1246 艘 Ship 全部在表里（含 Events / disabled 等 group）。
        Set<Long> indexShipIds = new HashSet<>();
        for (var p : index.all()) {
            if (p.type() == ParamType.SHIP) indexShipIds.add(p.id());
        }
        assertEquals(1246, indexShipIds.size());
        assertEquals(indexShipIds, byId.keySet());

        var nations = table.nations().stream().map(TechTreeTable.Nation::nation).distinct().toList();
        assertEquals(List.of("Commonwealth", "Europe", "Events", "France", "Germany", "Italy", "Japan",
                "Netherlands", "Pan_America", "Pan_Asia", "Russia", "Spain", "USA", "United_Kingdom"), nations);
        assertEquals(14, nations.size());

        // 组 = (nation, species)，按 (nation, species) 升序；同组同 nation/species；不空。
        var groupKeys = table.nations().stream().map(n -> n.nation() + "|" + n.species()).toList();
        assertEquals(groupKeys.stream().sorted().toList(), groupKeys);
        assertEquals(66, new HashSet<>(groupKeys).size());
        for (TechTreeTable.Nation nation : table.nations()) {
            assertFalse(nation.ships().isEmpty(), nation.nation() + "|" + nation.species());
            for (TechTreeTable.Ship ship : nation.ships()) {
                assertEquals(nation.nation(), ship.nation());
                assertEquals(nation.species(), ship.species());
                assertFalse(ship.index().isBlank());
                assertEquals(IdsKeys.ship(ship.index()), ship.name());
                assertTrue(ship.name().startsWith("@IDS_"), ship.name());
                assertTrue(ship.tier() >= 1 && ship.tier() <= 11, ship.tier() + " " + ship.index());
                assertNotNull(ship.group(), ship.index());
            }
        }

        // 组内 ships 按 (tier, id) 严格升序（科技树等级顺序）。
        for (TechTreeTable.Nation nation : table.nations()) {
            List<TechTreeTable.Ship> ships = nation.ships();
            for (int i = 1; i < ships.size(); i++) {
                TechTreeTable.Ship a = ships.get(i - 1), b = ships.get(i);
                assertTrue(a.tier() < b.tier() || (a.tier() == b.tier() && a.id() < b.id()),
                        nation.nation() + "|" + nation.species() + " " + a.index() + " -> " + b.index());
            }
        }

        // 15.10 实测分组规模（全部收，不筛 Events）。
        assertEquals(60, group("USA", "Battleship").ships().size());
        assertEquals(57, group("USA", "Cruiser").ships().size());
        assertEquals(35, group("USA", "Destroyer").ships().size());
        assertEquals(28, group("USA", "AirCarrier").ships().size());
        assertEquals(9, group("USA", "Submarine").ships().size());
        assertEquals(4, group("USA", "Auxiliary").ships().size());
        assertEquals(193, group("USA", "Battleship").ships().size()
                + group("USA", "Cruiser").ships().size() + group("USA", "Destroyer").ships().size()
                + group("USA", "AirCarrier").ships().size() + group("USA", "Submarine").ships().size()
                + group("USA", "Auxiliary").ships().size());
        assertEquals(127, group("Events", "AirCarrier").ships().size()
                + group("Events", "Auxiliary").ships().size() + group("Events", "Battleship").ships().size()
                + group("Events", "Cruiser").ships().size() + group("Events", "Destroyer").ships().size()
                + group("Events", "Submarine").ships().size());
        assertNotNull(group("USA", "Battleship"));
        assertNull(group("USA", "NoSuchSpecies"));
        for (String species : List.of("AirCarrier", "Auxiliary", "Battleship", "Cruiser", "Destroyer", "Submarine")) {
            assertNotNull(group("USA", species), "USA " + species);
        }
    }

    @Test
    void montanaSampleHasExpectedFieldsCostAndNext() {
        TechTreeTable.Ship montana = byIndex.get("PASB017");
        assertNotNull(montana);
        assertEquals(4277090288L, montana.id());
        assertEquals("PASB017", montana.index());
        assertEquals("@IDS_PASB017", montana.name());
        assertEquals(10, montana.tier());
        assertEquals("upgradeable", montana.group());
        assertEquals("Battleship", montana.species());
        assertEquals("USA", montana.nation());
        assertEquals(new Cost(247000L, 0L, 20800000L), montana.cost());
        assertEquals(List.of(4178524144L), montana.next());
        assertTrue(group("USA", "Battleship").ships().contains(montana));
        assertSame(montana, byId.get(4277090288L));

        TechTreeTable.Ship maine = byId.get(4178524144L);
        assertNotNull(maine);
        assertEquals("PASB111", maine.index());
        assertEquals("@IDS_PASB111", maine.name());
        assertEquals(11, maine.tier());
        assertEquals("superShip", maine.group());
        assertEquals("Battleship", maine.species());
        assertEquals("USA", maine.nation());
        assertEquals(List.of(), maine.next());
        assertTrue(group("USA", "Battleship").ships().contains(maine));
    }

    @Test
    void multiNextIsResolvedSortedAndMissingReferenceIsWarnedNotFatal() {
        // Minsk 的 nextShips = [PRSD208_Pr_30, PRSD308_Pr_48] → id 升序 [3971888592, 4076746192]。
        TechTreeTable.Ship minsk = byIndex.get("PRSD207");
        assertNotNull(minsk);
        assertEquals(4077794768L, minsk.id());
        assertEquals(List.of(3971888592L, 4076746192L), minsk.next());
        assertEquals("PRSD308", byId.get(3971888592L).index());
        assertEquals("PRSD208", byId.get(4076746192L).index());
        assertEquals(7, minsk.tier());
        assertEquals("Russia", minsk.nation());
        assertEquals("Destroyer", minsk.species());

        // 15.10 唯一缺失的 next 引用：PRSD108_Pr_20i_Tashkent → PRSD309_Pr_48（index/byName 都没有）。
        assertEquals(1, warnings.size(), "warnings: " + warnings);
        String warning = warnings.getFirst();
        assertTrue(warning.contains("PRSD309_Pr_48"), warning);
        assertTrue(warning.contains("PRSD108_Pr_20i_Tashkent"), warning);
        assertTrue(warning.startsWith("techTree:"), warning);
        TechTreeTable.Ship tashkent = byIndex.get("PRSD108");
        assertNotNull(tashkent);
        assertEquals(4181603792L, tashkent.id());
        assertEquals(8, tashkent.tier());
        assertEquals(List.of(), tashkent.next());
        assertNull(index.byName("PRSD309_Pr_48"));
        assertNull(index.byIndex("PRSD309"));

        // 441 个 nextShips 名 → 440 个可解析 id；393 艘曾有 next 名 → 392 艘解析后 next 非空。
        assertEquals(440, allShips.stream().mapToInt(s -> s.next().size()).sum());
        assertEquals(392, allShips.stream().filter(s -> !s.next().isEmpty()).count());

        // next 引用完整：每个 id 都在本表；去重、无自引用。
        for (TechTreeTable.Ship ship : allShips) {
            assertEquals(ship.next().size(), new HashSet<>(ship.next()).size(), ship.index());
            for (long nextId : ship.next()) {
                assertNotNull(byId.get(nextId), ship.index() + " -> " + nextId);
                assertFalse(nextId == ship.id(), "self next: " + ship.index());
            }
        }
    }

    @Test
    void allShipsHaveCompleteCostsIn1510() {
        for (TechTreeTable.Ship ship : allShips) {
            Cost cost = ship.cost();
            assertNotNull(cost, ship.index());
            assertNotNull(cost.xp(), ship.index() + " xp");
            assertNotNull(cost.gold(), ship.index() + " gold");
            assertNotNull(cost.cr(), ship.index() + " cr");
            assertTrue(cost.xp() >= 0 && cost.gold() >= 0 && cost.cr() >= 0, ship.index());
        }
        // 金币船有 costGold；t10 研发船 gold=0。
        assertEquals(247000L, byIndex.get("PASB017").cost().xp());
        assertEquals(0L, byIndex.get("PASB017").cost().gold());
        assertEquals(20800000L, byIndex.get("PASB017").cost().cr());
        TechTreeTable.Ship seal = byIndex.get("PRSC999");
        assertNotNull(seal);
        assertEquals(0L, seal.cost().xp());
        assertTrue(seal.cost().gold() > 0, "PRSC999_Seal costGold=" + seal.cost().gold());
        assertEquals(0L, seal.cost().cr());
    }

    @Test
    void repeatedBuildIsDeterministicAndCollectsSameWarnings() {
        var warnings2 = new ArrayList<String>();
        TechTreeTable again = TechTree.build(index, warnings2);
        assertEquals(table, again);
        assertEquals(warnings, warnings2);
        assertEquals(1, warnings2.size());
        assertEquals(JsonMapper.toJson(table), JsonMapper.toJson(again));
        assertEquals(table, TechTree.build(index), "build(index) overload without warnings");

        // 序列化形状（05 §5.6）：nations[].ships[] 的 cost/next/name 等。
        JsonNode root = JsonMapper.readTree(JsonMapper.toJson(table));
        assertEquals(1, root.get("schema").asInt());
        assertEquals(66, root.get("nations").size());
        JsonNode usaBb = null;
        for (JsonNode n : root.get("nations")) {
            if ("USA".equals(n.get("nation").asText()) && "Battleship".equals(n.get("species").asText())) {
                usaBb = n;
                break;
            }
        }
        assertNotNull(usaBb);
        assertEquals(60, usaBb.get("ships").size());
        JsonNode montana = null;
        for (JsonNode s : usaBb.get("ships")) {
            if (s.get("id").asLong() == 4277090288L) montana = s;
        }
        assertNotNull(montana);
        assertEquals("PASB017", montana.get("index").asText());
        assertEquals("@IDS_PASB017", montana.get("name").asText());
        assertEquals(10, montana.get("tier").asInt());
        assertEquals(247000L, montana.get("cost").get("xp").asLong());
        assertEquals(0L, montana.get("cost").get("gold").asLong());
        assertEquals(20800000L, montana.get("cost").get("cr").asLong());
        assertEquals(4178524144L, montana.get("next").get(0).asLong());
        assertFalse(JsonMapper.toJson(table).contains("null"), "no null values serialized");
    }

    @Test
    void emptyIndexYieldsEmptyTableAndNullIndexIsRejected() throws Exception {
        var emptyIndex = GameParamsIndex.build(new LinkedHashMap<>(), new ArrayList<>());
        var w = new ArrayList<String>();
        TechTreeTable empty = TechTree.build(emptyIndex, w);
        assertEquals(TechTreeTable.SCHEMA, empty.schema());
        assertTrue(empty.nations().isEmpty());
        assertTrue(w.isEmpty());
        assertThrows(NullPointerException.class, () -> TechTree.build(null));
    }
}
