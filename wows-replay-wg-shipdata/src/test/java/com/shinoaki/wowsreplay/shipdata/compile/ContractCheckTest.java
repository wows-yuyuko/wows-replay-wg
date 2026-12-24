package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.emit.Cost;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.emit.View;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 05 §7 契约自检负面用例（P4）：坏文本 / 坏 format / NaN / 重复 key → Violation。 */
class ContractCheckTest {

    private static View.Row row(String key, String format, Object value) {
        return new View.Row(key, "datatools.ship.labels.health", null, value, format, "hp", true);
    }

    private static View viewOf(View.Row... rows) {
        return new View(List.of(new View.Section("durability", List.of(
                new View.Block("main", "datatools.ship.blocks.durability", List.of(rows))))));
    }

    private static ShipVo valid() {
        return new ShipVo(ShipVo.SCHEMA, 1L, "TEST", "IDS_TEST", 5, "research", "Cruiser", "Cruiser",
                "USA", false, new Cost(0L, null, 0L), List.of(), null, null,
                new ShipVo.Stats(new ShipVo.Stock(List.of(new ShipVo.StatRow("Health", null, 100)),
                        List.of())),
                viewOf(row("Health", "int", 100)), null, null, null, null);
    }

    private static ShipVo withName(ShipVo v, String name) {
        return new ShipVo(v.schema(), v.id(), v.index(), name, v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                v.stats(), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector());
    }

    private static ShipVo withView(ShipVo v, View view) {
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                v.stats(), view, v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector());
    }

    private static ShipVo withRows(ShipVo v, List<ShipVo.StatRow> rows) {
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                new ShipVo.Stats(new ShipVo.Stock(rows, List.of())), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector());
    }

    @Test
    void validSamplePasses() {
        assertDoesNotThrow(() -> ContractCheck.checkShip(valid()));
    }

    @Test
    void nameIsRawIdsKeyAndAtPrefixIsRejected() {
        assertDoesNotThrow(() -> ContractCheck.checkShip(valid())); // "IDS_TEST"
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withName(valid(), "@IDS_TEST")));
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withName(valid(), " ")));
    }

    @Test
    void badViewFormatIsRejected() {
        var v = withView(valid(), viewOf(row("Health", "bogus", 100)));
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(v));
    }

    @Test
    void nanValueIsRejected() {
        var v = withRows(valid(), List.of(new ShipVo.StatRow("Health", null, Double.NaN)));
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(v));
    }

    @Test
    void duplicateViewRowKeyIsRejected() {
        var v = withView(valid(), viewOf(row("Health", "int", 100), row("Health", "int", 101)));
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(v));
    }

    private static ShipVo withPrioritySector(ShipVo v, ShipVo.PrioritySector ps) {
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                v.stats(), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), ps);
    }

    @Test
    void prioritySectorMustBeFiniteAndNonNegative() {
        var v = valid();
        assertDoesNotThrow(() -> ContractCheck.checkShip(
                withPrioritySector(v, new ShipVo.PrioritySector(0.035, 1.35, 10.0, 5.0))));
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(
                withPrioritySector(v, new ShipVo.PrioritySector(Double.NaN, 1.35, 10.0, 5.0))));
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(
                withPrioritySector(v, new ShipVo.PrioritySector(-1.0, 1.35, 10.0, 5.0))));
        assertDoesNotThrow(() -> ContractCheck.checkShip(
                withPrioritySector(v, new ShipVo.PrioritySector(0.035, 1.35, 10.0, null))), "cooldown 可空");
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(
                withPrioritySector(v, new ShipVo.PrioritySector(0.035, 1.35, 10.0, Double.NaN))));
    }

    @Test
    void duplicateDerivedKeyIsRejected() {
        var d = new ShipVo.DerivedRow("TorpedoTubes", null, 4, "count", null);
        var v = new ShipVo(valid().schema(), valid().id(), valid().index(), valid().name(), valid().tier(),
                valid().group(), valid().type(), valid().species(), valid().nation(), valid().isPaperShip(),
                valid().cost(), valid().nextShips(), valid().blueprint(), valid().modules(),
                new ShipVo.Stats(new ShipVo.Stock(List.of(), List.of(d, d))), valid().view(), valid().extras(), null, null, null);
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(v));
    }
}