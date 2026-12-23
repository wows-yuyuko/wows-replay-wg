package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierValue;
import com.shinoaki.wowsreplay.shipdata.emit.SignalsTable;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.ttx.ConsumablesBuilder;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 一次 {@link Build} 的「常驻修饰符折叠结果」（04 §5.4）。
 *
 * <p>{@link #resolve} 从 {@link OptionExtractor.Result} 的 key → option 查找表取所选升级品 / 技能 / 信号旗的
 * {@code modifiers}，按 catalog 的 op 折成 {@link ModifierBundle}：</p>
 * <ul>
 *   <li>来源顺序固定：modernizations → skills → signals，各自按 key 排序（{@link Build} 已归一）；</li>
 *   <li>skills 跳过名字以 {@code lastChanceReloadCoefficient} 开头的动态（healthScaled reload）名（04 §2.5）；</li>
 *   <li>skills 的 {@code reloadFactor} 摊到每种消耗品的 {@code <type>ReloadCoeff}，
 *       {@code excludedConsumables} 列出的类型除外（客户端 {@code createConsumablesReloadParams}）；</li>
 *   <li>catalog 没有的名字 → 进 {@link #unknownModifiers()}、不进 bundle，不抛错；</li>
 *   <li>per-species：{@code ModifierValue.value != null} 用 value，否则用 {@code speciesValues.get(ship.species())}；
 *       缺列 → 跳过（不拿 1.0 / 0.0 补）；</li>
 *   <li>mul 从 {@code meta.base} 起连乘，add 从 {@code meta.base} 起累加，min/max 从 {@code meta.base} 起取极值；
 *       没有贡献的名字不写入任何桶（空贡献 → {@link ModifierBundle#identity()}，行为同 stock）。</li>
 * </ul>
 *
 * <p>talents / consumables / 条件触发（LogicTrigger）/ 特殊能力在 P3 不折：{@link #activeConditions()} 恒为空，
 * {@code allTriggersMet} / {@code healthPercent} 是 P5 占位（04 §4.4 / §4.5）。</p>
 *
 * @param effective        折叠结果（P3 只有 bundle）；{@link #bundle()} 是便捷读法
 * @param activeConditions 已激活的条件（P3 无 → 空列表）
 * @param mergesFireZones  所选技能里有防火专家（{@code fireResistanceEnabled}），起火点减 1
 * @param unknownModifiers 本次选择实际遇到、catalog 未登记的 modifier 名（去重、排序、不可变，不含全量审计）
 */
public record BuildEffects(EffectiveModifiers effective, List<String> activeConditions,
                           boolean mergesFireZones, Set<String> unknownModifiers) {

    /** 技能动态名（healthScaled reload；04 §2.5）的前缀：不参与 P3 的常驻折叠。 */
    static final String LAST_CHANCE_RELOAD_PREFIX = "lastChanceReloadCoefficient";

    /** 技能的统一消耗品装填系数，见 {@link #spreadReloadFactor}。 */
    static final String RELOAD_FACTOR = "reloadFactor";

    public BuildEffects {
        effective = effective == null ? EffectiveModifiers.identity() : effective;
        activeConditions = activeConditions == null ? List.of() : List.copyOf(activeConditions);
        TreeSet<String> sortedUnknown = new TreeSet<>();
        if (unknownModifiers != null) {
            for (String name : unknownModifiers) {
                if (name != null) sortedUnknown.add(name);
            }
        }
        unknownModifiers = sortedUnknown.isEmpty() ? Set.of()
                : Collections.unmodifiableSet(sortedUnknown);
    }

    /** 折叠后的三桶（coef / bonus / cap），直接传给 Orchestrator / Derived；空贡献时为 identity。 */
    public ModifierBundle bundle() {
        return effective.bundle();
    }

    /** 标准目录（{@link ModifierCatalog#standard()}）。 */
    public static BuildEffects resolve(Ship ship, Build build, GameParamsIndex index) {
        return resolve(ship, build, index, ModifierCatalog.standard());
    }

    /**
     * 解析一次 Build：提取 option 查找表 → 收集常驻贡献 → 按 op 折叠。
     *
     * <p>防御性归一：build / catalog 为 null 时分别按 {@link Build#stock(Ship)} / 标准目录处理；
     * ship 为 null 时只折标量值（speciesValues 取不到列 → 跳过）。未知 key 直接忽略（不抛）。</p>
     */
    public static BuildEffects resolve(Ship ship, Build build, GameParamsIndex index, ModifierCatalog catalog) {
        Build b = build == null ? Build.stock(ship) : build;
        ModifierCatalog cat = catalog == null ? ModifierCatalog.standard() : catalog;
        OptionExtractor.Result options = OptionExtractor.extract(index, cat);
        List<ModifierValue> contributions = contributions(b, options, cat);
        Set<String> unknown = new TreeSet<>();
        String species = ship == null ? null : ship.species();
        ModifierBundle bundle = fold(contributions, species, cat, unknown);
        boolean mergesFireZones = b.skills().stream()
                .map(key -> lookup(options.skillTraitsByKey(), key))
                .anyMatch(traits -> traits != null && traits.mergesFireZones());
        return new BuildEffects(new EffectiveModifiers(bundle), List.of(), mergesFireZones, unknown);
    }

    /**
     * 收集本次选择的常驻贡献（按 modernizations → skills → signals；key 已由 {@link Build} 排序去重）。
     * talents 不折；找不到的 key 忽略；skills 跳过 lastChanceReloadCoefficient* 动态名。
     */
    private static List<ModifierValue> contributions(Build build, OptionExtractor.Result options,
                                                     ModifierCatalog catalog) {
        List<ModifierValue> out = new ArrayList<>();
        if (options == null) return out;

        for (String key : build.modernizations()) {
            EquipmentTable.Modernization m = lookup(options.modernizationByKey(), key);
            if (m != null) addAll(out, m.modifiers());
        }
        for (String key : build.skills()) {
            EquipmentTable.Skill s = lookup(options.skillByKey(), key);
            if (s == null) continue;
            addSkillModifiers(out, s.modifiers());
            OptionExtractor.SkillTraits traits = lookup(options.skillTraitsByKey(), key);
            spreadReloadFactor(out, s.modifiers(),
                    traits == null ? Set.of() : traits.reloadExcludedConsumables(), catalog);
        }
        for (String key : build.signals()) {
            SignalsTable.Signal s = lookup(options.signalByKey(), key);
            if (s != null) addAll(out, s.modifiers());
        }
        return out;
    }

    private static <T> T lookup(Map<String, T> byKey, String key) {
        return byKey == null ? null : byKey.get(key);
    }

    private static void addAll(List<ModifierValue> out, List<ModifierValue> modifiers) {
        if (modifiers == null) return;
        for (ModifierValue mv : modifiers) {
            if (mv != null) out.add(mv);
        }
    }

    /** 技能顶层 modifiers 过滤：跳过 lastChanceReloadCoefficient* 动态名（P5 才按失血比例求值）。 */
    static void addSkillModifiers(List<ModifierValue> out, List<ModifierValue> modifiers) {
        if (modifiers == null) return;
        for (ModifierValue mv : modifiers) {
            if (mv == null || isDynamicSkillModifier(mv.name())) continue;
            out.add(mv);
        }
    }

    /**
     * 把 {@code reloadFactor} 摊成各消耗品的装填系数（{@code CommonConsumables/ConsumableUtils.py:11-24}；
     * modifiers.rs {@code reload_factor_targets}）：{@code otherConsumablesReloadTime} 加上每个
     * {@code <type>ReloadCoeff}，跳过 {@code excluded} 里的类型和 catalog 没有的名字。
     */
    static void spreadReloadFactor(List<ModifierValue> out, List<ModifierValue> modifiers,
                                   Set<String> excluded, ModifierCatalog catalog) {
        if (modifiers == null) return;
        for (ModifierValue mv : modifiers) {
            if (mv == null || !RELOAD_FACTOR.equals(mv.name())) continue;
            List<String> targets = new ArrayList<>();
            targets.add("otherConsumablesReloadTime");
            for (String type : ConsumablesBuilder.CONSUMABLES_WITH_RELOAD_COEFFICIENTS) {
                if (!excluded.contains(type)) targets.add(type + "ReloadCoeff");
            }
            for (String name : targets) {
                if (catalog.known(name)) out.add(new ModifierValue(name, mv.value(), mv.speciesValues()));
            }
        }
    }

    /** 是否是以 {@code lastChanceReloadCoefficient} 开头的技能动态名（04 §2.5 / §5.4）。 */
    static boolean isDynamicSkillModifier(String name) {
        return name != null && name.startsWith(LAST_CHANCE_RELOAD_PREFIX);
    }

    /**
     * 按 catalog 折叠一批贡献（package-private，便于无 GameParams 的单测）。
     *
     * <p>初值取 {@code meta.base}（mul=1.0、add=0.0、cap 的客户端默认值）；同一名字的多次贡献按 op 合并。
     * 未登记名字进 {@code unknownModifiers}（不折）；缺 species 列 / 非有限值 → 跳过。
     * 无任何贡献 → {@link ModifierBundle#identity()}。</p>
     *
     * @param contributions    待折的 modifier 值（按来源顺序；null 元素忽略）
     * @param species          该船 species（{@code Ship.species()}；可空 → 仅 value 生效）
     * @param catalog          折叠规则目录；null → 标准目录
     * @param unknownModifiers 未登记名字的收集槽（调用方持有；null → 丢弃）
     */
    static ModifierBundle fold(Collection<ModifierValue> contributions, String species,
                               ModifierCatalog catalog, Set<String> unknownModifiers) {
        if (contributions == null || contributions.isEmpty()) return ModifierBundle.identity();
        ModifierCatalog cat = catalog == null ? ModifierCatalog.standard() : catalog;
        Map<String, Double> coef = new LinkedHashMap<>();
        Map<String, Double> bonus = new LinkedHashMap<>();
        Map<String, Double> cap = new LinkedHashMap<>();

        for (ModifierValue mv : contributions) {
            if (mv == null) continue;
            String name = mv.name();
            if (name == null || name.isBlank()) continue;
            ModifierMeta meta = cat.meta(name);
            if (meta == null) {
                // 未登记：不折、不抛；收集去重排序（调用方可以是 TreeSet）。
                if (unknownModifiers != null) unknownModifiers.add(name);
                continue;
            }
            Double value = speciesValue(mv, species);
            if (value == null || !Double.isFinite(value)) continue; // 缺列 / 坏值：跳过，不拿恒等值补
            switch (meta.op()) {
                case MUL -> coef.merge(name, meta.base() * value, (a, b) -> a * b);
                case ADD -> bonus.merge(name, meta.base() + value, Double::sum);
                case MIN -> cap.merge(name, Math.min(meta.base(), value), Math::min);
                case MAX -> cap.merge(name, Math.max(meta.base(), value), Math::max);
            }
        }

        if (coef.isEmpty() && bonus.isEmpty() && cap.isEmpty()) return ModifierBundle.identity();
        return ModifierBundle.of(coef, bonus, cap);
    }

    /** 按 species 取一条 ModifierValue 的标量：value 优先，否则 speciesValues[species]；缺列 → null。 */
    static Double speciesValue(ModifierValue mv, String species) {
        if (mv == null) return null;
        if (mv.value() != null) return mv.value();
        if (species == null || mv.speciesValues() == null) return null;
        return mv.speciesValues().get(species);
    }
}
