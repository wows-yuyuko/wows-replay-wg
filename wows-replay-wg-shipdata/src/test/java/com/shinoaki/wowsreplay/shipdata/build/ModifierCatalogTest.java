package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.ModifierMetaTable;
import com.shinoaki.wowsreplay.shipdata.ttx.FormulaLedger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P3：ModifierCatalog（MODIFIER_SETTINGS 快照 + 缺口/caps 清单）的分类与覆盖。 */
class ModifierCatalogTest {

    /** 04 §1.3：P2 代码读取的 63 个 modifier 名（61 字面量 + 2 个经变量传入的 HE 穿深名）。 */
    static final List<String> CODE_READ_NAMES = List.of(
            "GMAPDamageCoeff", "GMAlphaFactor", "GMBigGunVisibilityCoeff", "GMCSDamageCoeff", "GMDamageCoeff",
            "GMHECSDamageCoeff", "GMHeavyCruiserCaliberDamageCoeff", "GMIdealRadius", "GMMaxDist",
            "GMPenetrationCoeffHE", "GMRotationSpeed", "GMShotDelay", "GSAPDamageCoeff", "GSAlphaFactor",
            "GSCSDamageCoeff", "GSDamageCoeff", "GSIdealRadius", "GSMAlphaFactor", "GSMaxDist",
            "GSPenetrationCoeffHE", "GSRotationSpeed", "GSShotDelay", "GTRotationSpeed", "GTShotDelay",
            "SGRudderTime", "allAlphaMultiplier", "batteryCapacityCoeff", "batteryRegenCoeff",
            "buoyancyRudderTimeCoeff", "burnChanceFactorHighLevel", "burnChanceFactorLowLevel",
            "burnChanceGMGSMultiplier", "burnChanceMultiplier", "citadelDamageMultiplierCSAP",
            "controllableWeaponDamageCoeff", "healthHullCoeff", "normalTorpedoSpeedMultiplier",
            "penetrationCoeffHE", "speedCoef", "speedCoefBattery", "speedCoefUW", "switchAmmoReloadCoef",
            "torpedoDamageCoeff", "torpedoRangeCoefficient", "torpedoSpeedMultiplier", "torpedoVisibilityFactor",
            "uwCoeffMultiplier", "visibilityDistCoeff", "visibilityForSubmarineCoeff", "artilleryBurnChanceBonus",
            "bombBurnChanceBonus", "burnChanceBonus", "burnChanceFactorBig", "burnChanceFactorSmall",
            "GMRotationSpeedBonus", "GSRotationSpeedBonus", "GTRotationSpeedBonus", "healthPerLevel",
            "rocketBurnChanceBonus", "torpedoSpeedBonus", "uwCoeffBonus", "GMMaxDistAbsoluteCap", "GMSigmaCount");

    @Test
    void catalogSizeAndBaseClassRules() {
        ModifierCatalog c = ModifierCatalog.standard();
        // 550 条 base∈{1,0} + 10 mul 缺口 + 3 add 缺口 + 1 cap + GMSigmaCount + 15.10 新增 11
        assertEquals(576, c.size());
        assertEquals(ModifierOp.MUL, c.meta("shieldMaxHpCoeff").op());
        assertEquals(ModifierOp.ADD, c.meta("missileBurnChanceBonus").op());
        // 开关：认识，但没有折叠规则，也不进 modifier-meta
        assertTrue(c.known("priorityTargetEnabled"));
        assertNull(c.meta("priorityTargetEnabled"));
        assertFalse(c.toTableAll().modifiers().containsKey("priorityTargetEnabled"));
        assertEquals("11791718", ModifierCatalog.SETTINGS_BUILD);

        var reload = c.meta("GMShotDelay");
        assertNotNull(reload);
        assertEquals(ModifierOp.MUL, reload.op());
        assertEquals(1.0, reload.base());
        assertEquals("percent", reload.measure());
        assertEquals(1, reload.digits());
        assertEquals(Boolean.FALSE, reload.positive());

        var hp = c.meta("healthPerLevel");
        assertNotNull(hp);
        assertEquals(ModifierOp.ADD, hp.op());
        assertEquals(0.0, hp.base());
        assertEquals("none", hp.measure());
        assertEquals(Boolean.TRUE, hp.positive());

        var tsb = c.meta("torpedoSpeedBonus");
        assertEquals(ModifierOp.ADD, tsb.op());
        assertEquals("knotsShort", tsb.measure());

        var cap = c.meta("GMMaxDistAbsoluteCap");
        assertNotNull(cap);
        assertEquals(ModifierOp.MIN, cap.op());
        assertEquals(9_999_999.0, cap.base());
        assertNull(cap.measure());
        assertNull(cap.digits());
        assertNull(cap.positive());

        assertEquals(ModifierOp.MUL, c.meta("GMSigmaCount").op());
        assertEquals(ModifierOp.MUL, c.meta("burnChanceFactorHighLevel").op());
        assertEquals(ModifierOp.MUL, c.meta("burnChanceGMGSMultiplier").op());
        assertEquals(ModifierOp.MUL, c.meta("burnChanceMultiplier").op());
        assertEquals(ModifierOp.MUL, c.meta("penetrationCoeffHE").op());
        assertEquals(ModifierOp.MUL, c.meta("uwCoeffMultiplier").op());
        assertEquals(ModifierOp.MUL, c.meta("reloadFactor").op());
        assertEquals(ModifierOp.ADD, c.meta("yawSpeedBonus").op());
        assertEquals(ModifierOp.ADD, c.meta("buffsStartPool").op());
        assertEquals(ModifierOp.ADD, c.meta("healthRegenPercent").op());

        // base_value ∉ {0,1} 的 5 条：不分类（不猜）
        for (String name : List.of("mgVisibilityTime", "smokeVisibilityTime", "aimRange", "workRange",
                "planeVisibilityInSmoke")) {
            assertNull(c.meta(name), name);
        }
        assertNull(c.meta("definitely-not-a-modifier"));
        assertNull(c.meta(null));
    }

    @Test
    void allCodeReadAndLedgerNamesAreClassifiable() {
        ModifierCatalog c = ModifierCatalog.standard();
        assertEquals(63, CODE_READ_NAMES.size());
        for (String n : CODE_READ_NAMES) {
            assertNotNull(c.meta(n), "code-read modifier not classified: " + n);
        }
        int ledgerNames = 0;
        Set<String> distinct = new LinkedHashSet<>();
        for (FormulaLedger.Entry e : FormulaLedger.ENTRIES) {
            for (String n : e.modifiers()) {
                ledgerNames++;
                distinct.add(n);
                assertNotNull(c.meta(n), "ledger modifier not classified: " + n + " (" + e.id() + ")");
            }
        }
        assertEquals(66, distinct.size(), "ledger distinct modifier names (60 + 4 P3 + 2 AA P5: AABubbleDamage / AAExtraBubbles)");
        assertTrue(ledgerNames >= distinct.size());
    }

    @Test
    void unknownAndToTableAreSortedDedupedAndSkipUnknown() {
        ModifierCatalog c = ModifierCatalog.standard();
        assertEquals(List.of("aaa", "zzz"), c.unknown(List.of("zzz", "GMShotDelay", "aaa", "zzz")));
        assertEquals(List.of(), c.unknown(List.of("healthPerLevel", "GMMaxDist")));

        ModifierMetaTable table = c.toTable(List.of("healthPerLevel", "nope", "GMShotDelay", "GMShotDelay"));
        assertEquals(ModifierMetaTable.SCHEMA, table.schema());
        assertEquals(List.of("GMShotDelay", "healthPerLevel"), new ArrayList<>(table.modifiers().keySet()));
        assertEquals("mul", table.modifiers().get("GMShotDelay").op());
        assertEquals(1.0, table.modifiers().get("GMShotDelay").base());
        assertEquals("add", table.modifiers().get("healthPerLevel").op());
        assertFalse(table.modifiers().containsKey("nope"));

        // 全量 known 名字 → 每条 op/base 合法（04 §6 的不变量）
        ModifierMetaTable all = c.toTableAll();
        assertEquals(c.size(), all.modifiers().size());
        for (var e : all.modifiers().entrySet()) {
            var m = e.getValue();
            assertTrue(Set.of("mul", "add", "min", "max").contains(m.op()), e.getKey());
            assertTrue(Double.isFinite(m.base()), e.getKey());
            if ("mul".equals(m.op())) assertEquals(1.0, m.base(), e.getKey());
            if ("add".equals(m.op())) assertEquals(0.0, m.base(), e.getKey());
        }
    }

    @Test
    void ofSupportsCustomCatalog() {
        var custom = ModifierCatalog.of(java.util.Map.of(
                "x", new ModifierMeta(ModifierOp.MUL, 1.0, null, null, null, null)));
        assertTrue(custom.known("x"));
        assertNull(custom.meta("GMShotDelay"));
        assertEquals(List.of("GMShotDelay"), custom.unknown(List.of("x", "GMShotDelay")));
    }
}