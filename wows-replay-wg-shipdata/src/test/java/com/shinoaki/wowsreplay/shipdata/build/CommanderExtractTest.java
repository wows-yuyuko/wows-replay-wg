package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.CommandersTable;
import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierValue;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 舰长、强化技能、触发加成、分档天赋。用手写的三个舰长，不需要真实 GameParams。 */
class CommanderExtractTest {

    static OptionExtractor.Result result;

    @BeforeAll
    static void extract() throws Exception {
        var root = new LinkedHashMap<String, Object>();
        // 标准技能：触发后加成 + 仅第一次 + 按次数分档；点数按舰种不同
        var stacking = map("triggerType", "activationOnBurnFlood", "modifiers", map("regenCrewReloadCoeff", 0.99),
                "firstTimeModifiers", map("regenCrewCapacityCoeff", 1.1),
                "countToModifier", Map.of(2L, "Step_2", 1L, "Step_1"),
                "Step_1", map("GMShotDelay", 0.9), "Step_2", map("GMShotDelay", 0.95));
        put(root, 101, "PXW001_Default", map("personName", "", "peculiarity", "default", "isUnique", false,
                "ships", map("nation", List.of("USA"))), map(
                "GmTurn", skill(map("GMRotationSpeed", 1.15), false, true, 2L, map()),
                "Stacking", skill(map(), false, true, 4L, stacking)), Map.of());
        // 只有 canBeLearned 不同：不算强化
        put(root, 102, "PXW002_Event", map("personName", "Space_man", "peculiarity", "event", "isUnique", false,
                "ships", map("nation", List.of())), map(
                "GmTurn", skill(map("GMRotationSpeed", 1.15), false, false, 2L, map())), Map.of());
        // 强化技能 + 两档天赋
        put(root, 103, "PXW003_Legend", map("personName", "Legend", "peculiarity", "default", "isUnique", true,
                "ships", map("nation", List.of("Japan", "Commonwealth"))), map(
                "GmTurn", skill(map("GMRotationSpeed", 1.2), true, true, 2L, map()),
                "Stacking", skill(map(), false, true, 4L, stacking)), map("UniqueSkillTriggerFlood", map(
                "battleGroup", "BATTLE_GROUP_REGULAR", "sortIndex", 2L, "maxTriggerNum", 2L,
                "GameLogicTrigger1", map("Activator1", map("type", "RibbonActivator", "ribbons", List.of(7L),
                        "requiredCount", 1L, "timeLimit", 0L, "maxActivations", -1L,
                        "level_1", map("requiredCount", 2L), "level_2", map("requiredCount", 4L))),
                "SpeedBooster", map("uniqueType", 8L, "speedCoef", 1.0,
                        "level_1", map("speedCoef", 1.02, "speedCoefUI", 1.02),
                        "level_2", map("speedCoef", 1.02941, "speedCoefUI", 1.05)))));
        var warnings = new ArrayList<String>();
        result = OptionExtractor.extract(GameParamsIndex.build(root, warnings), ModifierCatalog.standard(), warnings);
        assertEquals(List.of(), warnings);
    }

    @Test
    void skillKeepsTriggeredEffectsAndPointsPerSpecies() {
        EquipmentTable.Skill s = result.skillByKey().get("Stacking");
        assertEquals(List.of(), s.modifiers(), "触发后才有的加成不能混进常驻加成");
        assertEquals(new EquipmentTable.TriggeredEffects(List.of(one("regenCrewReloadCoeff", 0.99)),
                List.of(one("regenCrewCapacityCoeff", 1.1)),
                List.of(new EquipmentTable.Stage(1, List.of(one("GMShotDelay", 0.9))),
                        new EquipmentTable.Stage(2, List.of(one("GMShotDelay", 0.95))))), s.triggered());
        assertEquals(4, s.points());
        assertEquals(Map.of("Battleship", 1, "Cruiser", 4), s.pointsBySpecies());

        EquipmentTable.Skill turn = result.skillByKey().get("GmTurn");
        assertEquals(1.15, turn.modifiers().getFirst().value(), "标准版来自普通舰长，不是强化版");
        assertNull(turn.triggered());
    }

    @Test
    void commanderCarriesIdentityAndOnlyRealOverrides() {
        CommandersTable.Commander plain = commander("PXW001_Default");
        assertEquals(101, plain.id());
        assertEquals("PXW001", plain.index());
        assertNull(plain.personName());
        assertNull(plain.peculiarity());
        assertNull(plain.skillOverrides());
        assertEquals(List.of("USA"), plain.nations());

        CommandersTable.Commander event = commander("PXW002_Event");
        assertEquals("IDS_SPACE_MAN", event.personName());
        assertEquals("event", event.peculiarity());
        assertEquals(List.of(), event.nations(), "空 = 不限国家");
        assertNull(event.skillOverrides(), "只有 canBeLearned 不同，不算强化技能");

        CommandersTable.Commander legend = commander("PXW003_Legend");
        assertEquals(List.of("Commonwealth", "Japan"), legend.nations());
        assertEquals(List.of(new CommandersTable.SkillOverride("GmTurn", true,
                List.of(one("GMRotationSpeed", 1.2)), null, null)), legend.skillOverrides());
    }

    @Test
    void talentLevelsKeepIncrementAndTotal() {
        CommandersTable.UniqueSkill u = commander("PXW003_Legend").uniqueSkills().getFirst();
        assertEquals("PXW003_2_8", u.talent());
        assertEquals("BATTLE_GROUP_REGULAR", u.battleGroup());
        assertEquals(2, u.sortIndex());
        assertEquals(2, u.maxTriggers());
        assertEquals(new CommandersTable.Activation("RibbonActivator", List.of(7), null,
                Map.of("requiredCount", 1.0), null), u.activation(), "0 和 maxActivations 不写");
        assertEquals(List.of(one("speedCoef", 1.0)), u.modifiers());
        assertEquals(List.of(
                new CommandersTable.Level(Map.of("requiredCount", 2.0), List.of(one("speedCoef", 1.02)), null),
                new CommandersTable.Level(Map.of("requiredCount", 4.0), List.of(one("speedCoef", 1.02941)),
                        List.of(one("speedCoef", 1.05)))), u.levels());
    }

    private static CommandersTable.Commander commander(String key) {
        var found = result.commanders().commanders().stream().filter(c -> c.key().equals(key)).toList();
        assertTrue(found.size() == 1, key);
        return found.getFirst();
    }

    private static ModifierValue one(String name, double value) {
        return new ModifierValue(name, value, null);
    }

    private static Map<String, Object> skill(Map<String, Object> modifiers, boolean epic, boolean learnable,
                                             long cruiserPoints, Map<String, Object> trigger) {
        return map("skillType", 1L, "canBeLearned", learnable, "isEpic", epic, "uiTreatAsTrigger", false,
                "modifiers", modifiers, "LogicTrigger", trigger,
                "tier", map("Cruiser", cruiserPoints, "Battleship", 1L));
    }

    private static void put(Map<String, Object> root, long id, String name, Map<String, Object> personality,
                            Map<String, Object> skills, Map<String, Object> uniqueSkills) {
        root.put(name, map("id", id, "index", name.substring(0, name.indexOf('_')), "name", name,
                "typeinfo", map("type", "Crew", "species", null, "nation", "Common"),
                "CrewPersonality", personality, "Skills", skills, "UniqueSkills", uniqueSkills));
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) m.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return m;
    }
}
