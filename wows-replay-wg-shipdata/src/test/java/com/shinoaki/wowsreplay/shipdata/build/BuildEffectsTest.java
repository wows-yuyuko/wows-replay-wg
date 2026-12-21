package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierValue;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P3 常驻 modifier 折叠（04 §5.4 / §6）：{@link Build} / {@link BuildEffects} / {@link EffectiveModifiers}。
 *
 * <p>真实数据锚点（15.10）：Gearing 主炮装填 3.0s / DPM_HE 216000 / 血量 19400；PCM013 GMShotDelay=0.88；
 * DefenseHp 的 healthPerLevel 按舰种（DD 350 / CA 450 / BB 0）等。缺样本时整类 skip。</p>
 */
class BuildEffectsTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    /** 8 船 golden（GoldenSamplesTest 同一集合）：stock 恒等回归。 */
    static final List<String> GOLDEN_SHIPS = List.of(
            "PASD013_Gearing_1945", "PZSC719_Tianjin", "PASA002_Bogue_1942", "PJSB010_Nagato_1944",
            "PGSC110_Hindenburg", "PASS210_Balao", "PASB210_Louisiana", "PJSB018_Yamato_1944");

    static GameParamsIndex index;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
    }

    static Ship ship(String name) {
        var warnings = new ArrayList<String>();
        Ship s = ShipMapper.toShip(index.byName(name), index, new Fields(warnings));
        assertTrue(warnings.isEmpty(), "ship map warnings for " + name + ": " + warnings);
        return s;
    }

    static Build build(Ship ship, List<String> modernizations, List<String> skills, List<String> signals) {
        return new Build(Selection.stock(ship), modernizations, skills, signals, List.of(), false, 100);
    }

    static BuildEffects resolve(Ship ship, Build build) {
        return BuildEffects.resolve(ship, build, index);
    }

    static DerivedRow derived(List<DerivedRow> rows, DerivedStat stat, String qualifier) {
        return rows.stream()
                .filter(r -> r.stat() == stat && Objects.equals(r.qualifier(), qualifier))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing derived row " + stat + "|" + qualifier));
    }

    /** bundle 行为 == identity：所有 catalog known 名的 coef=1.0 / bonus=0.0 / cap=null。 */
    static void assertIdentityBehaviour(ModifierBundle bundle, String label) {
        for (String name : ModifierCatalog.standard().names()) {
            assertEquals(1.0, bundle.coef(name), 0.0, label + " coef " + name);
            assertEquals(0.0, bundle.bonus(name), 0.0, label + " bonus " + name);
            assertNull(bundle.cap(name), label + " cap " + name);
        }
        assertEquals(1.0, bundle.coef("not-a-catalog-name"), 0.0, label);
        assertEquals(0.0, bundle.bonus("not-a-catalog-name"), 0.0, label);
        assertNull(bundle.cap("not-a-catalog-name"), label);
    }

    /** 两个 bundle 对全部 catalog 名的行为逐项相同（ModifierBundle 没有 equals，按行为比）。 */
    static void assertSameBundleValues(ModifierBundle expected, ModifierBundle actual, String label) {
        for (String name : ModifierCatalog.standard().names()) {
            assertEquals(expected.coef(name), actual.coef(name), 0.0, label + " coef " + name);
            assertEquals(expected.bonus(name), actual.bonus(name), 0.0, label + " bonus " + name);
            assertEquals(expected.cap(name), actual.cap(name), label + " cap " + name);
        }
    }

    // ------------------------------------------------------------------ normalization

    @Test
    void buildNormalizesNullsDuplicatesAndDefaults() {
        Selection emptySelection = new Selection(null, null, null, null, null);
        Build bare = new Build(null, null, null, null, null, true, null);
        assertEquals(emptySelection, bare.selection());
        assertEquals(List.of(), bare.modernizations());
        assertEquals(List.of(), bare.skills());
        assertEquals(List.of(), bare.signals());
        assertEquals(List.of(), bare.talents());
        assertTrue(bare.allTriggersMet());
        assertEquals(100, bare.healthPercent());

        Build normalized = new Build(emptySelection,
                Arrays.asList("PCM013_MainGun_Mod_III", "PCM008_FireControl_Mod_I", "PCM013_MainGun_Mod_III", " ", null),
                List.of("TriggerSpeed", "DefenseHp", "DefenseHp"),
                List.of("PCEF005_SM_SignalFlag"), null, false, 50);
        assertEquals(List.of("PCM008_FireControl_Mod_I", "PCM013_MainGun_Mod_III"), normalized.modernizations());
        assertEquals(List.of("DefenseHp", "TriggerSpeed"), normalized.skills());
        assertEquals(List.of("PCEF005_SM_SignalFlag"), normalized.signals());
        assertEquals(List.of(), normalized.talents());
        assertEquals(50, normalized.healthPercent());
        assertThrows(UnsupportedOperationException.class, () -> normalized.skills().add("X"));

        Ship gearing = ship("PASD013_Gearing_1945");
        Build stock = Build.stock(gearing);
        assertEquals(Selection.stock(gearing), stock.selection());
        assertEquals(List.of(), stock.modernizations());
        assertEquals(List.of(), stock.skills());
        assertEquals(List.of(), stock.signals());
        assertEquals(List.of(), stock.talents());
        assertFalse(stock.allTriggersMet());
        assertEquals(100, stock.healthPercent());
        assertEquals(stock, new Build(Selection.stock(gearing), List.of(), List.of(), List.of(), List.of(), false, 100));
        assertEquals(emptySelection, Build.stock(null).selection());

        // EffectiveModifiers / BuildEffects canonicalization: null → identity / empty / sorted immutable set.
        assertSame(ModifierBundle.identity(), new EffectiveModifiers(null).bundle());
        assertSame(ModifierBundle.identity(), EffectiveModifiers.identity().bundle());
        BuildEffects fx = new BuildEffects(null, null, true, new TreeSet<>(List.of("zeta", "alpha", "zeta")));
        assertEquals(EffectiveModifiers.identity(), fx.effective());
        assertEquals(List.of(), fx.activeConditions());
        assertTrue(fx.mergesFireZones());
        assertEquals(List.of("alpha", "zeta"), List.copyOf(fx.unknownModifiers()));
        assertThrows(UnsupportedOperationException.class, () -> fx.unknownModifiers().add("x"));
    }

    // ------------------------------------------------------------------ stock identity

    @Test
    void stockBundleIsIdentityAndStockStatsAreUnchangedForAllEightShips() {
        for (String name : GOLDEN_SHIPS) {
            Ship ship = ship(name);
            Build stock = Build.stock(ship);
            BuildEffects fx = resolve(ship, stock);

            assertNotNull(fx.effective(), name);
            assertSame(fx.effective().bundle(), fx.bundle(), name);
            assertTrue(fx.activeConditions().isEmpty(), name);
            assertFalse(fx.mergesFireZones(), name);
            assertTrue(fx.unknownModifiers().isEmpty(), name + " unknown=" + fx.unknownModifiers());
            assertIdentityBehaviour(fx.bundle(), name);

            ShipStats stockStats = Orchestrator.shipStats(ship, index);
            ShipStats viaBuild = Orchestrator.shipStats(ship, stock.selection(), fx.bundle(), ship.tier(), index);
            assertEquals(stockStats, viaBuild, name + ": Build.stock bundle changed the stock card");

            List<DerivedRow> stockDerived = Derived.core(ship, Selection.stock(ship), stockStats, ModifierBundle.identity());
            List<DerivedRow> buildDerived = Derived.core(ship, stock.selection(), viaBuild, fx.bundle());
            assertEquals(stockDerived, buildDerived, name + ": Build.stock bundle changed derived core");
        }
    }

    @Test
    void emptyBuildWithStockSelectionMatchesStock() {
        for (String name : GOLDEN_SHIPS) {
            Ship ship = ship(name);
            Build empty = new Build(Selection.stock(ship), List.of(), List.of(), List.of(), List.of(), false, 100);
            BuildEffects fx = resolve(ship, empty);
            assertIdentityBehaviour(fx.bundle(), name);
            assertTrue(fx.unknownModifiers().isEmpty(), name);
            assertEquals(Orchestrator.shipStats(ship, index),
                    Orchestrator.shipStats(ship, empty.selection(), fx.bundle(), ship.tier(), index), name);
        }
    }

    // ------------------------------------------------------------------ hand-calculated build anchors

    @Test
    void mainGunModIIIHalvesGearingReloadAndRaisesDpm() {
        Ship gearing = ship("PASD013_Gearing_1945");
        Build build = build(gearing, List.of("PCM013_MainGun_Mod_III"), List.of(), List.of());
        BuildEffects fx = resolve(gearing, build);
        ModifierBundle bundle = fx.bundle();

        // PCM013: GMShotDelay=0.88 (scalar), GMRotationSpeed=0.87 (speciesValues for all six, 15.10).
        assertEquals(0.88, bundle.coef("GMShotDelay"), 1e-12);
        assertEquals(0.87, bundle.coef("GMRotationSpeed"), 1e-12);
        assertTrue(fx.unknownModifiers().isEmpty(), "unknown=" + fx.unknownModifiers());
        // Only the contributed names are folded; every other name stays at identity.
        assertEquals(1.0, bundle.coef("GMMaxDist"), 0.0);
        assertEquals(0.0, bundle.bonus("healthPerLevel"), 0.0);
        assertNull(bundle.cap("GMMaxDistAbsoluteCap"));

        ShipStats stock = Orchestrator.shipStats(gearing, index);
        assertEquals(3.0, stock.artillery().reloadTime(), 1e-12);
        var stockRows = Derived.core(gearing, Selection.stock(gearing), stock, ModifierBundle.identity());
        assertEquals(216000.0, derived(stockRows, DerivedStat.MainBatteryDamagePerMinute, "HE").value(), 1e-9);

        ShipStats stats = Orchestrator.shipStats(gearing, build.selection(), bundle, gearing.tier(), index);
        // 3.0 s × 0.88 = 2.64 s; rotation speed 25.0 × 0.87 = 21.75 deg/s.
        assertEquals(2.64, stats.artillery().reloadTime(), 1e-12);
        assertEquals(25.0 * 0.87, stats.artillery().gun().rotationSpeed(), 1e-9);
        assertEquals(stock.durability(), stats.durability(), "GMShotDelay / GMRotationSpeed do not touch health");
        assertEquals(stock.mobility(), stats.mobility(), "GMShotDelay / GMRotationSpeed do not touch mobility");
        assertEquals(stock.artillery().range(), stats.artillery().range(), 0.0);

        List<DerivedRow> rows = Derived.core(gearing, build.selection(), stats, bundle);
        // DPM_HE = 10800 × 60 / 2.64 ≈ 245454.545; DPM_AP = 12600 × 60 / 2.64 ≈ 286363.636.
        assertEquals(245454.54545454544, derived(rows, DerivedStat.MainBatteryDamagePerMinute, "HE").value(), 1e-6);
        assertEquals(245454.5, derived(rows, DerivedStat.MainBatteryDamagePerMinute, "HE").value(), 0.05);
        assertEquals(12600.0 * 60.0 / 2.64, derived(rows, DerivedStat.MainBatteryDamagePerMinute, "AP").value(), 1e-6);
    }

    @Test
    void defenseHpUsesHealthPerLevelFromTheShipsSpeciesColumn() {
        // DefenseHp (15.10): healthPerLevel = {Cruiser=450, Destroyer=350, AirCarrier=0, Submarine=0,
        // Battleship=0, Auxiliary=0} — an ADD contribution picked by ship.species().
        Ship gearing = ship("PASD013_Gearing_1945");
        assertEquals("Destroyer", gearing.species());
        Build gb = build(gearing, List.of(), List.of("DefenseHp"), List.of());
        BuildEffects gf = resolve(gearing, gb);
        assertEquals(350.0, gf.bundle().bonus("healthPerLevel"), 0.0);
        assertEquals(1.0, gf.bundle().coef("healthPerLevel"), 0.0, "add goes to the bonus bucket only");
        assertNull(gf.bundle().cap("healthPerLevel"));
        assertTrue(gf.unknownModifiers().isEmpty());
        ShipStats gs = Orchestrator.shipStats(gearing, gb.selection(), gf.bundle(), gearing.tier(), index);
        // (19400 + 350 × 10) = 22900, already a multiple of 50.
        assertEquals(22900.0, gs.durability().health(), 1e-9);

        Ship hindenburg = ship("PGSC110_Hindenburg");
        assertEquals("Cruiser", hindenburg.species());
        Build hb = build(hindenburg, List.of(), List.of("DefenseHp"), List.of());
        BuildEffects hf = resolve(hindenburg, hb);
        assertEquals(450.0, hf.bundle().bonus("healthPerLevel"), 0.0);
        ShipStats hs = Orchestrator.shipStats(hindenburg, hb.selection(), hf.bundle(), hindenburg.tier(), index);
        // (51900 + 450 × 10) = 56400.
        assertEquals(56400.0, hs.durability().health(), 1e-9);

        // A species column with value 0 is a real contribution (0 added → health unchanged).
        Ship yamato = ship("PJSB018_Yamato_1944");
        assertEquals("Battleship", yamato.species());
        Build yb = build(yamato, List.of(), List.of("DefenseHp"), List.of());
        BuildEffects yf = resolve(yamato, yb);
        assertEquals(0.0, yf.bundle().bonus("healthPerLevel"), 0.0);
        ShipStats ys = Orchestrator.shipStats(yamato, yb.selection(), yf.bundle(), yamato.tier(), index);
        assertEquals(Orchestrator.shipStats(yamato, index).durability().health(), ys.durability().health(), 0.0);
    }

    // ------------------------------------------------------------------ pure fold semantics

    @Test
    void foldAppliesMulAddMinMaxStartingFromMetaBase() {
        ModifierCatalog catalog = ModifierCatalog.of(Map.of(
                "m", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null),
                "a", new ModifierMeta(ModifierOp.ADD, 0.0, null, null, null, null),
                "mn", new ModifierMeta(ModifierOp.MIN, 1000.0, null, null, null, null),
                "mx", new ModifierMeta(ModifierOp.MAX, 10.0, null, null, null, null)));
        Set<String> unknown = new TreeSet<>();
        ModifierBundle b = BuildEffects.fold(List.of(
                new ModifierValue("m", 1.1, null),
                new ModifierValue("m", 0.9, null),
                new ModifierValue("m", null, Map.of("Cruiser", 0.5)),
                new ModifierValue("a", 0.1, null),
                new ModifierValue("a", 0.05, null),
                new ModifierValue("mn", 500.0, null),
                new ModifierValue("mn", 300.0, null),
                new ModifierValue("mx", -5.0, null),
                new ModifierValue("mx", 3.0, null)), "Cruiser", catalog, unknown);
        assertEquals(1.1 * 0.9 * 0.5, b.coef("m"), 1e-15);
        assertEquals(0.1 + 0.05, b.bonus("a"), 1e-15);
        assertEquals(300.0, b.cap("mn"), 0.0);
        assertEquals(10.0, b.cap("mx"), 0.0, "MAX starts at meta.base=10, which beats 3 and -5");
        assertTrue(unknown.isEmpty());

        // One name folds into exactly one bucket (dictated by op).
        assertEquals(1.0, b.coef("a"), 0.0);
        assertEquals(0.0, b.bonus("m"), 0.0);
        assertNull(b.cap("m"));
        assertNull(b.cap("a"));

        // meta.base is the starting point for caps: a contribution above/below it is clamped by it.
        ModifierBundle clamped = BuildEffects.fold(List.of(
                new ModifierValue("mn", 5000.0, null),
                new ModifierValue("mx", -20.0, null)), "Cruiser", catalog, new TreeSet<>());
        assertEquals(1000.0, clamped.cap("mn"), 0.0);
        assertEquals(10.0, clamped.cap("mx"), 0.0);
    }

    @Test
    void foldWritesCapsOnlyForNamesWithARealContribution() {
        ModifierCatalog catalog = ModifierCatalog.of(Map.of(
                "mn", new ModifierMeta(ModifierOp.MIN, 1000.0, null, null, null, null),
                "mx", new ModifierMeta(ModifierOp.MAX, 10.0, null, null, null, null),
                "m", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null)));
        ModifierBundle b = BuildEffects.fold(List.of(new ModifierValue("m", 2.0, null)),
                "Cruiser", catalog, new TreeSet<>());
        assertEquals(2.0, b.coef("m"), 0.0);
        // No contribution → no cap entry (do NOT write the catalog base as a cap).
        assertNull(b.cap("mn"));
        assertNull(b.cap("mx"));
        assertEquals(1.0, b.coef("mn"), 0.0);
        assertEquals(0.0, b.bonus("mx"), 0.0);

        // A cap contribution only for this species: the missing-species case writes no cap at all.
        ModifierBundle missing = BuildEffects.fold(List.of(
                new ModifierValue("mn", null, Map.of("Cruiser", 500.0))), "Destroyer", catalog, new TreeSet<>());
        assertSame(ModifierBundle.identity(), missing);
        assertNull(missing.cap("mn"));

        assertSame(ModifierBundle.identity(),
                BuildEffects.fold(List.of(), "Cruiser", catalog, new TreeSet<>()));
    }

    @Test
    void foldSkipsMissingSpeciesColumnsNonFiniteValuesAndNullNames() {
        ModifierCatalog catalog = ModifierCatalog.of(Map.of(
                "x", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null)));
        Set<String> unknown = new TreeSet<>();
        List<ModifierValue> contributions = new ArrayList<>();
        contributions.add(null);
        contributions.add(new ModifierValue("x", null, Map.of("Cruiser", 0.5))); // no Destroyer column → skip
        contributions.add(new ModifierValue("x", null, null));                  // no value at all → skip
        contributions.add(new ModifierValue("x", Double.NaN, null));             // bad value → skip
        contributions.add(new ModifierValue("x", Double.POSITIVE_INFINITY, null));
        contributions.add(new ModifierValue(null, 0.5, null));                   // null name → skip
        contributions.add(new ModifierValue("   ", 0.5, null));                 // blank name → skip

        // Missing column must not be papered over with 1.0/0.0: the bundle stays identity.
        ModifierBundle forDestroyer = BuildEffects.fold(contributions, "Destroyer", catalog, unknown);
        assertSame(ModifierBundle.identity(), forDestroyer);
        assertTrue(unknown.isEmpty(), "skipped contributions are not unknown modifiers");
        assertNull(BuildEffects.speciesValue(contributions.get(1), "Destroyer"));
        assertEquals(0.5, BuildEffects.speciesValue(contributions.get(1), "Cruiser"), 0.0);

        // The same list applies the species column for Cruiser.
        ModifierBundle forCruiser = BuildEffects.fold(contributions, "Cruiser", catalog, unknown);
        assertEquals(0.5, forCruiser.coef("x"), 0.0);

        // species == null → only scalar values can be used (speciesValues never matched).
        assertEquals(0.5, BuildEffects.fold(List.of(new ModifierValue("x", 0.5, null)), null, catalog, unknown)
                .coef("x"), 0.0);
        assertSame(ModifierBundle.identity(), BuildEffects.fold(
                List.of(new ModifierValue("x", null, Map.of("Cruiser", 0.5))), null, catalog, unknown));
    }

    @Test
    void foldCollectsUnknownNamesAndDoesNotPutThemInTheBundle() {
        ModifierCatalog catalog = ModifierCatalog.of(Map.of(
                "m", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null)));
        Set<String> unknown = new TreeSet<>();
        ModifierBundle b = BuildEffects.fold(List.of(
                new ModifierValue("zeta", 2.0, null),
                new ModifierValue("m", 2.0, null),
                new ModifierValue("alpha", 3.0, null),
                new ModifierValue("zeta", 4.0, null)), "Cruiser", catalog, unknown);
        assertEquals(2.0, b.coef("m"), 0.0);
        // Unknown names are not folded into any bucket and are collected sorted + deduped.
        assertEquals(List.of("alpha", "zeta"), new ArrayList<>(unknown));
        assertEquals(1.0, b.coef("zeta"), 0.0);
        assertEquals(0.0, b.bonus("zeta"), 0.0);
        assertNull(b.cap("zeta"));
        assertEquals(1.0, b.coef("alpha"), 0.0);
        assertEquals(0.0, b.bonus("alpha"), 0.0);
    }

    @Test
    void realCatalogMinCapClampsGearingRange() {
        Set<String> unknown = new TreeSet<>();
        ModifierBundle b = BuildEffects.fold(List.of(
                new ModifierValue("GMMaxDistAbsoluteCap", 9000.0, null),
                new ModifierValue("GMMaxDistAbsoluteCap", 9500.0, null)), "Destroyer", ModifierCatalog.standard(), unknown);
        assertEquals(9000.0, b.cap("GMMaxDistAbsoluteCap"), 0.0);
        assertEquals(1.0, b.coef("GMMaxDistAbsoluteCap"), 0.0, "a cap must not enter the coef bucket");
        assertEquals(0.0, b.bonus("GMMaxDistAbsoluteCap"), 0.0);
        assertTrue(unknown.isEmpty());

        // meta.base = 9999999.0 (client default, m65e88a3f.py:1989) caps anything above it.
        ModifierBundle high = BuildEffects.fold(
                List.of(new ModifierValue("GMMaxDistAbsoluteCap", 10_000_000.0, null)),
                "Destroyer", ModifierCatalog.standard(), new TreeSet<>());
        assertEquals(9_999_999.0, high.cap("GMMaxDistAbsoluteCap"), 0.0);

        // P2's range formula reads the cap: Gearing stock 11.12 km → min(11.12, 9000 m = 9.0 km).
        Ship gearing = ship("PASD013_Gearing_1945");
        Build build = build(gearing, List.of(), List.of(), List.of());
        ShipStats stock = Orchestrator.shipStats(gearing, index);
        assertEquals(11.12, stock.artillery().range(), 1e-9);
        ShipStats capped = Orchestrator.shipStats(gearing, build.selection(), b, gearing.tier(), index);
        assertEquals(9.0, capped.artillery().range(), 1e-9);
    }

    @Test
    void lastChanceReloadCoefficientDynamicSkillNamesAreSkipped() {
        assertTrue(BuildEffects.isDynamicSkillModifier("lastChanceReloadCoefficient"));
        assertTrue(BuildEffects.isDynamicSkillModifier("lastChanceReloadCoefficientByHealth"));
        assertFalse(BuildEffects.isDynamicSkillModifier("GMShotDelay"));
        assertFalse(BuildEffects.isDynamicSkillModifier(null));

        // The catalog knows lastChanceReloadCoefficient as ADD (it must NOT be treated as a permanent bonus).
        ModifierMeta lc = ModifierCatalog.standard().meta("lastChanceReloadCoefficient");
        assertNotNull(lc);
        assertEquals(ModifierOp.ADD, lc.op());

        // Helper level: static skill modifiers survive, dynamic lastChance* names are dropped.
        List<ModifierValue> kept = new ArrayList<>();
        BuildEffects.addSkillModifiers(kept, List.of(
                new ModifierValue("lastChanceReloadCoefficient", 0.2, null),
                new ModifierValue("GMShotDelay", 0.88, null),
                new ModifierValue("lastChanceReloadCoefficientWhatever", 0.3, null)));
        assertEquals(List.of("GMShotDelay"), kept.stream().map(ModifierValue::name).toList());

        // Real 15.10 skills: ArmamentReloadAaDamage=0.2 / ArmamentReloadSubmarine=0.25 are top-level
        // lastChanceReloadCoefficient modifiers (healthScaled reload) → skipped, never folded.
        Ship gearing = ship("PASD013_Gearing_1945");
        for (String skill : List.of("ArmamentReloadAaDamage", "ArmamentReloadSubmarine")) {
            Build build = build(gearing, List.of(), List.of(skill), List.of());
            BuildEffects fx = resolve(gearing, build);
            assertTrue(fx.unknownModifiers().isEmpty(), skill + " unknown=" + fx.unknownModifiers());
            assertEquals(1.0, fx.bundle().coef("lastChanceReloadCoefficient"), 0.0, skill);
            assertEquals(0.0, fx.bundle().bonus("lastChanceReloadCoefficient"), 0.0, skill);
            assertIdentityBehaviour(fx.bundle(), skill);
            assertSame(ModifierBundle.identity(), fx.bundle(), skill);
        }
    }

    // ------------------------------------------------------------------ resolve-level: custom catalog, mixed build

    @Test
    void customCatalogTreatsUnlistedResolvedNamesAsUnknown() {
        Ship gearing = ship("PASD013_Gearing_1945");
        Build build = build(gearing, List.of("PCM013_MainGun_Mod_III"), List.of(), List.of());
        ModifierCatalog onlyShotDelay = ModifierCatalog.of(Map.of(
                "GMShotDelay", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null)));

        BuildEffects fx = BuildEffects.resolve(gearing, build, index, onlyShotDelay);
        assertEquals(0.88, fx.bundle().coef("GMShotDelay"), 1e-12);
        assertEquals(List.of("GMRotationSpeed"), new ArrayList<>(fx.unknownModifiers()));
        assertEquals(1.0, fx.bundle().coef("GMRotationSpeed"), 0.0);
        assertEquals(0.0, fx.bundle().bonus("GMRotationSpeed"), 0.0);
        assertNull(fx.bundle().cap("GMRotationSpeed"));
    }

    @Test
    void mixedBuildFoldsAllThreeSourcesDeterministically() {
        Ship gearing = ship("PASD013_Gearing_1945");
        Build base = build(gearing,
                List.of("PCM013_MainGun_Mod_III"),
                List.of("DefenseHp", "GmReloadAaDamageConstant"),
                List.of("PCEF005_SM_SignalFlag"));
        BuildEffects fx = resolve(gearing, base);

        // GMShotDelay: PCM013 0.88 × GmReloadAaDamageConstant 0.95 = 0.836 (two sources, mul).
        assertEquals(0.88 * 0.95, fx.bundle().coef("GMShotDelay"), 1e-15);
        assertEquals(0.836, fx.bundle().coef("GMShotDelay"), 1e-12);
        assertEquals(0.87, fx.bundle().coef("GMRotationSpeed"), 1e-12);
        // GmReloadAaDamageConstant also carries AAAuraDamage=1.1 (species values all equal in 15.10).
        assertEquals(1.1, fx.bundle().coef("AAAuraDamage"), 1e-12);
        // PCEF005_SM_SignalFlag → speedCoef=1.05.
        assertEquals(1.05, fx.bundle().coef("speedCoef"), 1e-12);
        // DefenseHp → healthPerLevel=350 for a Destroyer (add).
        assertEquals(350.0, fx.bundle().bonus("healthPerLevel"), 0.0);
        assertTrue(fx.unknownModifiers().isEmpty(), "unknown=" + fx.unknownModifiers());
        assertEquals(List.of(), fx.activeConditions());
        assertFalse(fx.mergesFireZones());

        ShipStats stats = Orchestrator.shipStats(gearing, base.selection(), fx.bundle(), gearing.tier(), index);
        assertEquals(2.508, stats.artillery().reloadTime(), 1e-12);  // 3.0 × 0.836
        assertEquals(22900.0, stats.durability().health(), 1e-9);         // 19400 + 350 × 10
        assertEquals(37.8, stats.mobility().speed(), 1e-9);              // 36 × 1.05

        // Duplicate keys, reversed order and unknown keys must not change the result.
        Build messy = new Build(Selection.stock(gearing),
                List.of("PCM013_MainGun_Mod_III", "PCM013_MainGun_Mod_III", "NO_SUCH_MOD"),
                List.of("GmReloadAaDamageConstant", "DefenseHp", "GmReloadAaDamageConstant", "NO_SUCH_SKILL"),
                List.of("PCEF005_SM_SignalFlag", "NO_SUCH_SIGNAL"),
                List.of("NO_SUCH_TALENT"), false, 100);
        BuildEffects messyFx = resolve(gearing, messy);
        assertTrue(messyFx.unknownModifiers().isEmpty(), "unknown=" + messyFx.unknownModifiers());
        assertSameBundleValues(fx.bundle(), messyFx.bundle(), "messy");
        assertEquals(fx.unknownModifiers(), messyFx.unknownModifiers());
        assertEquals(stats, Orchestrator.shipStats(gearing, messy.selection(), messyFx.bundle(), gearing.tier(), index));

        // Same Build resolved again → bit-identical fold (fixed source order: mods → skills → signals).
        BuildEffects again = resolve(gearing, base);
        assertSameBundleValues(fx.bundle(), again.bundle(), "repeat");
        assertEquals(fx.unknownModifiers(), again.unknownModifiers());

        // Build canonicalizes to sorted, deduped lists: order and duplicates are not part of identity.
        Build canonical = new Build(Selection.stock(gearing),
                List.of("PCM013_MainGun_Mod_III"),
                List.of("DefenseHp", "GmReloadAaDamageConstant"),
                List.of("PCEF005_SM_SignalFlag"), List.of(), false, 100);
        assertEquals(canonical, base);
    }

    @Test
    void unknownKeysAreIgnoredAndTriggerModifiersAreNotFolded() {
        Ship gearing = ship("PASD013_Gearing_1945");
        Build missing = new Build(Selection.stock(gearing), List.of("NO_SUCH_MOD"), List.of("NO_SUCH_SKILL"),
                List.of("NO_SUCH_SIGNAL"), List.of("NO_SUCH_TALENT"), false, 100);
        BuildEffects fx = resolve(gearing, missing);
        assertSame(ModifierBundle.identity(), fx.bundle());
        assertTrue(fx.unknownModifiers().isEmpty());
        assertEquals(Orchestrator.shipStats(gearing, index),
                Orchestrator.shipStats(gearing, missing.selection(), fx.bundle(), gearing.tier(), index));

        // TriggerSpeed: top-level GMShotDelay=1.05 is a static skill modifier and is folded; its
        // LogicTrigger speedCoef=1.08 (triggerType=entityIsInvisibleTrigger) is only described in
        // triggers (04 §3.3) and must NOT leak into the always-on bundle (04 §2.5).
        Build triggerSpeed = build(gearing, List.of(), List.of("TriggerSpeed"), List.of());
        BuildEffects tf = resolve(gearing, triggerSpeed);
        assertEquals(1.05, tf.bundle().coef("GMShotDelay"), 1e-12);
        assertEquals(1.0, tf.bundle().coef("speedCoef"), 0.0);
        assertTrue(tf.unknownModifiers().isEmpty(), "unknown=" + tf.unknownModifiers());
    }
}
