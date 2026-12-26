package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.AppliesTo;
import com.shinoaki.wowsreplay.shipdata.emit.CommandersTable;
import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierValue;
import com.shinoaki.wowsreplay.shipdata.emit.SignalsTable;
import com.shinoaki.wowsreplay.shipdata.emit.TalentsTable;
import com.shinoaki.wowsreplay.shipdata.emit.Trigger;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * P3 选项提取（04 文档 §3 / §4）：GameParamsIndex → emit 的 options 表 + key 查找表 + unknown 审计。
 *
 * <p>产出的 5 张表：{@code equipment}（Modernization + Skill）、{@code signals}、{@code talents}、
 * {@code commanders}；不写文件、不含 {@code skill-grid} / {@code tech-tree}（P4 / task-11 负责）。
 * 所有数组稳定排序：modernizations/skills/commanders/talents 按 key，signals 按 (sortOrder, key)，
 * {@code modifiers[]} 按 name；{@code unknownModifiers} 去重排序。</p>
 *
 * <h2>15.10 实测（GameParams.data 13533378）</h2>
 * <ul>
 *   <li>Modernization 136 条（slot=-1 的 30 条 → {@code slot=null}；type=3 的 34 条 → unique=true；
 *       322 个 modifier：291 个标量 + 31 个六舰种全相等的 dict → 全部归一成标量 {@code value}）。</li>
 *   <li>Crew 670 条 → 82 个 distinct skill key（每个 key 出现 622 次：48 个 Crew 的 Skills 为空）；
 *       canBeLearned 有 true/false 两种、20 个 key 带 isEpic=true 的「强化版」，同一 key 的变异体
 *       有不同 modifiers 值 → 去重时选「可学习且非 epic」的标准版（见 {@link #skillScore}）；
 *       13 个 key 的 tier 因舰种而异 → points=max。tier 六舰种键全有值 → 82 条的 species 都是六类全出
 *       （真正的「哪类能学」在 skill-grid，P4；本类不填 Skill.tier）。</li>
 *   <li>Exterior 中 name 含 SignalFlag 的 15 个，hidden=true 的 1 个 → 14 个信号旗。</li>
 *   <li>Crew.UniqueSkills 非空 13 个 Crew，共 48 个条目；按 &lt;crew.index&gt;_&lt;sortIndex&gt;_&lt;sorted uniqueType&gt;
 *       归并成 33 个客户端 talent token（15 个 token 有 BATTLE_GROUP_REGULAR + OPERATIONS 两个变体，
 *       与旧站 talents.json 的 33 个 token 一致）→ 每个 token 一条 Talent，代表变体优先 REGULAR。</li>
 *   <li>Commanders = 670 个 Crew（含 5 个 isTemplate；不按模板过滤，05 没要求筛）。</li>
 * </ul>
 *
 * <h2>与 04 的取舍（详见类内注释）</h2>
 * <ul>
 *   <li>{@code Skill.tier} 固定 null；{@code points} = GameParams tier 按舰种值：全相同 → 该值，不同 → max
 *       （15.10 tier map 六舰种键全有值，1–4；不是格位行）。</li>
 *   <li>SignalFlag 15.10 没有 title 字段 → name/description 用 {@link IdsKeys#exteriorName}/{@link IdsKeys#exteriorDesc}
 *       （与旧站前端 Ur/Wr 的键规律一致；Lead 指示优先于 04 §4.3 的「无 title 省略」）。</li>
 *   <li>Talent key = 客户端翻译键 token（04 §4.4）；name=IDS_TALENT_&lt;token&gt;；description 按
 *       wows-toolkit commanders.rs:667 的规律 {@code IDS_TALENT_<token>_DESCRIPTION_BATTLE_GROUP_REGULAR|OPERATIONS}
 *       （EVERY 也取 REGULAR，同参考实现的 talent_condition）。</li>
 *   <li>Talent.modifiers = 各 effect 块「base 值」：数字字段 + 物种 dict 字段 + 嵌套 modifiers dict
 *       （对齐 wows-toolkit provider.rs:688 talent_effect_values 的 CrewSkillModifier 口径）；
 *       {@code level_N} 不展开（04 §4.4），只参与 unknown 审计。因此部分 15.10 天赋 base 为 1.0/0.0，
 *       真实值在 level_1/2 里，留给 P5。</li>
 *   <li>同 token 多 battleGroup 变体：只出一条 Talent（契约没有 battleGroup；旧站 talents.json 也是按 token），
 *       取 REGULAR 变体（无 REGULAR 再 EVERY）；OPERATIONS 的差异值 P3 不表达。</li>
 *   <li>unknownModifiers 是「全量审计」：全部 Modernization、全部 Crew.Skills 出现（含 canBeLearned=false /
 *       epic 变体）、全部 LogicTrigger / countToModifier / firstTimeModifiers 里的 modifier、全部 SignalFlag
 *       （含 hidden）、全部 UniqueSkills 变体（含 level_N）→ catalog.unknown，去重排序。
 *       15.10 实测 17 个 = 11 个来自输出的 modifiers + 6 个只出现在 LogicTrigger.modifiers 的
 *       （artilleryAlertEnabled / fireResistanceEnabled / nearEnemyIntuitionEnabled / nearRLSEnabled /
 *       priorityTargetEnabled / softCriticalEnabled）。Talent 的数值字段（workTime、regenerationHPSpeed…）
 *       本来就在 MODIFIER_SETTINGS 里，按 CrewSkillModifier 口径收进 Talent.modifiers，不算 unknown。</li>
 *   <li>Commander：key=Crew 内部名；name=IDS_&lt;KEY&gt;（原始 IDS key）；nation=typeinfo.nation（空则 ships.nation[0]）；
 *       unique=CrewPersonality.isUnique（68）；skills=Skills 的 key 升序；talents=该 Crew 的 token 升序
 *       （13 个 Crew 有）；uniqueSkills=原始的 48 个 UniqueSkills 条目（key=条目名如
 *       UniqueSkillTriggerRibbonFrag1；trigger=activator type；modifiers=base 效果；levels=level_N 覆盖）；
 *       skillOverrides=和标准版技能数值不同的（强化技能）；只有 canBeLearned 不同的不算；icon 源数据没有 → null。</li>
 * </ul>
 */
public final class OptionExtractor {

    /** 舰种固定顺序（也用于 speciesValues 的 key 顺序；15.10 dict 的 pickle 顺序不稳定）。 */
    private static final List<String> SPECIES_ORDER =
            List.of("AirCarrier", "Auxiliary", "Battleship", "Cruiser", "Destroyer", "Submarine");
    private static final Set<String> SPECIES_SET = Set.copyOf(SPECIES_ORDER);

    /** modifier dict 里的同级控制键，不是 modifier 名（04 §2.3）。 */
    private static final String EXCLUDED_CONSUMABLES = "excludedConsumables";
    /** 信号旗实体的名字标记（04 §4.3）。 */
    private static final String SIGNAL_FLAG_MARKER = "SignalFlag";
    /** healthScaled reload 动态 modifier 名的前缀（04 §2.5 / §3.3）。 */
    private static final String LAST_CHANCE_RELOAD_PREFIX = "lastChanceReloadCoefficient";
    private static final String SKILL_TRIGGER_IDS_PREFIX = "IDS_SKILL_TRIGGER_";
    private static final String TALENT_ICON_DIR = "gui/crew_commander/talents/";
    private static final Set<String> TALENT_CONTROL_KEYS = Set.of(
            "uniqueType", "fakeUniqueType", "useShipTierAsWorkTime", "scaleRegenWithShipTier",
            "ignoreRegenLimit", "modifiers", "buffParamsId");
    private static final String BATTLE_GROUP_OPERATIONS = "BATTLE_GROUP_OPERATIONS";
    private static final String BATTLE_GROUP_REGULAR = "BATTLE_GROUP_REGULAR";
    private static final String BATTLE_GROUP_EVERY = "BATTLE_GROUP_EVERY";
    /** 同 token 多变体时的代表选择顺序（15.10 只在 REGULAR+OPERATIONS 之间选）。 */
    private static final List<String> BATTLE_GROUP_PREFERENCE =
            List.of(BATTLE_GROUP_REGULAR, BATTLE_GROUP_EVERY, BATTLE_GROUP_OPERATIONS);
    /** 04 §2.5 的 StackingRepeated 触发类型；§3.3 的 countToModifier 规则之外按语义补的 stacking。 */
    private static final String STACKING_REPEATED_TRIGGER = "potentialDamageRatio";

    private OptionExtractor() {
    }

    /**
     * 一次全量提取的结果（不可变）。
     *
     * @param equipment           {@code meta/equipment.json}（Modernization + Skill）
     * @param signals             {@code meta/signals.json}
     * @param talents             {@code meta/talents.json}
     * @param commanders          {@code meta/commanders.json}
     * @param unknownModifiers    全量审计：catalog 未登记的 modifier 名（去重、排序、不可变）
     * @param modernizationByKey  key → Modernization（与 {@code equipment.modernizations()} 同序）
     * @param skillByKey          key → Skill（与 {@code equipment.skills()} 同序）
     * @param signalByKey         key → Signal（与 {@code signals.signals()} 同序）
     * @param talentByKey         key → Talent（与 {@code talents.talents()} 同序）
     */
    public record Result(EquipmentTable equipment, SignalsTable signals, TalentsTable talents,
                         CommandersTable commanders, List<String> unknownModifiers,
                         Map<String, EquipmentTable.Modernization> modernizationByKey,
                         Map<String, EquipmentTable.Skill> skillByKey,
                         Map<String, SignalsTable.Signal> signalByKey,
                         Map<String, TalentsTable.Talent> talentByKey) {

        public Result {
            equipment = Objects.requireNonNull(equipment, "equipment");
            signals = Objects.requireNonNull(signals, "signals");
            talents = Objects.requireNonNull(talents, "talents");
            commanders = Objects.requireNonNull(commanders, "commanders");
            TreeSet<String> sortedUnknown = new TreeSet<>();
            if (unknownModifiers != null) {
                for (String name : unknownModifiers) {
                    if (name != null && !name.isBlank()) sortedUnknown.add(name);
                }
            }
            unknownModifiers = sortedUnknown.isEmpty() ? List.of() : List.copyOf(sortedUnknown);
            modernizationByKey = immutableMap(modernizationByKey);
            skillByKey = immutableMap(skillByKey);
            signalByKey = immutableMap(signalByKey);
            talentByKey = immutableMap(talentByKey);
        }
    }

    /**
     * 技能的非数值控制项（数据源 → {@code equipment.skills[].traits}）：
     * {@code excludedConsumables}（{@code reloadFactor} 不作用的消耗品类型）与
     * {@code fireResistanceEnabled}（防火专家：起火点减 1）。都没有 → null（字段省略）。
     */
    static EquipmentTable.SkillTraits skillTraits(Map<String, Object> skill) {
        Map<String, Object> modifiers = Fields.asMap(skill.get("modifiers"));
        if (modifiers == null) return null;
        Set<String> excluded = new TreeSet<>();
        List<Object> raw = Fields.asList(modifiers.get(EXCLUDED_CONSUMABLES));
        if (raw != null) {
            for (Object o : raw) if (o instanceof String s) excluded.add(s);
        }
        boolean merges = Boolean.TRUE.equals(modifiers.get("fireResistanceEnabled"));
        if (excluded.isEmpty() && !merges) return null;
        return new EquipmentTable.SkillTraits(excluded.isEmpty() ? null : List.copyOf(excluded),
                merges ? Boolean.TRUE : null);
    }

    // ─────────────────────────────────────────────────────────────────────
    // 入口
    // ─────────────────────────────────────────────────────────────────────

    /** 标准目录（{@link ModifierCatalog#standard()}）。 */
    public static Result extract(GameParamsIndex index) {
        return extract(index, ModifierCatalog.standard(), null);
    }

    /** 指定目录。 */
    public static Result extract(GameParamsIndex index, ModifierCatalog catalog) {
        return extract(index, catalog, null);
    }

    /**
     * 可带 warning 槽的重载（固定 API 之外的可选增强）：单个坏选项 / 字段被跳过时写一条 warning，
     * 不中断全量提取；传 null 即丢弃。unknown 名仍统一进 {@link Result#unknownModifiers()}。
     */
    public static Result extract(GameParamsIndex index, ModifierCatalog catalog, List<String> warnings) {
        Objects.requireNonNull(index, "index");
        ModifierCatalog cat = catalog == null ? ModifierCatalog.standard() : catalog;
        Set<String> unknown = new TreeSet<>();

        // ── Modernization ──────────────────────────────────────────────
        List<EquipmentTable.Modernization> modernizationList = new ArrayList<>();
        for (Param p : paramsOfType(index, ParamType.MODERNIZATION).values()) {
            try {
                modernizationList.add(modernization(p, cat, unknown));
            } catch (RuntimeException e) {
                warn(warnings, "modernization skipped: " + p.name() + " (" + e + ")");
            }
        }

        // ── Crew：技能去重 + 天赋归并 + 舰长 ────────────────────────────
        TreeMap<String, SkillCandidate> skillReps = new TreeMap<>();
        TreeMap<String, List<TalentVariant>> talentGroups = new TreeMap<>();
        List<CrewDraft> crewDrafts = new ArrayList<>();

        for (Param crew : paramsOfType(index, ParamType.CREW).values()) {
            Map<String, Object> fields = crew.fields() == null ? Map.of() : crew.fields();
            Map<String, Object> skillMap = Fields.asMap(fields.get("Skills"));
            if (skillMap != null) {
                for (String skillKey : sortedKeys(skillMap)) {
                    Map<String, Object> sk = Fields.asMap(skillMap.get(skillKey));
                    if (sk == null) {
                        warn(warnings, "skill value is not a dict: " + crew.name() + "/" + skillKey);
                        continue;
                    }
                    try {
                        // 审计「全部选项」：所有 occurrence（含 canBeLearned=false / epic 变体）。
                        auditSkillOccurrence(sk, cat, unknown);
                        int score = skillScore(sk);
                        String canonical = canonical(sk);
                        SkillCandidate current = skillReps.get(skillKey);
                        if (current == null || score > current.score()
                                || (score == current.score() && canonical.compareTo(current.canonical()) < 0)) {
                            skillReps.put(skillKey, new SkillCandidate(sk, score, canonical));
                        }
                    } catch (RuntimeException e) {
                        warn(warnings, "skill skipped: " + crew.name() + "/" + skillKey + " (" + e + ")");
                    }
                }
            }

            TreeSet<String> crewTalentKeys = new TreeSet<>();
            List<CommandersTable.UniqueSkill> uniqueSkills = new ArrayList<>();
            Map<String, Object> uniqueMap = Fields.asMap(fields.get("UniqueSkills"));
            if (uniqueMap != null) {
                for (String rawKey : sortedKeys(uniqueMap)) {
                    Map<String, Object> tv = Fields.asMap(uniqueMap.get(rawKey));
                    if (tv == null) continue;
                    try {
                        auditTalent(tv, cat, unknown);
                        String crewIndex = crew.index() != null ? crew.index() : crew.name();
                        String token = talentToken(crewIndex, tv);
                        crewTalentKeys.add(token);
                        talentGroups.computeIfAbsent(token, k -> new ArrayList<>())
                                .add(new TalentVariant(crew, rawKey, tv, battleGroup(tv)));
                        uniqueSkills.add(uniqueSkill(rawKey, token, tv, cat, unknown));
                    } catch (RuntimeException e) {
                        warn(warnings, "talent skipped: " + crew.name() + "/" + rawKey + " (" + e + ")");
                    }
                }
            }

            crewDrafts.add(new CrewDraft(crew, crewTalentKeys, uniqueSkills));
        }

        List<EquipmentTable.Skill> skillList = new ArrayList<>(skillReps.size());
        for (Map.Entry<String, SkillCandidate> e : skillReps.entrySet()) {
            try {
                skillList.add(skill(e.getKey(), e.getValue().skill(), cat, unknown));
            } catch (RuntimeException ex) {
                warn(warnings, "skill build skipped: " + e.getKey() + " (" + ex + ")");
            }
        }

        // 强化技能是和标准版比出来的，要等上面选完标准版。
        Map<String, EquipmentTable.Skill> standard = byKey(skillList, EquipmentTable.Skill::key);
        List<CommandersTable.Commander> commanderList = new ArrayList<>(crewDrafts.size());
        for (CrewDraft draft : crewDrafts) {
            try {
                commanderList.add(commander(draft, standard, cat, unknown));
            } catch (RuntimeException e) {
                warn(warnings, "commander skipped: " + draft.crew().name() + " (" + e + ")");
            }
        }

        List<TalentsTable.Talent> talentList = new ArrayList<>(talentGroups.size());
        for (Map.Entry<String, List<TalentVariant>> e : talentGroups.entrySet()) {
            try {
                talentList.add(talent(e.getKey(), e.getValue(), cat, unknown));
            } catch (RuntimeException ex) {
                warn(warnings, "talent build skipped: " + e.getKey() + " (" + ex + ")");
            }
        }

        // ── SignalFlag（hidden 的也参与 unknown 审计，但不输出）─────────
        List<SignalsTable.Signal> signalList = new ArrayList<>();
        for (Param p : paramsOfType(index, ParamType.EXTERIOR).values()) {
            String key = p.name();
            if (key == null || !key.contains(SIGNAL_FLAG_MARKER)) continue;
            Map<String, Object> f = p.fields() == null ? Map.of() : p.fields();
            try {
                List<ModifierValue> mods = parseModifiers(f.get("modifiers"), cat, unknown);
                if (Boolean.TRUE.equals(f.get("hidden"))) continue;
                Integer sortOrder = intOrNull(f.get("sortOrder"));
                if (sortOrder == null) sortOrder = 0; // 04 §4.3：缺失 → 0
                signalList.add(new SignalsTable.Signal(key, IdsKeys.exteriorName(key),
                        IdsKeys.exteriorDesc(key), key, sortOrder, mods));
            } catch (RuntimeException e) {
                warn(warnings, "signal skipped: " + key + " (" + e + ")");
            }
        }
        signalList.sort(Comparator.comparingInt(SignalsTable.Signal::sortOrder)
                .thenComparing(SignalsTable.Signal::key));

        modernizationList.sort(Comparator.comparing(EquipmentTable.Modernization::key));
        skillList.sort(Comparator.comparing(EquipmentTable.Skill::key));
        talentList.sort(Comparator.comparing(TalentsTable.Talent::key));
        commanderList.sort(Comparator.comparing(CommandersTable.Commander::key));

        EquipmentTable equipment = new EquipmentTable(EquipmentTable.SCHEMA,
                List.copyOf(modernizationList), List.copyOf(skillList));
        SignalsTable signalsTable = new SignalsTable(SignalsTable.SCHEMA, List.copyOf(signalList));
        TalentsTable talentsTable = new TalentsTable(TalentsTable.SCHEMA, List.copyOf(talentList));
        CommandersTable commandersTable = new CommandersTable(CommandersTable.SCHEMA, List.copyOf(commanderList));

        return new Result(equipment, signalsTable, talentsTable, commandersTable, cat.unknown(unknown),
                byKey(modernizationList, EquipmentTable.Modernization::key),
                byKey(skillList, EquipmentTable.Skill::key),
                byKey(signalList, SignalsTable.Signal::key),
                byKey(talentList, TalentsTable.Talent::key));
    }

    // ─────────────────────────────────────────────────────────────────────
    // parseModifiers（公开工具：测试直接可用）
    // ─────────────────────────────────────────────────────────────────────

    /**
     * GameParams 的 {@code modifiers} 字段（{@code RawObject} / {@code Map}）→ {@link ModifierValue} 列表。
     *
     * <p>规则（04 §2.3 / §3.1）：</p>
     * <ul>
     *   <li>标量 Number → {@code value}（Long/Integer 也转 double；1 → 1.0）；</li>
     *   <li>dict → 数值列归一：六舰种都在且值全相等 → {@code value}；否则 → {@code speciesValues}
     *       （只写存在的列，key 按固定舰种顺序，其它数值列按名字追加）；</li>
     *   <li>{@code excludedConsumables} 是同级控制键，跳过，不算 modifier 名、不进 unknown；</li>
     *   <li>catalog 不认识的 name → 加入 {@code unknownSink}（仍保留在返回值里，不静默丢）；</li>
     *   <li>坏值（bool / 非数值 / 空 dict / NaN）→ 跳过该条，不抛异常。</li>
     * </ul>
     * 返回顺序按 name 升序（不是 GameParams 的 pickle 顺序），保证同输入重复调用一致。
     * {@code unknownSink} 可为 null。
     */
    public static List<ModifierValue> parseModifiers(Object rawModifiers, ModifierCatalog catalog,
                                                     Collection<String> unknownSink) {
        Map<String, Object> source = Fields.asMap(rawModifiers);
        if (source == null || source.isEmpty()) return List.of();
        ModifierCatalog cat = catalog == null ? ModifierCatalog.standard() : catalog;
        TreeMap<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<String, Object> e : source.entrySet()) {
            if (e.getKey() instanceof String k) sorted.put(k, e.getValue());
        }
        List<ModifierValue> out = new ArrayList<>(sorted.size());
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            String name = e.getKey();
            if (name == null || name.isBlank() || EXCLUDED_CONSUMABLES.equals(name)) continue;
            if (!cat.known(name) && unknownSink != null) unknownSink.add(name);
            ModifierValue mv = toModifierValue(name, e.getValue());
            if (mv != null) out.add(mv);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** 单个 modifier 值归一；无法归一 → null（跳过）。 */
    private static ModifierValue toModifierValue(String name, Object raw) {
        if (raw instanceof Number n) {
            double v = n.doubleValue();
            if (!Double.isFinite(v)) return null;
            return new ModifierValue(name, v, null);
        }
        Map<String, Object> map = Fields.asMap(raw);
        if (map == null || map.isEmpty()) return null;
        LinkedHashMap<String, Double> values = new LinkedHashMap<>();
        for (String species : SPECIES_ORDER) {
            Double v = number(map.get(species));
            if (v != null && Double.isFinite(v)) values.put(species, v);
        }
        TreeSet<String> others = new TreeSet<>();
        for (Object ok : map.keySet()) {
            if (!(ok instanceof String k) || SPECIES_SET.contains(k) || EXCLUDED_CONSUMABLES.equals(k)) continue;
            others.add(k);
        }
        for (String k : others) {
            Double v = number(map.get(k));
            if (v != null && Double.isFinite(v)) values.put(k, v);
        }
        if (values.isEmpty()) return null;
        // 六舰种齐全且全相等 → 归一成标量 value（04 §2.3）；缺列 / 有差异 → speciesValues。
        if (values.size() == SPECIES_ORDER.size() && values.keySet().containsAll(SPECIES_SET)) {
            Double first = values.get(SPECIES_ORDER.get(0));
            boolean allSame = true;
            for (Double v : values.values()) {
                if (!Objects.equals(v, first)) {
                    allSame = false;
                    break;
                }
            }
            if (allSame) return new ModifierValue(name, first, null);
        }
        return new ModifierValue(name, null, Collections.unmodifiableMap(values));
    }

    // ─────────────────────────────────────────────────────────────────────
    // Modernization
    // ─────────────────────────────────────────────────────────────────────

    private static EquipmentTable.Modernization modernization(Param p, ModifierCatalog catalog,
                                                              Set<String> unknown) {
        Map<String, Object> f = p.fields() == null ? Map.of() : p.fields();
        String key = p.name();
        Integer slot = intOrNull(f.get("slot"));
        if (slot != null && slot < 0) slot = null; // 04 §4.1：<0 → 省略（15.10 是 -1，30 条）
        Integer type = intOrNull(f.get("type"));
        Boolean unique = type != null && type == 3; // 0 常规 / 1 消耗品改型 / 3 传奇；缺 → false
        AppliesTo appliesTo = new AppliesTo(
                sortedStrings(f.get("ships")),
                sortedStrings(f.get("excludes")),
                sortedStrings(f.get("shiptype")),
                sortedInts(f.get("shiplevel")),
                sortedStrings(f.get("nation")),
                sortedStrings(f.get("group")));
        List<ModifierValue> modifiers = parseModifiers(f.get("modifiers"), catalog, unknown);
        return new EquipmentTable.Modernization(key,
                IdsKeys.modernizationName(key), IdsKeys.modernizationDesc(key), key,
                slot, unique, appliesTo, modifiers, null); // 升级品常驻：triggers 省略
    }

    /**
     * 04 §4.6 的客户端 {@code isModApplicable}：空列表 ≠ 全匹配（空 group/nation/shiptype 直接落到 inShips）。
     * 判定顺序：excludes → inShips → group → nation → shiptype → (tier || inShips)。
     * {@code ships}/{@code excludes} 用内部名（如 PASD013_Gearing_1945），不是 id。
     */
    public static boolean isModApplicable(Ship ship, EquipmentTable.Modernization m) {
        if (ship == null || m == null) return false;
        AppliesTo a = m.appliesTo();
        if (a == null) return false;
        String name = ship.name();
        if (containsString(a.excludes(), name)) return false;
        boolean inShips = containsString(a.ships(), name);
        if (!containsString(a.groups(), ship.group())) return inShips;
        if (!containsString(a.nations(), ship.nation())) return inShips;
        if (!containsString(a.shipTypes(), ship.species())) return inShips;
        return containsInt(a.tiers(), ship.tier()) || inShips;
    }

    private static boolean containsString(List<String> list, String value) {
        return list != null && value != null && list.contains(value);
    }

    private static boolean containsInt(List<Integer> list, int value) {
        return list != null && list.contains(value);
    }

    // ─────────────────────────────────────────────────────────────────────
    // Skill
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 同 key 多 occurrence 的代表选择：优先 canBeLearned=true（+2）且 isEpic=false（+1）的标准版；
     * 15.10 每个 key 都有这样的标准版（82/82），所以 82 条 Skill 的 epic 都是 false。
     * 同分时按归一化 payload 的字典序取最小（与 Crew 遍历顺序无关，保证确定性）。
     */
    private static int skillScore(Map<String, Object> skill) {
        int score = 0;
        if (Boolean.TRUE.equals(skill.get("canBeLearned"))) score += 2;
        if (!Boolean.TRUE.equals(skill.get("isEpic"))) score += 1;
        return score;
    }

    private static EquipmentTable.Skill skill(String key, Map<String, Object> sk, ModifierCatalog catalog,
                                              Set<String> unknown) {
        Map<String, Object> tierMap = Fields.asMap(sk.get("tier"));
        List<String> species = new ArrayList<>();
        Map<String, Integer> pointsBySpecies = new LinkedHashMap<>();
        Integer points = null;
        if (tierMap != null) {
            Integer max = null;
            TreeSet<String> extras = new TreeSet<>();
            for (Map.Entry<String, Object> e : tierMap.entrySet()) {
                if (e.getKey() != null && !SPECIES_SET.contains(e.getKey())) extras.add(e.getKey());
                Integer v = intOrNull(e.getValue());
                if (v != null && (max == null || v > max)) max = v;
            }
            for (String sp : SPECIES_ORDER) {
                if (tierMap.containsKey(sp)) species.add(sp);
            }
            species.addAll(extras);
            // 04 / Lead 临时定：points = GameParams tier 的按舰种消耗值；全相同 → 该 int，不同 → max。
            // 15.10 六舰种键全在（值 1–4）；有 13 个 key 的 tier 因舰种而异 → points=max，各舰种的值在 pointsBySpecies。
            points = max;
            for (String sp : species) {
                Integer v = intOrNull(tierMap.get(sp));
                if (v != null) pointsBySpecies.put(sp, v);
            }
        } else {
            // 老版本标量 tier（15.10 不会走到；04 §4.2 的老版分支不处理，这里只做不崩的兜底）。
            points = intOrNull(sk.get("tier"));
        }
        // tier 是技能点消耗、不是网格行；Skill.tier 留 null（格位归 SkillGrid / P4）。
        return new EquipmentTable.Skill(key,
                IdsKeys.skillName(key), IdsKeys.skillNameAlt(key), IdsKeys.skillDesc(key),
                key, null, species.isEmpty() ? List.of() : List.copyOf(species), points,
                Set.copyOf(pointsBySpecies.values()).size() > 1 ? Collections.unmodifiableMap(pointsBySpecies) : null,
                Boolean.TRUE.equals(sk.get("isEpic")),
                parseModifiers(sk.get("modifiers"), catalog, unknown),
                skillTriggers(key, sk), Boolean.TRUE.equals(sk.get("uiTreatAsTrigger")) ? Boolean.TRUE : null,
                triggeredEffects(sk, catalog, unknown), skillTraits(sk));
    }

    /** LogicTrigger 里的加成：触发后 / 仅第一次 / 按次数分档。都没有 → null（字段省略）。 */
    private static EquipmentTable.TriggeredEffects triggeredEffects(Map<String, Object> sk, ModifierCatalog catalog,
                                                                    Set<String> unknown) {
        Map<String, Object> lt = Fields.asMap(sk.get("LogicTrigger"));
        if (lt == null) return null;
        List<ModifierValue> modifiers = nullIfEmpty(parseModifiers(lt.get("modifiers"), catalog, unknown));
        List<ModifierValue> firstTime = nullIfEmpty(parseModifiers(lt.get("firstTimeModifiers"), catalog, unknown));
        List<EquipmentTable.Stage> stages = new ArrayList<>();
        for (Map.Entry<Integer, Object> e : countToModifier(lt).entrySet()) {
            List<ModifierValue> mods = parseModifiers(e.getValue(), catalog, unknown);
            if (!mods.isEmpty()) stages.add(new EquipmentTable.Stage(e.getKey(), mods));
        }
        if (modifiers == null && firstTime == null && stages.isEmpty()) return null;
        return new EquipmentTable.TriggeredEffects(modifiers, firstTime, nullIfEmpty(stages));
    }

    /**
     * countToModifier：第几次触发 → 加成块。key 是 Long 档位（15.10 实测，不能按 String key 强转）；
     * value 是同级块的名字（如 {@code BurnFlood_1}），也兼容直接写成 dict。按档位升序。
     */
    private static TreeMap<Integer, Object> countToModifier(Map<String, Object> lt) {
        TreeMap<Integer, Object> out = new TreeMap<>();
        if (!(Fields.asMap(lt.get("countToModifier")) instanceof Map<?, ?> ctm)) return out;
        for (Map.Entry<?, ?> e : ctm.entrySet()) {
            int count;
            try {
                count = Integer.parseInt(String.valueOf(e.getKey()));
            } catch (NumberFormatException ignored) {
                continue;
            }
            out.put(count, e.getValue() instanceof String blockName ? lt.get(blockName) : e.getValue());
        }
        return out;
    }

    /**
     * 04 §3.3 的 LogicTrigger → Trigger 映射（只描述，不参与 P3 折叠）：
     * <ul>
     *   <li>countToModifier 非空 → stacking；triggerType=potentialDamageRatio 也归 stacking（04 §2.5 的
     *       StackingRepeated）；</li>
     *   <li>heatInterpolator 非空 → heat；</li>
     *   <li>healthFactor != 1.0 或顶层 modifiers 有 lastChanceReloadCoefficient* → healthScaled；</li>
     *   <li>其余带 triggerType / uiTreatAsTrigger 的 → binary。</li>
     * </ul>
     * key = triggerType（没有就用 skill key，用于 healthScaled / ui 触发型）；
     * descKey = @ + triggerDescIds（15.10 有 7 个技能带自己的文案键），否则
     * IDS_SKILL_TRIGGER_&lt;TRIGGER_TYPE&gt;（04 §3.3）。
     * LogicTrigger 里的 modifiers / countToModifier / firstTimeModifiers 不进 Skill.modifiers。
     */
    private static List<Trigger> skillTriggers(String skillKey, Map<String, Object> sk) {
        Map<String, Object> lt = Fields.asMap(sk.get("LogicTrigger"));
        if (lt == null) return null;
        String triggerType = str(lt.get("triggerType"));
        boolean hasTriggerType = triggerType != null && !triggerType.isBlank();
        boolean countStacking = nonEmptyMap(lt.get("countToModifier"));
        boolean heat = nonEmptyList(lt.get("heatInterpolator"));
        boolean healthScaled = isHealthScaled(lt, sk);
        boolean uiTrigger = Boolean.TRUE.equals(sk.get("uiTreatAsTrigger"));
        if (!hasTriggerType && !countStacking && !heat && !healthScaled && !uiTrigger) return null;
        boolean stacking = countStacking || STACKING_REPEATED_TRIGGER.equals(triggerType);
        String kind = stacking ? "stacking" : heat ? "heat" : healthScaled ? "healthScaled" : "binary";
        String key = hasTriggerType ? triggerType : skillKey;
        String descKey = null;
        if (hasTriggerType) {
            String ids = str(lt.get("triggerDescIds"));
            if (ids != null && !ids.isBlank()) {
                descKey = ids.startsWith("@") ? ids.substring(1) : ids;
            } else {
                descKey = SKILL_TRIGGER_IDS_PREFIX + triggerType.toUpperCase(Locale.ROOT);
            }
        }
        return List.of(new Trigger(kind, key, descKey));
    }

    /** healthFactor != 1.0 或顶层 modifiers 含 lastChanceReloadCoefficient*（04 §3.3）。 */
    private static boolean isHealthScaled(Map<String, Object> lt, Map<String, Object> skill) {
        Double healthFactor = number(lt.get("healthFactor"));
        if (healthFactor != null && healthFactor != 1.0) return true;
        Map<String, Object> mods = Fields.asMap(skill.get("modifiers"));
        if (mods != null) {
            for (String name : mods.keySet()) {
                if (name != null && name.startsWith(LAST_CHANCE_RELOAD_PREFIX)) return true;
            }
        }
        return false;
    }

    /** 审计一个 skill occurrence：顶层 modifiers + LogicTrigger 里的全部 modifier 名。 */
    private static void auditSkillOccurrence(Map<String, Object> skill, ModifierCatalog catalog,
                                             Set<String> unknown) {
        parseModifiers(skill.get("modifiers"), catalog, unknown);
        auditLogicTrigger(skill.get("LogicTrigger"), catalog, unknown);
    }

    private static void auditLogicTrigger(Object raw, ModifierCatalog catalog, Set<String> unknown) {
        Map<String, Object> lt = Fields.asMap(raw);
        if (lt == null) return;
        parseModifiers(lt.get("modifiers"), catalog, unknown);
        parseModifiers(lt.get("firstTimeModifiers"), catalog, unknown);
        for (Object block : countToModifier(lt).values()) parseModifiers(block, catalog, unknown);
    }

    // ─────────────────────────────────────────────────────────────────────
    // Talent（Crew.UniqueSkills）
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 一个 UniqueSkills 条目的 key：{@code <crew.index>_<sortIndex>_<sorted effect uniqueType 拼接>}
     * （04 §4.4；对齐 wows-toolkit types.rs:3365 CrewTalent::translation_key）。15.10 → 33 个 token，
     * 与旧站 talents.json 的 token 集合一致。
     */
    private static String talentToken(String crewIndex, Map<String, Object> tv) {
        Integer sortIndex = intOrNull(tv.get("sortIndex"));
        int si = sortIndex == null ? 0 : sortIndex;
        StringBuilder sb = new StringBuilder(crewIndex == null ? "" : crewIndex);
        sb.append('_').append(si);
        for (Integer type : effectTypes(tv)) sb.append('_').append(type);
        return sb.toString();
    }

    /** 所有 effect 块（非 GameLogic*、有 uniqueType）的 uniqueType，升序、保留重复。 */
    private static List<Integer> effectTypes(Map<String, Object> tv) {
        List<Integer> types = new ArrayList<>();
        for (String blockName : sortedKeys(tv)) {
            if (blockName.startsWith("GameLogic")) continue;
            Map<String, Object> block = Fields.asMap(tv.get(blockName));
            if (block == null) continue;
            Integer ut = intOrNull(block.get("uniqueType"));
            if (ut != null) types.add(ut);
        }
        Collections.sort(types);
        return types;
    }

    private static String battleGroup(Map<String, Object> tv) {
        String bg = str(tv.get("battleGroup"));
        return bg == null ? "" : bg;
    }

    /** 同 token 的多个 battleGroup 变体选代表：REGULAR > EVERY > OPERATIONS > 其它（再按 raw key）。 */
    private static TalentVariant pickTalentVariant(List<TalentVariant> variants) {
        TalentVariant best = null;
        int bestRank = Integer.MAX_VALUE;
        for (TalentVariant v : variants) {
            int rank = BATTLE_GROUP_PREFERENCE.indexOf(v.battleGroup());
            if (rank < 0) rank = BATTLE_GROUP_PREFERENCE.size();
            if (best == null || rank < bestRank
                    || (rank == bestRank && v.rawKey().compareTo(best.rawKey()) < 0)) {
                best = v;
                bestRank = rank;
            }
        }
        return best;
    }

    private static TalentsTable.Talent talent(String token, List<TalentVariant> variants,
                                              ModifierCatalog catalog, Set<String> unknown) {
        TalentVariant rep = pickTalentVariant(variants);
        Map<String, Object> tv = rep.data();
        // wows-toolkit commanders.rs:667：IDS_TALENT_<token>_DESCRIPTION_BATTLE_GROUP_<REGULAR|OPERATIONS>；
        // EVERY 也按 REGULAR（同 talent_condition）。
        String groupWord = BATTLE_GROUP_OPERATIONS.equals(rep.battleGroup()) ? "OPERATIONS" : "REGULAR";
        String name = IdsKeys.talent(token);
        String description = name + "_DESCRIPTION_BATTLE_GROUP_" + groupWord;
        // 旧站 talents.json 的 icon 是 /gui/crew_commander/talents/<token>.png；按 04 §4.4 去前导斜杠。
        String icon = TALENT_ICON_DIR + token + ".png";
        return new TalentsTable.Talent(token, name, description, rep.crew().name(), icon,
                talentModifiers(tv, catalog, unknown), talentTriggers(tv));
    }

    /**
     * 一条天赋（一个 UniqueSkills 条目）的 base 效果值 → ModifierValue[]：
     * 每个 effect 块里的数字字段（workTime / GMShotDelay / AAAuraDamage …）与嵌套 modifiers dict，
     * 口径对齐 wows-toolkit provider.rs:688 talent_effect_values（数字字段 + modifiers，按 name 排序）。
     * 跳过控制键（uniqueType / fakeUniqueType / useShipTierAsWorkTime / level_N / *UI）；
     * level_N 覆盖不展开（04 §4.4）。同名重复取 effect 块字典序第一个（15.10 只有 workTime 且同值）。
     */
    private static List<ModifierValue> talentModifiers(Map<String, Object> tv, ModifierCatalog catalog,
                                                       Set<String> unknown) {
        TreeMap<String, ModifierValue> merged = new TreeMap<>();
        for (String blockName : sortedKeys(tv)) {
            if (blockName.startsWith("GameLogic")) continue;
            Map<String, Object> block = Fields.asMap(tv.get(blockName));
            if (block == null || intOrNull(block.get("uniqueType")) == null) continue;
            for (ModifierValue mv : effectModifiers(block, catalog, unknown)) {
                merged.putIfAbsent(mv.name(), mv);
            }
        }
        return merged.isEmpty() ? List.of() : List.copyOf(merged.values());
    }

    /** 一个 effect 块（或 level_N 覆盖块）的 base 值：数字字段 + 物种 dict 字段 + modifiers dict。 */
    private static List<ModifierValue> effectModifiers(Map<String, Object> block, ModifierCatalog catalog,
                                                       Set<String> unknown) {
        TreeMap<String, Object> direct = new TreeMap<>();
        for (Map.Entry<String, Object> e : block.entrySet()) {
            String k = e.getKey();
            if (k == null || isTalentControlKey(k)) continue;
            Object v = e.getValue();
            if (v instanceof Number) {
                direct.put(k, v);
            } else {
                Map<String, Object> m = Fields.asMap(v);
                if (m != null && hasNumericValue(m)) direct.put(k, v);
            }
        }
        TreeMap<String, ModifierValue> merged = new TreeMap<>();
        for (ModifierValue mv : parseModifiers(direct, catalog, unknown)) merged.putIfAbsent(mv.name(), mv);
        for (ModifierValue mv : parseModifiers(block.get("modifiers"), catalog, unknown)) {
            merged.putIfAbsent(mv.name(), mv);
        }
        return merged.isEmpty() ? List.of() : List.copyOf(merged.values());
    }

    private static boolean isTalentControlKey(String k) {
        if (TALENT_CONTROL_KEYS.contains(k)) return true;
        if (k.startsWith("level_")) return true;
        return k.endsWith("UI");
    }

    private static boolean hasNumericValue(Map<String, Object> m) {
        for (Object v : m.values()) {
            if (v instanceof Number) return true;
        }
        return false;
    }

    /** 审计一个 UniqueSkills 条目：base 块 + level_N 覆盖块（含嵌套 modifiers）里的全部 modifier 名。 */
    private static void auditTalent(Map<String, Object> tv, ModifierCatalog catalog, Set<String> unknown) {
        for (String blockName : sortedKeys(tv)) {
            if (blockName.startsWith("GameLogic")) continue;
            Map<String, Object> block = Fields.asMap(tv.get(blockName));
            if (block == null || intOrNull(block.get("uniqueType")) == null) continue;
            effectModifiers(block, catalog, unknown);
            for (String k : sortedKeys(block)) {
                if (!k.startsWith("level_")) continue;
                Map<String, Object> levelBlock = Fields.asMap(block.get(k));
                if (levelBlock != null) effectModifiers(levelBlock, catalog, unknown);
            }
        }
    }

    /**
     * 天赋 triggers：从 GameLogicTrigger* 里的 Activator* 子块取 {@code type}（如 RibbonActivator）放
     * {@link Trigger#key}；kind 固定 binary（P3 只描述，04 §3.3 / §4.4）；descKey 待核 → null。
     */
    private static List<Trigger> talentTriggers(Map<String, Object> tv) {
        LinkedHashMap<String, Trigger> out = new LinkedHashMap<>();
        for (String glKey : sortedKeys(tv)) {
            if (!glKey.startsWith("GameLogic")) continue;
            Map<String, Object> block = Fields.asMap(tv.get(glKey));
            if (block == null) continue;
            for (String partKey : sortedKeys(block)) {
                if (!partKey.startsWith("Activator")) continue;
                Map<String, Object> act = Fields.asMap(block.get(partKey));
                if (act == null) continue;
                String type = str(act.get("type"));
                if (type == null || type.isBlank()) continue;
                out.putIfAbsent(type, new Trigger("binary", type, null));
            }
        }
        return out.isEmpty() ? null : List.copyOf(out.values());
    }

    /** 一个 UniqueSkills 条目 → 触发条件 + 基础加成 + 各档覆盖。 */
    private static CommandersTable.UniqueSkill uniqueSkill(String rawKey, String token, Map<String, Object> tv,
                                                           ModifierCatalog catalog, Set<String> unknown) {
        Map<String, Object> activator = activator(tv);
        String group = battleGroup(tv);
        return new CommandersTable.UniqueSkill(rawKey, token, group.isBlank() ? null : group,
                intOrNull(tv.get("sortIndex")), intOrNull(tv.get("maxTriggerNum")), uniqueSkillTrigger(tv),
                activator == null ? null : activation(activator),
                talentModifiers(tv, catalog, unknown), nullIfEmpty(talentLevels(tv, activator, catalog, unknown)));
    }

    /** 条目的激活器（GameLogic* 里的 Activator* 子块）；15.10 每条天赋恰好一个。 */
    private static Map<String, Object> activator(Map<String, Object> tv) {
        for (String glKey : sortedKeys(tv)) {
            Map<String, Object> block = glKey.startsWith("GameLogic") ? Fields.asMap(tv.get(glKey)) : null;
            for (String partKey : sortedKeys(block)) {
                Map<String, Object> act = partKey.startsWith("Activator") ? Fields.asMap(block.get(partKey)) : null;
                if (act != null && str(act.get("type")) != null) return act;
            }
        }
        return null;
    }

    private static CommandersTable.Activation activation(Map<String, Object> act) {
        List<CommandersTable.Activation> parts = new ArrayList<>();
        for (String k : sortedKeys(act)) {
            Map<String, Object> sub = k.startsWith("ActivatorSub") ? Fields.asMap(act.get(k)) : null;
            if (sub != null) parts.add(activation(sub));
        }
        return new CommandersTable.Activation(str(act.get("type")), nullIfEmpty(sortedInts(act.get("ribbons"))),
                nullIfEmpty(sortedStrings(act.get("damageTypes"))), activationValues(act), nullIfEmpty(parts));
    }

    /** 激活器（或它的 level_N）里的数值条件；0 = 没有这个条件，不写；maxActivations 恒为 -1，不写。 */
    private static Map<String, Double> activationValues(Map<String, Object> act) {
        TreeMap<String, Double> out = new TreeMap<>();
        for (String k : sortedKeys(act)) {
            Double v = "maxActivations".equals(k) ? null : number(act.get(k));
            if (v != null && v != 0 && Double.isFinite(v)) out.put(k, v);
        }
        return out.isEmpty() ? null : Collections.unmodifiableMap(out);
    }

    /** level_1、level_2… 逐档收集激活器和各 effect 块的覆盖值，直到哪一块都没有这一档。 */
    private static List<CommandersTable.Level> talentLevels(Map<String, Object> tv, Map<String, Object> activator,
                                                            ModifierCatalog catalog, Set<String> unknown) {
        List<CommandersTable.Level> out = new ArrayList<>();
        while (true) {
            String level = "level_" + (out.size() + 1);
            Map<String, Object> condition = activator == null ? null : Fields.asMap(activator.get(level));
            boolean found = condition != null;
            TreeMap<String, ModifierValue> merged = new TreeMap<>();
            TreeMap<String, ModifierValue> totals = new TreeMap<>();
            for (String blockName : sortedKeys(tv)) {
                if (blockName.startsWith("GameLogic")) continue;
                Map<String, Object> block = Fields.asMap(tv.get(blockName));
                Map<String, Object> values = block == null ? null : Fields.asMap(block.get(level));
                if (values == null) continue;
                found = true;
                for (ModifierValue mv : effectModifiers(values, catalog, unknown)) merged.putIfAbsent(mv.name(), mv);
                for (ModifierValue mv : cumulativeModifiers(values, catalog, unknown)) totals.putIfAbsent(mv.name(), mv);
            }
            if (!found) return out;
            totals.values().removeIf(mv -> mv.equals(merged.get(mv.name())));
            out.add(new CommandersTable.Level(condition == null ? null : activationValues(condition),
                    nullIfEmpty(List.copyOf(merged.values())), nullIfEmpty(List.copyOf(totals.values()))));
        }
    }

    /** level_N 里的 {@code <名字>UI}：到这一档为止的累计值，写成去掉后缀的名字。 */
    private static List<ModifierValue> cumulativeModifiers(Map<String, Object> level, ModifierCatalog catalog,
                                                           Set<String> unknown) {
        TreeMap<String, Object> named = new TreeMap<>();
        for (String k : sortedKeys(level)) {
            if (k.endsWith("UI")) named.put(k.substring(0, k.length() - 2), level.get(k));
        }
        return parseModifiers(named, catalog, unknown);
    }

    /** Commander.uniqueSkills[].trigger（String）：该条目 activator type；多个时用 '+' 连接。 */
    private static String uniqueSkillTrigger(Map<String, Object> tv) {
        List<Trigger> triggers = talentTriggers(tv);
        if (triggers == null || triggers.isEmpty()) return null;
        TreeSet<String> keys = new TreeSet<>();
        for (Trigger t : triggers) {
            if (t.key() != null) keys.add(t.key());
        }
        return keys.isEmpty() ? null : String.join("+", keys);
    }

    // ─────────────────────────────────────────────────────────────────────
    // Commander
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Crew → Commander：
     * key=crew.name()（如 PAW002_Jenkins）；name=IDS_&lt;UPPER(key)&gt;（05 §5.3 / 旧站示例）；
     * personName=IDS_&lt;UPPER(CrewPersonality.personName)&gt;（客户端显示名用它）；
     * nation=typeinfo.nation；nations=CrewPersonality.ships.nation；unique=CrewPersonality.isUnique；
     * peculiarity=联动 / 活动标识（default → null）；skills=Skills.keySet 升序；
     * talents=该 Crew 的 talent token 升序（与 TalentsTable.Talent.key 对齐）；
     * uniqueSkills=原始 UniqueSkills 条目（48 个；见调用处），icon 留 null。
     */
    private static CommandersTable.Commander commander(CrewDraft draft, Map<String, EquipmentTable.Skill> standard,
                                                       ModifierCatalog catalog, Set<String> unknown) {
        Param crew = draft.crew();
        Map<String, Object> fields = crew.fields() == null ? Map.of() : crew.fields();
        Map<String, Object> personality = Fields.asMap(fields.get("CrewPersonality"));
        if (personality == null) personality = Map.of();
        String key = crew.name();
        Map<String, Object> ships = Fields.asMap(personality.get("ships"));
        List<String> nations = ships == null ? List.of() : sortedStrings(ships.get("nation"));
        String nation = crew.nation();
        if (nation == null && !nations.isEmpty()) nation = nations.getFirst();
        String person = str(personality.get("personName"));
        String peculiarity = str(personality.get("peculiarity"));
        return new CommandersTable.Commander(crew.id(), crew.index(), key, IdsKeys.commander(key),
                person == null || person.isBlank() ? null : IdsKeys.commander(person), nation, nations,
                Boolean.TRUE.equals(personality.get("isUnique")),
                peculiarity == null || peculiarity.isBlank() || "default".equals(peculiarity) ? null : peculiarity,
                List.copyOf(new TreeSet<>(draft.talentKeys())), sortedKeys(Fields.asMap(fields.get("Skills"))),
                nullIfEmpty(skillOverrides(Fields.asMap(fields.get("Skills")), standard, catalog, unknown)),
                List.copyOf(draft.uniqueSkills()), null);
    }

    /** 和标准版（{@code equipment.skills[]}）比，加成 / 触发效果 / 控制项 / 史诗标记有一样不同就收。 */
    private static List<CommandersTable.SkillOverride> skillOverrides(
            Map<String, Object> skills, Map<String, EquipmentTable.Skill> standard, ModifierCatalog catalog,
            Set<String> unknown) {
        List<CommandersTable.SkillOverride> out = new ArrayList<>();
        for (String key : sortedKeys(skills)) {
            Map<String, Object> sk = Fields.asMap(skills.get(key));
            EquipmentTable.Skill base = standard.get(key);
            if (sk == null || base == null) continue;
            var own = new CommandersTable.SkillOverride(key, Boolean.TRUE.equals(sk.get("isEpic")),
                    parseModifiers(sk.get("modifiers"), catalog, unknown),
                    triggeredEffects(sk, catalog, unknown), skillTraits(sk));
            if (!own.equals(new CommandersTable.SkillOverride(key, base.epic(), base.modifiers(), base.triggered(),
                    base.traits()))) out.add(own);
        }
        return out;
    }

    // ─────────────────────────────────────────────────────────────────────
    // 小工具
    // ─────────────────────────────────────────────────────────────────────

    /** 按 type 取实体（key 排序 + 以 name 去重，避免 byName 多别名导致重复）。 */
    private static TreeMap<String, Param> paramsOfType(GameParamsIndex index, ParamType type) {
        TreeMap<String, Param> out = new TreeMap<>();
        for (Param p : index.all()) {
            if (p != null && p.type() == type) out.putIfAbsent(p.name(), p);
        }
        return out;
    }

    private static <T> Map<String, T> byKey(List<T> items, Function<T, String> keyOf) {
        LinkedHashMap<String, T> out = new LinkedHashMap<>();
        for (T item : items) out.put(keyOf.apply(item), item);
        return out;
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> source) {
        if (source == null || source.isEmpty()) return Map.of();
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private static List<String> sortedKeys(Map<String, Object> map) {
        if (map == null || map.isEmpty()) return List.of();
        TreeSet<String> keys = new TreeSet<>();
        for (Object k : map.keySet()) {
            if (k instanceof String s) keys.add(s); // 非 String key（如 countToModifier 的 Long 档位）不在这里用
        }
        return keys.isEmpty() ? List.of() : List.copyOf(keys);
    }

    private static List<String> sortedStrings(Object raw) {
        List<Object> list = Fields.asList(raw);
        if (list == null || list.isEmpty()) return List.of();
        TreeSet<String> out = new TreeSet<>();
        for (Object o : list) {
            if (o instanceof String s) out.add(s);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static List<Integer> sortedInts(Object raw) {
        List<Object> list = Fields.asList(raw);
        if (list == null || list.isEmpty()) return List.of();
        TreeSet<Integer> out = new TreeSet<>();
        for (Object o : list) {
            Integer v = intOrNull(o);
            if (v != null) out.add(v);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** 空列表不写进产物。 */
    private static <T> List<T> nullIfEmpty(List<T> list) {
        return list.isEmpty() ? null : List.copyOf(list);
    }

    private static Double number(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    private static Integer intOrNull(Object v) {
        if (!(v instanceof Number n)) return null;
        double d = n.doubleValue();
        if (!Double.isFinite(d)) return null;
        return (int) d;
    }

    private static String str(Object v) {
        return v instanceof String s ? s : null;
    }

    private static boolean nonEmptyMap(Object v) {
        Map<String, Object> m = Fields.asMap(v);
        return m != null && !m.isEmpty();
    }

    private static boolean nonEmptyList(Object v) {
        List<Object> l = Fields.asList(v);
        return l != null && !l.isEmpty();
    }

    /** 归一化字符串（只用于同分代表选择的字典序 tie-break；map 按 key 排序，避免 pickle 顺序影响）。 */
    private static String canonical(Object o) {
        if (o == null) return "null";
        Map<String, Object> mm = Fields.asMap(o);
        if (mm != null) {
            // 某些 dict 的 key 是 Long（countToModifier 的档位）→ 一律 String.valueOf 后再排序。
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<String, Object> e : mm.entrySet()) sorted.put(String.valueOf(e.getKey()), e.getValue());
            StringBuilder sb = new StringBuilder("{");
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                sb.append(e.getKey()).append('=').append(canonical(e.getValue())).append(';');
            }
            return sb.append('}').toString();
        }
        List<Object> ll = Fields.asList(o);
        if (ll != null) {
            StringBuilder sb = new StringBuilder("[");
            for (Object x : ll) sb.append(canonical(x)).append(',');
            return sb.append(']').toString();
        }
        return o.getClass().getSimpleName() + ":" + o;
    }

    private static void warn(List<String> warnings, String message) {
        if (warnings != null) warnings.add(message);
    }

    // ─────────────────────────────────────────────────────────────────────
    // 内部中间体
    // ─────────────────────────────────────────────────────────────────────

    private record SkillCandidate(Map<String, Object> skill, int score, String canonical) {
    }

    /** 舰长的半成品：天赋已经归并好，技能还没和标准版比。 */
    private record CrewDraft(Param crew, Collection<String> talentKeys,
                             List<CommandersTable.UniqueSkill> uniqueSkills) {
    }

    private record TalentVariant(Param crew, String rawKey, Map<String, Object> data, String battleGroup) {
    }
}
