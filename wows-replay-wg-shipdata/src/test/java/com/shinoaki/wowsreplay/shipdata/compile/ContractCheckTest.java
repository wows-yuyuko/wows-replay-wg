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
                viewOf(row("Health", "int", 100)), null, null, null, null, null, null);
    }

    private static ShipVo withName(ShipVo v, String name) {
        return new ShipVo(v.schema(), v.id(), v.index(), name, v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                v.stats(), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector(),
                v.variants(), v.ammo());
    }

    private static ShipVo withView(ShipVo v, View view) {
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                v.stats(), view, v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector(),
                v.variants(), v.ammo());
    }

    private static ShipVo withRows(ShipVo v, List<ShipVo.StatRow> rows) {
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), v.modules(),
                new ShipVo.Stats(new ShipVo.Stock(rows, List.of())), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector(),
                v.variants(), v.ammo());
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
                v.stats(), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), ps, v.variants(), v.ammo());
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
                new ShipVo.Stats(new ShipVo.Stock(List.of(), List.of(d, d))), valid().view(), valid().extras(), null, null, null, null, null);
        assertThrows(ContractCheck.Violation.class, () -> ContractCheck.checkShip(v));
    }

    // ── variants / ammo ─────────────────────────────────────────────────

    /** 一艘船：船体 H、主炮 {@code gun}、打 {@code shell}；研发链最末项由 top 指定。 */
    private static ShipVo withVariants(String hullTop, String gun, String shell, Double sigma,
                                       java.util.Map<String, ShipVo.Ammo> ammo) {
        ShipVo v = valid();
        var hull = new ShipVo.HullVariant("H", new ShipVo.Durability(100.0, null), List.of(), null, null, null, null,
                null, null, null, List.of(), List.of(), null, null, List.of());
        var card = new ShipVo.Artillery(30.0, 60.0, 200.0, 100.0, 20.0, null, List.of(), sigma, null,
                List.of(new ShipVo.GunGroup(3, 3, 460.0, 30.0, 3.0, 60.0, 45.0, List.of(shell))));
        var variants = new ShipVo.Variants(List.of(hull),
                List.of(new ShipVo.ArtilleryVariant(gun, "F", List.of("H"), card, List.of())), List.of());
        var modules = new ShipVo.Modules(List.of(slot("hull", hullTop, "H"), slot("artillery", "G", "G"),
                slot("fireControl", "F", "F")));
        return new ShipVo(v.schema(), v.id(), v.index(), v.name(), v.tier(), v.group(), v.type(), v.species(),
                v.nation(), v.isPaperShip(), v.cost(), v.nextShips(), v.blueprint(), modules,
                v.stats(), v.view(), v.extras(), v.aircraft(), v.specialAbilities(), v.prioritySector(),
                variants, ammo);
    }

    private static ShipVo.Slot slot(String name, String top, String key) {
        return new ShipVo.Slot(name, key, top, List.of(new ShipVo.Option(key, "IDS_" + key, null)));
    }

    private static java.util.Map<String, ShipVo.Ammo> ammo(String name) {
        return java.util.Map.of(name, new ShipVo.Ammo("IDS_" + name, "Artillery", "AP", 1.0, null, 460.0, 780.0, null,
                1460.0, 0.29, 2574.0, null, 0.033, 77.0, 45.0, 60.0, true, 6.0, null, null, null, null, null, null,
                null, null, null));
    }

    @Test
    void variantsMustResolve() {
        assertDoesNotThrow(() -> ContractCheck.checkShip(withVariants("H", "G", "S", 2.1, ammo("S"))));
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withVariants("X", "G", "S", 2.1, ammo("S"))), "top 不在选项里");
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withVariants("H", "G2", "S", 2.1, ammo("S"))), "型号不在 modules 里");
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withVariants("H", "G", "S", 2.1, ammo("T"))), "弹药查不到");
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withVariants("H", "G", "S", 2.1, null)), "没有 ammo 表");
        assertThrows(ContractCheck.Violation.class,
                () -> ContractCheck.checkShip(withVariants("H", "G", "S", Double.NaN, ammo("S"))), "NaN");
    }
}
