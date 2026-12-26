package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.AppliesTo;
import com.shinoaki.wowsreplay.shipdata.emit.CommandersTable;
import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierValue;
import com.shinoaki.wowsreplay.shipdata.emit.SignalsTable;
import com.shinoaki.wowsreplay.shipdata.emit.TalentsTable;
import com.shinoaki.wowsreplay.shipdata.emit.Trigger;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.pickle.RawObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P3 真实样本验收：OptionExtractor（15.10 GameParams.data；缺失 → 整类 skip）。
 *
 * <p>锚点（实测 15.10 / 13533378）：Modernization 136、Skill 82、Signal 14、Talent 33、Commander 670；
 * unknownModifiers 0：15.10 新增的 17 个名字（11 个数值加成 + 6 个只出现在 LogicTrigger 的开关）都已登记。</p>
 */
class OptionExtractorTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    static final List<String> SPECIES =
            List.of("AirCarrier", "Auxiliary", "Battleship", "Cruiser", "Destroyer", "Submarine");

    /** 旧站 talents.json 的 33 个 token；与 15.10 提取出的 33 个 Talent.key 完全一致。 */
    static final List<String> TALENT_TOKENS = List.of(
            "PAW102_1_2", "PAW102_2_8", "PBW100_1_2", "PBW100_2_8_15", "PBW100_3_0_21",
            "PFW405_1_2", "PFW405_2_7", "PFW405_3_8", "PGW103_1_13", "PGW103_2_14", "PGW103_3_12",
            "PGW103_4_1", "PHW100_1_2_21", "PHW100_2_21", "PHW100_3_21", "PIW101_1_13", "PIW101_2_9",
            "PIW101_3_10_21", "PJW018_1_1_2", "PJW018_2_0_21", "PRW406_1_1_5_6", "PRW406_2_0_21",
            "PSW100_1_2", "PSW100_2_1_21_23", "PUW100_1_1", "PUW100_2_8_10_21", "PVW100_1_2",
            "PVW100_2_8_20", "PWW010_1_11", "PWW010_2_16", "PZW426_1_2", "PZW426_2_18_19", "PZW426_3_17");

    /** 15.10 新增的数值加成；客户端快照（MODIFIER_SETTINGS）里没有，由 ModifierCatalog 补登记。 */
    static final List<String> NEW_IN_15_10 = List.of(
            "GLShieldFactor", "GMShieldFactor", "GSShieldFactor", "allyShieldRegenerationReloadCoeff",
            "auxTorpBoosterReloadCoeff", "missileBurnChanceBonus", "missileReloadCoeff", "shieldMaxHpCoeff",
            "shieldRegenCoeff", "shieldRegenerationDelayCoeff", "shieldRegenerationReloadCoeff");

    /** 15.10 新增的开关：只出现在 LogicTrigger.modifiers，不进 Skill.modifiers。 */
    static final List<String> SWITCHES_15_10 = List.of(
            "artilleryAlertEnabled", "fireResistanceEnabled", "nearEnemyIntuitionEnabled", "nearRLSEnabled",
            "priorityTargetEnabled", "softCriticalEnabled");

    static GameParamsIndex index;
    static ModifierCatalog catalog;
    static OptionExtractor.Result result;
    static List<String> warnings;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var content = GameParamsFile.read(SAMPLE);
        var decoded = GameParamsPickleReader.read(content.pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
        catalog = ModifierCatalog.standard();
        warnings = new ArrayList<>();
        result = OptionExtractor.extract(index, catalog, warnings);
    }

    // ────────────────────────────────────────────────────────────────
    // 总览 / 排序
    // ────────────────────────────────────────────────────────────────

    @Test
    void extractsExpected15_10CountsAndStableOrdering() {
        assertTrue(warnings.isEmpty(), () -> "unexpected warnings: " + warnings);

        assertEquals(136, result.equipment().modernizations().size());
        assertEquals(82, result.equipment().skills().size());
        assertEquals(14, result.signals().signals().size());
        assertEquals(33, result.talents().talents().size());
        assertEquals(670, result.commanders().commanders().size());
        assertEquals(List.of(), result.unknownModifiers());

        assertEquals(1, result.equipment().schema());
        assertEquals(1, result.signals().schema());
        assertEquals(1, result.talents().schema());
        assertEquals(1, result.commanders().schema());

        // 查找表与列表同序、同 key。
        assertEquals(136, result.modernizationByKey().size());
        assertEquals(82, result.skillByKey().size());
        assertEquals(14, result.signalByKey().size());
        assertEquals(33, result.talentByKey().size());
        assertEquals(keysOfModernizations(), new ArrayList<>(result.modernizationByKey().keySet()));
        assertEquals(keysOfSkills(), new ArrayList<>(result.skillByKey().keySet()));
        assertEquals(keysOfSignals(), new ArrayList<>(result.signalByKey().keySet()));
        assertEquals(keysOfTalents(), new ArrayList<>(result.talentByKey().keySet()));

        // 稳定排序：数组按 key；signals 按 (sortOrder, key)。
        assertSorted(keysOfModernizations());
        assertSorted(keysOfSkills());
        assertSorted(keysOfTalents());
        assertSorted(keysOfCommanders());
        // signals 按 (sortOrder, key)，不是按 key 的字典序 → 下面单独验。
        for (int i = 1; i < result.signals().signals().size(); i++) {
            SignalsTable.Signal a = result.signals().signals().get(i - 1);
            SignalsTable.Signal b = result.signals().signals().get(i);
            assertTrue(a.sortOrder() < b.sortOrder()
                            || (a.sortOrder().equals(b.sortOrder()) && a.key().compareTo(b.key()) < 0),
                    "signals not sorted by (sortOrder,key): " + a.key() + " / " + b.key());
        }
    }

    // ────────────────────────────────────────────────────────────────
    // Modernization
    // ────────────────────────────────────────────────────────────────

    @Test
    void modernizationPcm013FieldsAndModifiers() {
        EquipmentTable.Modernization m = result.modernizationByKey().get("PCM013_MainGun_Mod_III");
        assertNotNull(m);
        assertEquals("PCM013_MainGun_Mod_III", m.key());
        assertEquals("IDS_TITLE_PCM013_MAINGUN_MOD_III", m.name());
        assertEquals("IDS_DESC_PCM013_MAINGUN_MOD_III", m.description());
        assertEquals("PCM013_MainGun_Mod_III", m.icon());
        assertEquals(5, m.slot());
        assertEquals(Boolean.FALSE, m.unique());
        assertNull(m.triggers()); // 升级品常驻：triggers 省略（null 不序列化）

        List<String> names = names(m.modifiers());
        assertEquals(List.of("GMRotationSpeed", "GMShotDelay"), names);
        ModifierValue shot = mv(m.modifiers(), "GMShotDelay");
        assertEquals(0.88, shot.value(), 1e-12);
        assertNull(shot.speciesValues());
        // 原始值是六舰种全 0.87 的 dict → 归一成标量 value（不是 speciesValues）。
        ModifierValue rot = mv(m.modifiers(), "GMRotationSpeed");
        assertEquals(0.87, rot.value(), 1e-12);
        assertNull(rot.speciesValues());

        AppliesTo a = m.appliesTo();
        assertNotNull(a);
        assertEquals(List.of("Battleship", "Cruiser", "Destroyer"), a.shipTypes());
        assertEquals(List.of(9, 10, 11), a.tiers());
        assertTrue(a.ships().contains("PASB013_Arkansas_1912"));
        assertTrue(a.excludes().contains("PGSB920_Schlieffen"));
        assertTrue(a.nations().contains("USA"));
        assertTrue(a.nations().contains("Pan_Asia"));
        assertTrue(a.groups().contains("upgradeable"));
        assertTrue(a.groups().contains("special"));
    }

    @Test
    void modernizationSlotsUniqueFlagsAndAppliesToShape() {
        var mods = result.equipment().modernizations();
        assertEquals(30, mods.stream().filter(m -> m.slot() == null).count(), "slot<0 → null");
        assertEquals(34, mods.stream().filter(m -> Boolean.TRUE.equals(m.unique())).count(), "type==3");
        assertTrue(mods.stream().allMatch(m -> m.triggers() == null));

        EquipmentTable.Modernization neg = result.modernizationByKey().get("PCM001_MainGun_Mod_I");
        assertNotNull(neg);
        assertNull(neg.slot()); // 15.10 raw slot=-1 → 省略
        assertEquals(Boolean.FALSE, neg.unique());
        assertEquals("IDS_TITLE_PCM001_MAINGUN_MOD_I", neg.name());

        EquipmentTable.Modernization unique = result.modernizationByKey().get("PCM044_Special_Mod_I_Republique");
        assertNotNull(unique);
        assertEquals(5, unique.slot());
        assertEquals(Boolean.TRUE, unique.unique());
        assertEquals(List.of("PFSB110_France"), unique.appliesTo().ships());
        assertTrue(unique.appliesTo().shipTypes().isEmpty());
        assertTrue(unique.appliesTo().nations().isEmpty());
        assertTrue(unique.appliesTo().groups().isEmpty());
        assertEquals(List.of("GMShotDelay", "burnTime", "floodTime"), names(unique.modifiers()));
        assertEquals(0.82, mv(unique.modifiers(), "GMShotDelay").value(), 1e-12);

        EquipmentTable.Modernization sub = result.modernizationByKey().get("PCM086_Autonomy_Mod_II");
        assertNotNull(sub);
        assertEquals(List.of("Submarine"), sub.appliesTo().shipTypes());
        assertEquals(List.of(9, 10, 11), sub.appliesTo().tiers());

        for (EquipmentTable.Modernization m : mods) {
            assertNotNull(m.key());
            assertEquals(IdsKeys.modernizationName(m.key()), m.name());
            assertEquals(IdsKeys.modernizationDesc(m.key()), m.description());
            assertEquals(m.key(), m.icon());
            assertNotNull(m.appliesTo());
            assertNotNull(m.appliesTo().ships());
            assertNotNull(m.appliesTo().excludes());
            assertNotNull(m.appliesTo().shipTypes());
            assertNotNull(m.appliesTo().tiers());
            assertNotNull(m.appliesTo().nations());
            assertNotNull(m.appliesTo().groups());
            assertSortedUnique(m.appliesTo().ships());
            assertSortedUnique(m.appliesTo().excludes());
            assertSortedUnique(m.appliesTo().shipTypes());
            assertSortedUnique(m.appliesTo().nations());
            assertSortedUnique(m.appliesTo().groups());
            assertSortedUniqueInts(m.appliesTo().tiers());
            assertValidModifiers(m.modifiers());
        }
    }

    // ────────────────────────────────────────────────────────────────
    // Skill
    // ────────────────────────────────────────────────────────────────

    @Test
    void skillsAreDedupedStandardRepresentatives() {
        var skills = result.equipment().skills();
        assertEquals(82, skills.stream().map(EquipmentTable.Skill::key).distinct().count());
        assertEquals(82, result.skillByKey().size());

        for (EquipmentTable.Skill s : skills) {
            String k = s.key();
            assertEquals(IdsKeys.skillName(k), s.name(), k);
            assertEquals(IdsKeys.skillNameAlt(k), s.nameAlt(), k);
            assertEquals(IdsKeys.skillDesc(k), s.description(), k);
            assertEquals(k, s.icon());
            assertNull(s.tier(), "tier 是网格行，15.10 填 null（points 才是 GameParams tier 消耗）: " + k);
            assertEquals(SPECIES, s.species(), "species = tier map 的键（15.10 六舰种都在）: " + k);
            assertFalse(s.epic(), "代表项选标准版（canBeLearned=true && !isEpic）: " + k);
            assertNotNull(s.points(), k);
            assertValidModifiers(s.modifiers());
            if (s.triggers() != null) {
                assertFalse(s.triggers().isEmpty(), k);
                for (Trigger t : s.triggers()) {
                    assertTrue(Set.of("binary", "stacking", "heat", "healthScaled").contains(t.kind()),
                            k + " bad kind: " + t.kind());
                    assertNotNull(t.key(), k);
                    if (t.descKey() != null) assertTrue(t.descKey().startsWith("IDS_"), k + " descKey: " + t.descKey());
                }
            }
        }

        // 典型技能：nameAlt 与 speciesValues（六舰种不同 → 不归一）。
        EquipmentTable.Skill aura = result.skillByKey().get("AaDamageConstantBubbles");
        assertNotNull(aura);
        assertEquals("IDS_SKILL_AA_DAMAGE_CONSTANT_BUBBLES", aura.name());
        assertEquals("IDS_SKILL_AADAMAGECONSTANTBUBBLES", aura.nameAlt());
        assertEquals("IDS_SKILL_DESC_AA_DAMAGE_CONSTANT_BUBBLES", aura.description());
        assertEquals(4, aura.points());
        assertEquals(List.of("AAAuraDamage", "AABubbleDamage", "dcAlphaDamageMultiplier"), names(aura.modifiers()));
        ModifierValue auraMod = mv(aura.modifiers(), "AAAuraDamage");
        assertNull(auraMod.value());
        assertEquals(Map.of("AirCarrier", 1.1, "Auxiliary", 1.0, "Battleship", 1.15, "Cruiser", 1.25,
                "Destroyer", 1.0, "Submarine", 1.0), auraMod.speciesValues());
        assertEquals(SPECIES, new ArrayList<>(auraMod.speciesValues().keySet()));
        assertEquals(1.25, auraMod.speciesValues().get("Cruiser"), 1e-12);
        assertEquals(List.of(new Trigger("binary", "activeAirDefense", "IDS_SKILL_TRIGGER_ACTIVEAIRDEFENSE")),
                aura.triggers());

        // GmTurn 也是按舰种不同 → speciesValues；无 triggerType → triggers 省略 null。
        EquipmentTable.Skill gmTurn = result.skillByKey().get("GmTurn");
        assertNotNull(gmTurn);
        assertNull(gmTurn.triggers());
        ModifierValue rot = mv(gmTurn.modifiers(), "GMRotationSpeed");
        assertNull(rot.value());
        assertEquals(1.2, rot.speciesValues().get("Battleship"), 1e-12);
        assertEquals(1.15, rot.speciesValues().get("Cruiser"), 1e-12);
        assertEquals(1.0, rot.speciesValues().get("AirCarrier"), 1e-12);

        // 15.10 有 6 个技能带 speciesValues（9 条 modifier）；其余都是标量。
        long skillsWithSpeciesValues = skills.stream()
                .filter(s -> s.modifiers().stream().anyMatch(m -> m.speciesValues() != null)).count();
        assertEquals(6, skillsWithSpeciesValues);
        long speciesValueMods = skills.stream().flatMap(s -> s.modifiers().stream())
                .filter(m -> m.speciesValues() != null).count();
        assertEquals(9, speciesValueMods);
    }

    @Test
    void skillPointsFromGameParamsTierAndSpeciesFromTierKeys() {
        // points 分布：1→13, 2→19, 3→23, 4→27。
        Map<Integer, Long> dist = result.equipment().skills().stream()
                .collect(Collectors.groupingBy(EquipmentTable.Skill::points, TreeMap::new, Collectors.counting()));
        assertEquals(Map.of(1, 13L, 2, 19L, 3, 23L, 4, 27L), dist);

        // 全舰种相同的例子（AaDamageConstantBubbles tier 全 4）→ points=4。
        assertEquals(4, result.skillByKey().get("AaDamageConstantBubbles").points());
        // 按舰种不同（TorpedoReload: Destroyer 3，其余 1/2）→ points=max=3。
        EquipmentTable.Skill torpReload = result.skillByKey().get("TorpedoReload");
        assertEquals(3, torpReload.points());
        assertNull(torpReload.tier());
        // GmTurn: Battleship 2 → max 2。
        assertEquals(2, result.skillByKey().get("GmTurn").points());

        // 独立从原始 GameParams 的 tier map 算 max，与 82 个 points 对齐（PBW100_Cunningham 是标准变体）。
        Map<String, Object> rawSkills = Fields.asMap(index.byName("PBW100_Cunningham").fields().get("Skills"));
        assertNotNull(rawSkills);
        assertEquals(82, rawSkills.size());
        for (EquipmentTable.Skill s : result.equipment().skills()) {
            Map<String, Object> sk = Fields.asMap(rawSkills.get(s.key()));
            assertNotNull(sk, s.key());
            Map<String, Object> tier = Fields.asMap(sk.get("tier"));
            assertNotNull(tier, s.key());
            int max = tier.values().stream().mapToInt(v -> ((Number) v).intValue()).max().orElseThrow();
            assertEquals(max, s.points(), "points=max(tier): " + s.key());
            assertEquals(new ArrayList<>(tier.keySet()).stream().sorted().toList(),
                    tier.keySet().stream().sorted().toList(), s.key());
            assertTrue(tier.keySet().containsAll(SPECIES), s.key());
        }
    }

    @Test
    void skillTriggerMappingCoversBinaryStackingHeatAndHealthScaled() {
        var skills = result.equipment().skills();
        long withTriggers = skills.stream().filter(s -> s.triggers() != null).count();
        assertEquals(21, withTriggers);
        assertEquals(61, skills.size() - withTriggers);
        Map<String, Long> kinds = skills.stream().filter(s -> s.triggers() != null)
                .flatMap(s -> s.triggers().stream())
                .collect(Collectors.groupingBy(Trigger::kind, TreeMap::new, Collectors.counting()));
        assertEquals(Map.of("binary", 16L, "healthScaled", 2L, "heat", 1L, "stacking", 2L), kinds);
        assertTrue(skills.stream().filter(s -> s.triggers() != null).allMatch(s -> s.triggers().size() == 1));

        // heat：AtbaAccuracy，heatInterpolator 非空。
        assertEquals(List.of(new Trigger("heat", "atbaHeat", "IDS_SKILL_TRIGGER_ATBAHEAT")),
                result.skillByKey().get("AtbaAccuracy").triggers());
        // stacking：TriggerBurnGmReload，countToModifier 非空；触发块里的 modifiers 不进 Skill.modifiers。
        EquipmentTable.Skill burnReload = result.skillByKey().get("TriggerBurnGmReload");
        assertEquals(List.of(new Trigger("stacking", "activationOnBurnFlood",
                "IDS_SKILL_TRIGGER_ACTIVATIONONBURNFLOOD")), burnReload.triggers());
        assertTrue(burnReload.modifiers().isEmpty());
        assertEquals(List.of(1, 2, 3, 4, 5, 6),
                burnReload.triggered().stages().stream().map(EquipmentTable.Stage::count).toList());
        assertEquals(0.9, mv(burnReload.triggered().stages().getFirst().modifiers(), "GMShotDelay").value(), 1e-12);
        // stacking：DefenceUw（potentialDamageRatio → 04 §2.5 的 StackingRepeated）。
        EquipmentTable.Skill defenceUw = result.skillByKey().get("DefenceUw");
        assertEquals(List.of(new Trigger("stacking", "potentialDamageRatio",
                "IDS_SKILL_TRIGGER_POTENTIALDAMAGERATIO")), defenceUw.triggers());
        assertTrue(defenceUw.modifiers().isEmpty());

        // binary + triggerDescIds：SubmarineBatteryBurnDown 用 @ + triggerDescIds。
        assertEquals(List.of(new Trigger("binary", "activationOnBattery",
                "IDS_SKILL_SUBMARINE_BATTERY_BURN_DOWN_TRIGGER_DESC")),
                result.skillByKey().get("SubmarineBatteryBurnDown").triggers());
        assertEquals(List.of(new Trigger("binary", "activationOnConsumable",
                "IDS_SKILL_TRIGGER_CONS_RUDDER_TIME_COEFF_TRIGGER_DESC")),
                result.skillByKey().get("TriggerConsRudderTimeCoeff").triggers());
        // binary：entityIsInvisibleTrigger 无 triggerDescIds → 默认 IDS_SKILL_TRIGGER_<TYPE>。
        assertEquals(List.of(new Trigger("binary", "entityIsInvisibleTrigger",
                "IDS_SKILL_TRIGGER_ENTITYISINVISIBLETRIGGER")),
                result.skillByKey().get("TriggerSpeedBb").triggers());

        // healthScaled：顶层 modifiers 有 lastChanceReloadCoefficient*，无 triggerType → key=skill key。
        EquipmentTable.Skill lastChance = result.skillByKey().get("ArmamentReloadAaDamage");
        assertEquals(List.of(new Trigger("healthScaled", "ArmamentReloadAaDamage", null)), lastChance.triggers());
        assertEquals(List.of("lastChanceReloadCoefficient"), names(lastChance.modifiers()));
        assertEquals(0.2, mv(lastChance.modifiers(), "lastChanceReloadCoefficient").value(), 1e-12);
        assertEquals(List.of(new Trigger("healthScaled", "ArmamentReloadSubmarine", null)),
                result.skillByKey().get("ArmamentReloadSubmarine").triggers());

        // uiTreatAsTrigger 但无 triggerType → binary，key=skill key，descKey=null。
        assertEquals(List.of(new Trigger("binary", "SubmarineTorpedoPingDamage", null)),
                result.skillByKey().get("SubmarineTorpedoPingDamage").triggers());

        // 只出现在 LogicTrigger.modifiers 的名字不写进 Skill.modifiers。
        assertFalse(names(result.skillByKey().get("DetectionAiming").modifiers()).contains("priorityTargetEnabled"));
    }

    // ────────────────────────────────────────────────────────────────
    // Signal
    // ────────────────────────────────────────────────────────────────

    @Test
    void signalsAreVisibleSignalFlagsSortedBySortOrder() {
        var signals = result.signals().signals();
        assertEquals(14, signals.size());
        assertEquals(14, signals.stream().map(SignalsTable.Signal::key).distinct().count());
        assertTrue(signals.stream().allMatch(s -> s.key().contains("SignalFlag")));
        assertFalse(result.signalByKey().containsKey("PCEF010_JC_SignalFlag"), "hidden=true 不应输出");
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14),
                signals.stream().map(SignalsTable.Signal::sortOrder).toList());
        assertEquals(List.of("PCEF016_NE7_SignalFlag", "PCEF012_MY6_SignalFlag", "PCEF018_IX_SignalFlag",
                        "PCEF019_JW1_SignalFlag", "PCEF017_VL_SignalFlag", "PCEF006_HY_SignalFlag",
                        "PCEF014_NF_SignalFlag", "PCEF005_SM_SignalFlag", "PCEF007_ID_SignalFlag",
                        "PCEF009_JY2_SignalFlag", "PCEF008_IY_SignalFlag", "PCEF030_CK_SignalFlag",
                        "PCEF028_Smoke_SignalFlag", "PCEF029_Sonar_AirDef_SignalFlag"), keysOfSignals());

        SignalsTable.Signal pcef028 = result.signalByKey().get("PCEF028_Smoke_SignalFlag");
        assertNotNull(pcef028);
        assertEquals(13, pcef028.sortOrder());
        assertEquals("PCEF028_Smoke_SignalFlag", pcef028.icon());
        assertEquals("IDS_PCEF028_SMOKE_SIGNALFLAG", pcef028.name());
        assertEquals("IDS_PCEF028_SMOKE_SIGNALFLAG_DESCRIPTION", pcef028.description());
        assertEquals(List.of("batteryCapacityCoeff", "planeSmokeGeneratorWorkTimeCoeff",
                "smokeGeneratorCapacityCoeff", "smokeGeneratorWorkTimeCoeff"), names(pcef028.modifiers()));
        assertEquals(1.05, mv(pcef028.modifiers(), "batteryCapacityCoeff").value(), 1e-12);
        assertEquals(1.025, mv(pcef028.modifiers(), "smokeGeneratorCapacityCoeff").value(), 1e-12);
        assertEquals(1.1, mv(pcef028.modifiers(), "smokeGeneratorWorkTimeCoeff").value(), 1e-12);
        assertEquals(1.05, mv(pcef028.modifiers(), "planeSmokeGeneratorWorkTimeCoeff").value(), 1e-12);

        SignalsTable.Signal pcef005 = result.signalByKey().get("PCEF005_SM_SignalFlag");
        assertEquals(8, pcef005.sortOrder());
        assertEquals("IDS_PCEF005_SM_SIGNALFLAG", pcef005.name());
        assertEquals(1, pcef005.modifiers().size());
        assertEquals(1.05, mv(pcef005.modifiers(), "speedCoef").value(), 1e-12);

        // 信号旗里的六舰种同值 dict 也归一成标量（PCEF014 ConsumableReloadTime / PCEF016 AAAuraDamage 都是 6 列同值）。
        ModifierValue reload = mv(result.signalByKey().get("PCEF014_NF_SignalFlag").modifiers(), "ConsumableReloadTime");
        assertEquals(0.95, reload.value(), 1e-12);
        assertNull(reload.speciesValues());
        ModifierValue aura = mv(result.signalByKey().get("PCEF016_NE7_SignalFlag").modifiers(), "AAAuraDamage");
        assertEquals(1.05, aura.value(), 1e-12);
        assertNull(aura.speciesValues());

        for (SignalsTable.Signal s : signals) {
            assertEquals(IdsKeys.exteriorName(s.key()), s.name());
            assertEquals(IdsKeys.exteriorDesc(s.key()), s.description());
            assertEquals(s.key(), s.icon());
            assertNotNull(s.sortOrder());
            assertValidModifiers(s.modifiers());
        }
    }

    // ────────────────────────────────────────────────────────────────
    // Talent
    // ────────────────────────────────────────────────────────────────

    @Test
    void talentTokensCollapseBattleGroupVariants() {
        var talents = result.talents().talents();
        assertEquals(33, talents.size());
        assertEquals(TALENT_TOKENS, keysOfTalents());
        assertEquals(33, new HashSet<>(keysOfTalents()).size());
        assertEquals(48, result.commanders().commanders().stream()
                .mapToInt(c -> c.uniqueSkills() == null ? 0 : c.uniqueSkills().size()).sum());
        assertEquals(13, result.commanders().commanders().stream()
                .filter(c -> !c.talents().isEmpty()).count());

        for (TalentsTable.Talent t : talents) {
            assertEquals(IdsKeys.talent(t.key()), t.name());
            assertTrue(t.description().startsWith(t.name() + "_DESCRIPTION_BATTLE_GROUP_"), t.key() + ": " + t.description());
            assertTrue(t.description().endsWith("_REGULAR"), "代表变体优先 REGULAR: " + t.key());
            assertEquals("gui/crew_commander/talents/" + t.key() + ".png", t.icon());
            assertNotNull(t.commander());
            assertTrue(result.commanders().commanders().stream().anyMatch(c -> c.key().equals(t.commander())), t.key());
            assertNotNull(t.modifiers());
            assertFalse(t.modifiers().isEmpty(), "15.10 每个 token 的 base 效果非空: " + t.key());
            assertValidModifiers(t.modifiers());
            assertNotNull(t.triggers(), t.key());
            for (Trigger tr : t.triggers()) {
                assertEquals("binary", tr.kind());
                assertTrue(tr.key().endsWith("Activator"), "activator kind 原样放 key: " + tr.key());
                assertNull(tr.descKey()); // 04 §4.4：descKey 待核 → null
            }
        }
    }

    @Test
    void talentRepresentativeModifiersAndTriggers() {
        TalentsTable.Talent cunningham = result.talentByKey().get("PBW100_3_0_21");
        assertNotNull(cunningham);
        assertEquals("IDS_TALENT_PBW100_3_0_21", cunningham.name());
        assertEquals("IDS_TALENT_PBW100_3_0_21_DESCRIPTION_BATTLE_GROUP_REGULAR", cunningham.description());
        assertEquals("PBW100_Cunningham", cunningham.commander());
        assertEquals("gui/crew_commander/talents/PBW100_3_0_21.png", cunningham.icon());
        assertEquals(List.of("additionalConsumables", "planeAdditionalConsumables", "shipConsumableCapacityCoeff"),
                names(cunningham.modifiers()));
        assertEquals(1.075, mv(cunningham.modifiers(), "shipConsumableCapacityCoeff").value(), 1e-12);
        assertEquals(1.0, mv(cunningham.modifiers(), "additionalConsumables").value(), 1e-12);
        assertEquals(0.0, mv(cunningham.modifiers(), "planeAdditionalConsumables").value(), 1e-12);
        assertEquals(List.of(new Trigger("binary", "RibbonActivator", null)), cunningham.triggers());

        // REGULAR/OPERATIONS 两个变体 → 取 REGULAR 的值（PAW102_1_2 的 GMShotDelay=0.8，不是 OPERATIONS 的 0.85）。
        TalentsTable.Talent halsey = result.talentByKey().get("PAW102_1_2");
        assertEquals("PAW102_Halsey", halsey.commander());
        assertEquals(0.8, mv(halsey.modifiers(), "GMShotDelay").value(), 1e-12);
        assertEquals(0.9, mv(halsey.modifiers(), "GTShotDelay").value(), 1e-12);
        assertEquals(1.0, mv(halsey.modifiers(), "GSShotDelay").value(), 1e-12);
        assertEquals(List.of(new Trigger("binary", "TargetsDamagedActivator", null)), halsey.triggers());

        // 数字字段 + 物种 dict 都按 CrewSkillModifier 口径进 modifiers（workTime / regenerationHPSpeed 等）。
        TalentsTable.Talent kuznetsov = result.talentByKey().get("PRW406_1_1_5_6");
        assertEquals(List.of("regenerationHPSpeed", "regenerationHPSpeedUnits", "shootShift", "workTime"),
                names(kuznetsov.modifiers()));
        assertEquals(0.0035, mv(kuznetsov.modifiers(), "regenerationHPSpeed").value(), 1e-12);
        assertEquals(15.0, mv(kuznetsov.modifiers(), "workTime").value(), 1e-12);
        assertEquals(List.of(new Trigger("binary", "RemainingHealthActivator", null)), kuznetsov.triggers());

        // base 块只有 identity（真实值在 level_N 里）→ 04 §4.4：P3 不展开 level_N，保持 1.0。
        TalentsTable.Talent yamamoto = result.talentByKey().get("PJW018_1_1_2");
        assertEquals(1.0, mv(yamamoto.modifiers(), "GMShotDelay").value(), 1e-12);
        assertEquals(1.0, mv(yamamoto.modifiers(), "GTShotDelay").value(), 1e-12);
        assertEquals(0.0, mv(yamamoto.modifiers(), "regenerationHPSpeed").value(), 1e-12);
        assertEquals(8, yamamoto.modifiers().size());
    }

    // ────────────────────────────────────────────────────────────────
    // Commander
    // ────────────────────────────────────────────────────────────────

    @Test
    void commandersIncludeAllCrewsWithTalentsSkillsAndUniqueSkills() {
        var commanders = result.commanders().commanders();
        assertEquals(670, commanders.size());
        assertEquals(68, commanders.stream().filter(c -> Boolean.TRUE.equals(c.unique())).count());
        assertEquals(48, commanders.stream().filter(c -> c.skills().isEmpty()).count());
        assertEquals(622, commanders.stream().filter(c -> c.skills().size() == 82).count());
        assertEquals(13, commanders.stream().filter(c -> !c.talents().isEmpty()).count());
        assertEquals(0, commanders.stream().filter(c -> c.nation() == null).count());

        for (CommandersTable.Commander c : commanders) {
            assertEquals(IdsKeys.commander(c.key()), c.name());
            assertNotNull(c.nation(), c.key());
            assertNotNull(c.skills());
            assertNotNull(c.talents());
            assertSortedUnique(c.skills());
            assertSortedUnique(c.talents());
            assertNotNull(c.uniqueSkills());
            assertTrue(c.id() > 0, c.key());
            assertTrue(c.key().startsWith(c.index() + "_"), c.key());
            assertNotEquals("default", c.peculiarity(), c.key());
            if (c.skillOverrides() != null) {
                assertFalse(c.skillOverrides().isEmpty(), c.key());
                for (CommandersTable.SkillOverride o : c.skillOverrides()) {
                    assertTrue(c.skills().contains(o.key()), c.key() + " → " + o.key());
                    assertValidModifiers(o.modifiers());
                }
            }
            assertNull(c.icon(), "Crew 数据无 icon 源字段 → 留 null");
            for (String sk : c.skills()) assertTrue(result.skillByKey().containsKey(sk), c.key() + " → " + sk);
            for (String tk : c.talents()) assertTrue(result.talentByKey().containsKey(tk), c.key() + " → " + tk);
            for (CommandersTable.UniqueSkill us : c.uniqueSkills()) {
                assertNotNull(us.key());
                assertNotNull(us.modifiers());
                assertValidModifiers(us.modifiers());
                assertNotNull(us.trigger(), c.key() + "/" + us.key());
                assertTrue(us.trigger().endsWith("Activator"), us.trigger());
                assertEquals(us.trigger(), us.activation().type());
                assertTrue(c.talents().contains(us.talent()), c.key() + " → " + us.talent());
            }
        }

        CommandersTable.Commander jenkins = commanders.stream()
                .filter(c -> c.key().equals("PAW002_Jenkins")).findFirst().orElseThrow();
        assertEquals("IDS_PAW002_JENKINS", jenkins.name());
        assertEquals("USA", jenkins.nation());
        assertEquals(Boolean.FALSE, jenkins.unique());
        assertEquals(82, jenkins.skills().size());
        assertTrue(jenkins.talents().isEmpty());
        assertTrue(jenkins.uniqueSkills().isEmpty());

        CommandersTable.Commander cunningham = commanders.stream()
                .filter(c -> c.key().equals("PBW100_Cunningham")).findFirst().orElseThrow();
        assertEquals("IDS_PBW100_CUNNINGHAM", cunningham.name());
        assertEquals("United_Kingdom", cunningham.nation());
        assertEquals(Boolean.TRUE, cunningham.unique());
        assertEquals(List.of("PBW100_1_2", "PBW100_2_8_15", "PBW100_3_0_21"), cunningham.talents());
        assertEquals(5, cunningham.uniqueSkills().size());
        assertEquals("UniqueSkillTriggerFireFloodDamage", cunningham.uniqueSkills().get(0).key());
        assertEquals("DamageDoneActivator", cunningham.uniqueSkills().get(0).trigger());
        assertEquals(0.9, mv(cunningham.uniqueSkills().get(0).modifiers(), "GMShotDelay").value(), 1e-12);
        assertEquals("UniqueSkillTriggerRibbonFrag1", cunningham.uniqueSkills().get(3).key());
        assertEquals("RibbonActivator", cunningham.uniqueSkills().get(3).trigger());
        assertEquals(82, cunningham.skills().size());
        assertEquals(List.of("ConsumablesReload", "PlanesDefenseDamageConstant"),
                cunningham.skillOverrides().stream().map(CommandersTable.SkillOverride::key).toList());
        // 第二条天赋分两档：第 2 档是 1.02 × 1.02941，累计 1.05
        CommandersTable.UniqueSkill flood = cunningham.uniqueSkills().get(1);
        assertEquals(2, flood.levels().size());
        assertEquals(Map.of("requiredCount", 4.0), flood.levels().get(1).activation());
        assertEquals(1.02941, mv(flood.levels().get(1).modifiers(), "speedCoef").value(), 1e-12);
        assertEquals(1.05, mv(flood.levels().get(1).totals(), "speedCoef").value(), 1e-12);

        CommandersTable.Commander halsey = commanders.stream()
                .filter(c -> c.key().equals("PAW102_Halsey")).findFirst().orElseThrow();
        assertEquals(List.of("PAW102_1_2", "PAW102_2_8"), halsey.talents());
        assertEquals(4, halsey.uniqueSkills().size());
        assertEquals(Boolean.TRUE, halsey.unique());
    }

    @Test
    void commanderTalentReferencesAreConsistent() {
        Set<String> union = result.commanders().commanders().stream()
                .flatMap(c -> c.talents().stream()).collect(Collectors.toSet());
        assertEquals(new TreeSet<>(TALENT_TOKENS), new TreeSet<>(union));
        assertEquals(new TreeSet<>(result.talentByKey().keySet()), new TreeSet<>(union));
        Map<String, CommandersTable.Commander> byKey = new HashMap<>();
        for (var c : result.commanders().commanders()) byKey.put(c.key(), c);
        for (TalentsTable.Talent t : result.talents().talents()) {
            CommandersTable.Commander owner = byKey.get(t.commander());
            assertNotNull(owner, "talent owner missing: " + t.key() + " → " + t.commander());
            assertTrue(owner.talents().contains(t.key()), t.key() + " not in " + owner.key() + ".talents");
            assertTrue(owner.unique(), t.key() + " owner is not unique");
        }
    }

    // ────────────────────────────────────────────────────────────────
    // parseModifiers
    // ────────────────────────────────────────────────────────────────

    /** 乱序插入的六舰种 dict，方便验证输出 key 顺序。 */
    static Map<String, Object> speciesMap(Object... six) {
        if (six.length != 6) throw new IllegalArgumentException("need 6 values");
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        // 故意打乱插入顺序：Cruiser, Destroyer, AirCarrier, Submarine, Battleship, Auxiliary
        m.put("Cruiser", six[3]);
        m.put("Destroyer", six[4]);
        m.put("AirCarrier", six[0]);
        m.put("Submarine", six[5]);
        m.put("Battleship", six[2]);
        m.put("Auxiliary", six[1]);
        return m;
    }

    @Test
    void parseModifiersNormalizesScalarsSpeciesAndExcludesControls() {
        LinkedHashMap<String, Object> raw = new LinkedHashMap<>();
        raw.put("GMShotDelay", 0.88);
        raw.put("healthPerLevel", 1000L);
        raw.put("GMRotationSpeed", speciesMap(0.87, 0.87, 0.87, 0.87, 0.87, 0.87)); // 六列全等 → value
        raw.put("GMSigmaCount", speciesMap(0.9, 0.9, 0.8, 0.8, 0.8, 0.9)); // 有差异 → speciesValues
        raw.put("reloadFactor", 0.925);
        raw.put("excludedConsumables", List.of("crashCrew", "regenCrew")); // 控制键：不是 modifier
        raw.put("futureUnknownName", 0.5);
        raw.put("anotherUnknown", 1.2);
        raw.put("badBool", true);
        raw.put("badList", List.of(1, 2));
        raw.put("emptyDict", Map.of());
        raw.put("nanValue", Double.NaN);
        raw.put("badText", "x");

        Set<String> unknown = new TreeSet<>();
        List<ModifierValue> mods = OptionExtractor.parseModifiers(raw, catalog, unknown);

        // 按 name 升序（大写在前），坏值跳过、控制键跳过。
        assertEquals(List.of("GMRotationSpeed", "GMShotDelay", "GMSigmaCount", "anotherUnknown",
                "futureUnknownName", "healthPerLevel", "reloadFactor"), names(mods));
        // unknown 是按「见到的名字」审计的（在值校验之前）：坏值的未知 key 也记，但坏值不进输出。
        assertEquals(List.of("anotherUnknown", "badBool", "badList", "badText", "emptyDict",
                "futureUnknownName", "nanValue"), new ArrayList<>(unknown));
        assertFalse(unknown.contains("excludedConsumables"));
        assertFalse(names(mods).contains("excludedConsumables"));
        assertFalse(names(mods).contains("badBool"));
        assertFalse(names(mods).contains("badList"));
        assertFalse(names(mods).contains("emptyDict"));
        assertFalse(names(mods).contains("nanValue"));
        assertFalse(names(mods).contains("badText"));
        assertValidModifiers(mods);

        ModifierValue shot = mv(mods, "GMShotDelay");
        assertEquals(0.88, shot.value(), 1e-12);
        assertNull(shot.speciesValues());
        assertEquals(1000.0, mv(mods, "healthPerLevel").value(), 1e-12);
        assertEquals(0.925, mv(mods, "reloadFactor").value(), 1e-12);

        ModifierValue equalSix = mv(mods, "GMRotationSpeed");
        assertEquals(0.87, equalSix.value(), 1e-12);
        assertNull(equalSix.speciesValues());

        ModifierValue differing = mv(mods, "GMSigmaCount");
        assertNull(differing.value());
        assertEquals(SPECIES, new ArrayList<>(differing.speciesValues().keySet())); // 固定舰种顺序，不随输入乱序
        assertEquals(0.9, differing.speciesValues().get("AirCarrier"), 1e-12);
        assertEquals(0.8, differing.speciesValues().get("Cruiser"), 1e-12);
        assertEquals(0.9, differing.speciesValues().get("Submarine"), 1e-12);

        // 缺列：不归一成标量、不补 1.0；只写存在的列（该船缺列 → 外部折叠时跳过）。
        LinkedHashMap<String, Object> missing = new LinkedHashMap<>(speciesMap(0.9, 0.9, 0.8, 0.8, 0.8, 0.9));
        missing.remove("AirCarrier");
        List<ModifierValue> missMods = OptionExtractor.parseModifiers(Map.of("GMSigmaCount", missing), catalog, null);
        assertEquals(1, missMods.size());
        assertNull(missMods.get(0).value());
        assertFalse(missMods.get(0).speciesValues().containsKey("AirCarrier"));
        assertEquals(5, missMods.get(0).speciesValues().size());

        // 空 / 非 dict 输入 → 空表，不抛异常。
        assertEquals(List.of(), OptionExtractor.parseModifiers(null, catalog, null));
        assertEquals(List.of(), OptionExtractor.parseModifiers(Map.of(), catalog, null));
        assertEquals(List.of(), OptionExtractor.parseModifiers("not-a-map", catalog, null));
        assertDoesNotThrow(() -> OptionExtractor.parseModifiers(Map.of("GMShotDelay", true), catalog, null));
    }

    @Test
    void parseModifiersAcceptsRawObjectAndRejectsBadValues() {
        RawObject ro = new RawObject("GameParams.GPData");
        ro.fields().put("GMShotDelay", 0.88);
        ro.fields().put("healthPerLevel", 1000L);
        ro.fields().put("excludedConsumables", List.of("crashCrew"));

        Set<String> unknown = new TreeSet<>();
        List<ModifierValue> viaRaw = OptionExtractor.parseModifiers(ro, catalog, unknown);
        List<ModifierValue> viaMap = OptionExtractor.parseModifiers(
                Map.of("GMShotDelay", 0.88, "healthPerLevel", 1000L), catalog, null);
        assertEquals(viaMap, viaRaw);
        assertEquals(List.of("GMShotDelay", "healthPerLevel"), names(viaRaw));
        assertTrue(unknown.isEmpty());

        // 未知名字即使值坏也应被审计到（名字见到就算）；坏值本身不进输出。
        Set<String> u2 = new TreeSet<>();
        List<ModifierValue> bad = assertDoesNotThrow(() -> OptionExtractor.parseModifiers(
                Map.of("unknownBadValue", true, "nanValue", Double.NaN, "GMShotDelay", 1.0), catalog, u2));
        assertEquals(List.of("GMShotDelay"), names(bad));
        assertEquals(List.of("nanValue", "unknownBadValue"), new ArrayList<>(u2));
    }

    @Test
    void parseModifiersMatchesExtractedRealOptions() {
        // Modernization raw modifiers → 与提取结果一致（RawObject 输入）。
        Param pcm = index.byName("PCM013_MainGun_Mod_III");
        assertNotNull(pcm);
        assertEquals(result.modernizationByKey().get("PCM013_MainGun_Mod_III").modifiers(),
                OptionExtractor.parseModifiers(pcm.fields().get("modifiers"), catalog, new TreeSet<>()));

        // 技能：PBW100_Cunningham 的 AaDamageConstantBubbles 是标准版 → 与 representative 相同。
        Map<String, Object> pbwSkills = Fields.asMap(index.byName("PBW100_Cunningham").fields().get("Skills"));
        Map<String, Object> auraRaw = Fields.asMap(pbwSkills.get("AaDamageConstantBubbles"));
        assertNotNull(auraRaw);
        List<ModifierValue> auraMods = OptionExtractor.parseModifiers(auraRaw.get("modifiers"), catalog, new TreeSet<>());
        assertEquals(result.skillByKey().get("AaDamageConstantBubbles").modifiers(), auraMods);
        ModifierValue aura = mv(auraMods, "AAAuraDamage");
        assertNotNull(aura.speciesValues());
        assertEquals(1.25, aura.speciesValues().get("Cruiser"), 1e-12);

        // 信号旗。
        Param pcef = index.byName("PCEF028_Smoke_SignalFlag");
        assertNotNull(pcef);
        assertEquals(result.signalByKey().get("PCEF028_Smoke_SignalFlag").modifiers(),
                OptionExtractor.parseModifiers(pcef.fields().get("modifiers"), catalog, new TreeSet<>()));
    }

    // ────────────────────────────────────────────────────────────────
    // unknownModifiers 审计
    // ────────────────────────────────────────────────────────────────

    @Test
    void unknownModifiersAuditIsCompleteAndSorted() {
        Set<String> emitted = new TreeSet<>();
        for (var m : result.equipment().modernizations()) for (var v : m.modifiers()) emitted.add(v.name());
        for (var s : result.equipment().skills()) for (var v : s.modifiers()) emitted.add(v.name());
        for (var s : result.signals().signals()) for (var v : s.modifiers()) emitted.add(v.name());
        for (var t : result.talents().talents()) for (var v : t.modifiers()) emitted.add(v.name());

        // 15.10 的全部名字都登记了：选项里没有漏网的，审计结果为空。
        assertEquals(List.of(), catalog.unknown(emitted));
        assertEquals(List.of(), result.unknownModifiers());
        assertTrue(emitted.containsAll(NEW_IN_15_10), () -> "emitted=" + emitted);
        assertTrue(Collections.disjoint(emitted, SWITCHES_15_10), "开关只出现在 LogicTrigger.modifiers");
        for (String n : SWITCHES_15_10) {
            assertTrue(catalog.known(n), n);
            assertNull(catalog.meta(n), n + " 是开关，不该有折叠规则");
        }

        // 审计仍然有效：目录里拿掉一个名字，它必须重新出现在 unknownModifiers 里。
        assertEquals(List.of("brandNewModifier"), catalog.unknown(List.of("brandNewModifier", "GMShotDelay")));
        assertFalse(result.unknownModifiers().contains("workTime")); // MODIFIER_SETTINGS 里认识
        assertTrue(catalog.known("workTime"));
    }

    // ────────────────────────────────────────────────────────────────
    // isModApplicable
    // ────────────────────────────────────────────────────────────────

    static Ship ship(String name) {
        Param p = index.byName(name);
        assertNotNull(p, "ship param missing: " + name);
        return ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
    }

    static EquipmentTable.Modernization synthetic(AppliesTo a) {
        return new EquipmentTable.Modernization("SYNTHETIC", null, null, null, null, false, a, List.of(), null);
    }

    @Test
    void isModApplicableFollowsClientSemantics() {
        Ship gearing = ship("PASD013_Gearing_1945");
        assertEquals(10, gearing.tier());
        assertEquals("Destroyer", gearing.species());
        assertEquals("USA", gearing.nation());
        assertEquals("upgradeable", gearing.group());

        EquipmentTable.Modernization pcm013 = result.modernizationByKey().get("PCM013_MainGun_Mod_III");
        assertTrue(OptionExtractor.isModApplicable(gearing, pcm013), "Gearing: tier10/DD/USA/upgradeable");
        assertTrue(OptionExtractor.isModApplicable(ship("PZSC719_Tianjin"), pcm013), "tier9 cruiser special Pan_Asia");
        // tier 不匹配（Nagato tier 7）→ false。
        assertFalse(OptionExtractor.isModApplicable(ship("PJSB010_Nagato_1944"), pcm013), "Nagato tier 7");
        // excludes 优先：Schlieffen 其余条件本来都匹配（tier10/BB/Germany/coopOnly）。
        assertFalse(OptionExtractor.isModApplicable(ship("PGSB920_Schlieffen"), pcm013), "Schlieffen excluded");
        // inShips 覆盖 tier：Arkansas tier 4 但 ships 里点名 → true。
        assertTrue(OptionExtractor.isModApplicable(ship("PASB013_Arkansas_1912"), pcm013), "in ships overrides tier");

        // 所有条件列表为空、只有 ships → 只有点名的船适用（空列表不是全匹配）。
        EquipmentTable.Modernization pcm044 = result.modernizationByKey().get("PCM044_Special_Mod_I_Republique");
        assertTrue(OptionExtractor.isModApplicable(ship("PFSB110_France"), pcm044));
        assertFalse(OptionExtractor.isModApplicable(gearing, pcm044));
        assertFalse(OptionExtractor.isModApplicable(ship("PJSB010_Nagato_1944"), pcm044));

        // null 防御。
        assertFalse(OptionExtractor.isModApplicable(null, pcm013));
        assertFalse(OptionExtractor.isModApplicable(gearing, null));
    }

    @Test
    void isModApplicableSyntheticBoundaries() {
        Ship gearing = ship("PASD013_Gearing_1945");
        AppliesTo allEmpty = new AppliesTo(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        // 全部空 → 谁都不适用（不是全匹配）。
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(allEmpty)));

        // ships 点名 → 覆盖其它空条件。
        AppliesTo onlyShip = new AppliesTo(List.of("PASD013_Gearing_1945"), List.of(), List.of(),
                List.of(), List.of(), List.of());
        assertTrue(OptionExtractor.isModApplicable(gearing, synthetic(onlyShip)));
        assertFalse(OptionExtractor.isModApplicable(ship("PASB013_Arkansas_1912"), synthetic(onlyShip)));

        // excludes 优先于 inShips。
        AppliesTo excludedEvenInShips = new AppliesTo(List.of("PASD013_Gearing_1945"),
                List.of("PASD013_Gearing_1945"), List.of(), List.of(), List.of(), List.of());
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(excludedEvenInShips)));

        // 每个条件单独缺 / 不匹配 → 落到 inShips（这里是 false）。
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(new AppliesTo(
                List.of(), List.of(), List.of("Destroyer"), List.of(10), List.of("USA"), List.of()))),
                "group 空 → inShips false");
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(new AppliesTo(
                List.of(), List.of(), List.of("Destroyer"), List.of(10), List.of("Japan"), List.of("upgradeable")))),
                "nation 不匹配 → inShips false");
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(new AppliesTo(
                List.of(), List.of(), List.of("Battleship"), List.of(10), List.of("USA"), List.of("upgradeable")))),
                "shiptype 不匹配 → inShips false");
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(new AppliesTo(
                List.of(), List.of(), List.of("Destroyer"), List.of(9), List.of("USA"), List.of("upgradeable")))),
                "tier 不匹配 → false");

        // 全部匹配 → true。
        AppliesTo allMatch = new AppliesTo(List.of(), List.of(), List.of("Destroyer"), List.of(10),
                List.of("USA"), List.of("upgradeable"));
        assertTrue(OptionExtractor.isModApplicable(gearing, synthetic(allMatch)));

        // ships 覆盖 group 不匹配（inShips=true 直接返回 true）。
        AppliesTo inShipsOverridesGroup = new AppliesTo(List.of("PASD013_Gearing_1945"), List.of(),
                List.of("Battleship"), List.of(10), List.of("USA"), List.of("upgradeable"));
        assertTrue(OptionExtractor.isModApplicable(gearing, synthetic(inShipsOverridesGroup)));

        // null 数组按空处理（不 NPE，也不是全匹配）。
        assertFalse(OptionExtractor.isModApplicable(gearing, synthetic(
                new AppliesTo(null, null, null, null, null, null))));
    }

    // ────────────────────────────────────────────────────────────────
    // 确定性 / 不可变
    // ────────────────────────────────────────────────────────────────

    @Test
    void extractionIsDeterministicAndImmutable() {
        OptionExtractor.Result again = OptionExtractor.extract(index, catalog);
        assertEquals(result.equipment(), again.equipment());
        assertEquals(result.signals(), again.signals());
        assertEquals(result.talents(), again.talents());
        assertEquals(result.commanders(), again.commanders());
        assertEquals(result.unknownModifiers(), again.unknownModifiers());
        assertEquals(result.modernizationByKey(), again.modernizationByKey());
        assertEquals(result.skillByKey(), again.skillByKey());
        assertEquals(result.signalByKey(), again.signalByKey());
        assertEquals(result.talentByKey(), again.talentByKey());

        assertThrows(UnsupportedOperationException.class, () -> result.unknownModifiers().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> result.equipment().modernizations().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.equipment().skills().add(null));
        assertThrows(UnsupportedOperationException.class, () -> result.signals().signals().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.talents().talents().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.commanders().commanders().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.modernizationByKey().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.skillByKey().put("x", null));
        assertThrows(UnsupportedOperationException.class, () -> result.signalByKey().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.talentByKey().clear());

        ModifierValue aura = mv(result.skillByKey().get("AaDamageConstantBubbles").modifiers(), "AAAuraDamage");
        assertNotNull(aura.speciesValues());
        assertThrows(UnsupportedOperationException.class, () -> aura.speciesValues().put("x", 1.0));
        assertThrows(UnsupportedOperationException.class, () -> aura.speciesValues().remove("Cruiser"));
        assertThrows(UnsupportedOperationException.class, () ->
                result.modernizationByKey().get("PCM013_MainGun_Mod_III").modifiers().clear());
    }

    @Test
    void skillTraitsExposeTheNonNumericControlFields() {
        EquipmentTable.Skill reload = result.skillByKey().get("ConsumablesReload");
        assertNotNull(reload.traits());
        assertEquals(List.of("crashCrew", "regenCrew"), reload.traits().reloadExcludedConsumables());
        assertNull(reload.traits().mergesFireZones());
        assertEquals(List.of("reloadFactor"), names(reload.modifiers()));

        EquipmentTable.Skill fire = result.skillByKey().get("DefenceFireProbability");
        assertNotNull(fire.traits());
        assertEquals(Boolean.TRUE, fire.traits().mergesFireZones());
        assertNull(fire.traits().reloadExcludedConsumables());

        // 只有这两个技能带 traits；其余省略（null）。
        assertEquals(2, result.equipment().skills().stream().filter(s -> s.traits() != null).count());
    }

    // ────────────────────────────────────────────────────────────────
    // 小工具
    // ────────────────────────────────────────────────────────────────

    static List<String> keysOfModernizations() {
        return result.equipment().modernizations().stream().map(EquipmentTable.Modernization::key).toList();
    }

    static List<String> keysOfSkills() {
        return result.equipment().skills().stream().map(EquipmentTable.Skill::key).toList();
    }

    static List<String> keysOfSignals() {
        return result.signals().signals().stream().map(SignalsTable.Signal::key).toList();
    }

    static List<String> keysOfTalents() {
        return result.talents().talents().stream().map(TalentsTable.Talent::key).toList();
    }

    static List<String> keysOfCommanders() {
        return result.commanders().commanders().stream().map(CommandersTable.Commander::key).toList();
    }

    static List<String> names(List<ModifierValue> mods) {
        return mods.stream().map(ModifierValue::name).toList();
    }

    static ModifierValue mv(List<ModifierValue> mods, String name) {
        return mods.stream().filter(m -> name.equals(m.name())).findFirst()
                .orElseThrow(() -> new AssertionError("modifier not found: " + name + " in " + names(mods)));
    }

    static void assertSorted(List<String> list) {
        List<String> sorted = new ArrayList<>(list);
        Collections.sort(sorted);
        assertEquals(sorted, list, "not sorted");
    }

    static void assertSortedUnique(List<String> list) {
        List<String> sorted = new ArrayList<>(list);
        Collections.sort(sorted);
        assertEquals(sorted, list, "not sorted");
        assertEquals(new HashSet<>(list).size(), list.size(), "duplicates: " + list);
    }

    static void assertSortedUniqueInts(List<Integer> list) {
        List<Integer> sorted = new ArrayList<>(list);
        Collections.sort(sorted);
        assertEquals(sorted, list, "not sorted");
        assertEquals(new HashSet<>(list).size(), list.size(), "duplicates: " + list);
    }

    /** modifier 列表不变量：name 升序、value 与 speciesValues 二选一、有限、六列同值必须归一成 value。 */
    static void assertValidModifiers(List<ModifierValue> mods) {
        assertNotNull(mods);
        List<String> ns = names(mods);
        assertSorted(ns);
        for (ModifierValue mv : mods) {
            assertNotNull(mv.name());
            assertFalse(mv.name().isBlank());
            assertNotEquals("excludedConsumables", mv.name());
            boolean hasValue = mv.value() != null;
            boolean hasSpecies = mv.speciesValues() != null && !mv.speciesValues().isEmpty();
            assertTrue(hasValue ^ hasSpecies, "value/speciesValues must be exclusive: " + mv.name());
            if (hasValue) {
                assertTrue(Double.isFinite(mv.value()), mv.name());
            } else {
                for (double v : mv.speciesValues().values()) assertTrue(Double.isFinite(v), mv.name());
                if (mv.speciesValues().size() == SPECIES.size() && mv.speciesValues().keySet().containsAll(SPECIES)) {
                    // 六列齐全时，全相等必须已经归一成标量 value → 走到 speciesValues 的六列必须不全相等。
                    assertNotEquals(1, new HashSet<>(mv.speciesValues().values()).size(),
                            "all six equal must normalize to scalar value: " + mv.name());
                }
            }
        }
    }
}
