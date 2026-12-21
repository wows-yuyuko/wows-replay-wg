package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;

/**
 * 工厂消费的「生效数值」形状（04 §5.1）：P3 只有 {@link ModifierBundle}；P5 再扩
 * （spotterRangeCoef / reload 通道倍率等，届时再定字段，不提前造结构）。
 *
 * <p>null bundle 归一成 {@link ModifierBundle#identity()}（防御性；正常路径永远非 null）。</p>
 */
public record EffectiveModifiers(ModifierBundle bundle) {

    public EffectiveModifiers {
        bundle = bundle == null ? ModifierBundle.identity() : bundle;
    }

    /** 恒等（= 无任何常驻修正，行为同 stock 的 bundle）。 */
    public static EffectiveModifiers identity() {
        return new EffectiveModifiers(ModifierBundle.identity());
    }
}
