package com.shinoaki.wowsreplay.shipdata.ttx;

import java.util.Map;

/**
 * 修饰符折叠结果：{@code coef}（乘性，恒等 1.0）/ {@code bonus}（加性，恒等 0.0）/ {@code cap}（极值，可空）。
 *
 * <p>P2 stock 卡只用 {@link #identity()}；真实折叠值由外部实现（读 equipment.json + modifier-meta.json）自行填入。</p>
 */
public final class ModifierBundle {

    private static final ModifierBundle IDENTITY = new ModifierBundle(Map.of(), Map.of(), Map.of());

    private final Map<String, Double> coefficients;
    private final Map<String, Double> bonuses;
    private final Map<String, Double> caps;

    private ModifierBundle(Map<String, Double> coefficients, Map<String, Double> bonuses,
                           Map<String, Double> caps) {
        this.coefficients = coefficients;
        this.bonuses = bonuses;
        this.caps = caps;
    }

    public static ModifierBundle identity() {
        return IDENTITY;
    }

    public static ModifierBundle of(Map<String, Double> coefficients, Map<String, Double> bonuses,
                                    Map<String, Double> caps) {
        return new ModifierBundle(Map.copyOf(coefficients), Map.copyOf(bonuses), Map.copyOf(caps));
    }

    public static ModifierBundle ofCoef(Map<String, Double> coefficients) {
        return of(coefficients, Map.of(), Map.of());
    }

    /** 乘性修饰符（MULTIPLICATIVE）；未登记 → 1.0。 */
    public double coef(String name) {
        return coefficients.getOrDefault(name, 1.0);
    }

    /** 加性修饰符（ADDITIVE）；未登记 → 0.0。 */
    public double bonus(String name) {
        return bonuses.getOrDefault(name, 0.0);
    }

    /** ABSOLUTE 极值修饰符的当前值（如 GMMaxDistAbsoluteCap）；缺省 null。 */
    public Double cap(String name) {
        return caps.get(name);
    }

    /**
     * 按名字自身分类把单个 modifier 作用到 base：在 coefficients → base × coef；在 bonuses →
     * base + bonus；都不在 → base 不变（Rust {@code ModifierBundle::apply}，modifiers.rs:331-336）。
     */
    public double apply(double base, String name) {
        Double c = coefficients.get(name);
        if (c != null) return base * c;
        Double b = bonuses.get(name);
        if (b != null) return base + b;
        return base;
    }
}
