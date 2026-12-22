package com.shinoaki.wowsreplay.shipdata.special;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** P5 收尾：Combat Instructions / 备选射击模式（{@link SpecialAbilitiesBuilder}）的手算锚点。 */
class SpecialAbilitiesTest {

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
    void combatInstructionsFromRageMode() {
        Ship ship = shipByIndex("PVSD010"); // 20 de Julio：RageMode
        ShipVo.SpecialAbilities sa = SpecialAbilitiesBuilder.build(ship, index);
        assertNotNull(sa);
        assertNull(sa.alternativeFireMode());
        ShipVo.CombatInstructions ci = sa.combatInstructions();
        assertNotNull(ci);
        assertEquals("main_gun_ap_damage", ci.name());
        assertEquals("IDS_DOCK_RAGE_MODE_TITLE_MAIN_GUN_AP_DAMAGE", ci.titleKey());
        assertEquals("PVUH104_HULL_20_DE_JULIO", ci.hull());
        assertTrue(ci.automatic());
        assertEquals(10.0, ci.duration(), 1e-9);
        assertNull(ci.preparation(), "boostPreparation=0 → 无准备时间");
        assertNotNull(ci.decay());
        assertEquals(10.0, ci.decay().delay(), 1e-9);
        assertEquals(20.0, ci.decay().loss(), 1e-9);
        assertEquals(1.0, ci.decay().period(), 1e-9);
        assertEquals(1.5, ((Number) ci.modifiers().get("GMAPDamageCoeff")).doubleValue(), 1e-9);

        assertEquals(1, ci.triggers().size());
        var t = ci.triggers().get(0);
        assertEquals("RibbonActivator", t.event());
        assertEquals("main_gun_hit", t.progressName());
        assertEquals(4.0, t.gain(), 1e-9);
        assertEquals(1, t.requiredCount());
        assertNull(t.maxActivations());
        assertTrue(t.startsEnabled());
        assertEquals(java.util.List.of(14L, 15L, 16L, 17L, 28L), t.details().get("subRibbons"));
    }

    @Test
    void alternativeFireModeFromSwitchableModeArtillery() {
        Ship ship = shipByIndex("PJSD111");
        ShipVo.SpecialAbilities sa = SpecialAbilitiesBuilder.build(ship, index);
        assertNotNull(sa);
        assertNull(sa.combatInstructions());
        ShipVo.AlternativeFireMode alt = sa.alternativeFireMode();
        assertNotNull(alt);
        assertEquals("A_Artillery", alt.component());
        assertEquals(3, alt.shotsCount());
        assertEquals(1.0, alt.burstReloadTime(), 1e-9);
        assertEquals(30.0, alt.fullReloadTime(), 1e-9);
        assertNotNull(alt.modifiers());
        assertTrue(alt.secondaryAmmo().isEmpty(), "该模式用标准弹，无 secondaryAmmoList");
    }

    @Test
    void mostShipsHaveNoSpecialAbility() {
        assertNull(SpecialAbilitiesBuilder.build(shipByIndex("PASD013"), index)); // Gearing：无 RageMode、无 alt fire
    }

    /**
     * Victoria（PSSB719）的替代射击会改主炮 AP / HE 参数：替代弹是独立 Projectile（*_ALT），
     * shell 字段必须带出与 blueprint 弹种同形的卡面参数（damage 9000 / 3825 等）。
     */
    @Test
    void victoriaAlternativeFireModeCarriesModifiedShellStats() {
        Ship ship = shipByIndex("PSSB719");
        ShipVo.AlternativeFireMode alt = SpecialAbilitiesBuilder.build(ship, index).alternativeFireMode();
        assertNotNull(alt);
        assertEquals(2, alt.secondaryAmmo().size());

        var ap = alt.secondaryAmmo().stream()
                .filter(a -> a.shell() != null && "AP".equals(a.shell().ammo())).findFirst().orElseThrow();
        assertEquals("PSPA030_381MM_50_AP_VICTORIA_ALT", ap.name());
        assertEquals(-1L, ap.limit());
        assertEquals(9000.0, ap.shell().damage(), 1e-9);
        assertEquals(381.0, ap.shell().caliber(), 1e-9);
        assertEquals(850.0, ap.shell().speed(), 1e-9);
        assertEquals(-1, ap.shell().maxAmmo());

        var he = alt.secondaryAmmo().stream()
                .filter(a -> a.shell() != null && "HE".equals(a.shell().ammo())).findFirst().orElseThrow();
        assertEquals("PSPA029_381MM_50_HE_VICTORIA_ALT", he.name());
        assertEquals(3825.0, he.shell().damage(), 1e-9);
        assertEquals(64.0, he.shell().penetration(), 1e-9);
        assertEquals(24.0, he.shell().burnChance(), 1e-9);

        // 标准主炮弹对照（blueprint.artillery.shells）：AP 12000 → 9000，HE 5100 → 3825。
        ShipStats stats = Orchestrator.shipStats(ship, index);
        var stdAp = stats.artillery().shells().stream().filter(s -> "AP".equals(s.ammo())).findFirst().orElseThrow();
        var stdHe = stats.artillery().shells().stream().filter(s -> "HE".equals(s.ammo())).findFirst().orElseThrow();
        assertEquals(12000.0, stdAp.damage(), 1e-9);
        assertEquals(5100.0, stdHe.damage(), 1e-9);
        assertTrue(ap.shell().damage() < stdAp.damage());
        assertTrue(he.shell().damage() < stdHe.damage());
    }

    /** 36 艘有替代射击；35 条 secondaryAmmo（17 艘）全部能解析出 Shell 参数。 */
    @Test
    void allAlternativeAmmoCarryResolvedShellStats() {
        int altShips = 0, withAmmo = 0, ammo = 0, resolved = 0;
        for (var p : index.all()) {
            if (p.type() != com.shinoaki.wowsreplay.shipdata.gameparams.ParamType.SHIP) continue;
            Ship ship = ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
            var sa = SpecialAbilitiesBuilder.build(ship, index);
            if (sa == null || sa.alternativeFireMode() == null) continue;
            altShips++;
            var list = sa.alternativeFireMode().secondaryAmmo();
            if (!list.isEmpty()) withAmmo++;
            for (var a : list) {
                ammo++;
                if (a.shell() != null) resolved++;
            }
        }
        assertEquals(36, altShips);
        assertEquals(17, withAmmo);
        assertEquals(35, ammo);
        assertEquals(35, resolved);
    }
}
