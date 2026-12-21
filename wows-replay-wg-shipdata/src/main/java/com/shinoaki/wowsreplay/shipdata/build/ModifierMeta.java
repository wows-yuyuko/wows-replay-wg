package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.emit.ModifierMetaTable;

import java.util.Objects;

/**
 * 一个 modifier 名的折叠规则和展示元数据（04 文档 §3.2）。
 *
 * @param op      折叠方式（必填）
 * @param base    该 op 的恒等值：mul=1.0、add=0.0、cap 的客户端默认值
 * @param measure 展示单位（05 §5.5 词表；可空）
 * @param digits  显示小数位（可空）
 * @param positive 是否正向（只用于展示着色；可空）
 * @param titleKey 可选 i18n key（可空）
 */
public record ModifierMeta(ModifierOp op, double base, String measure, Integer digits,
                           Boolean positive, String titleKey) {

    public ModifierMeta {
        Objects.requireNonNull(op, "op");
        if (!Double.isFinite(base)) throw new IllegalArgumentException("base must be finite: " + base);
    }

    public static ModifierMeta of(ModifierOp op, double base) {
        return new ModifierMeta(op, base, null, null, null, null);
    }

    /** 转成 05 §5.5 的 {{@code modifiers[name]}} 值。 */
    public ModifierMetaTable.Meta toEmit() {
        return new ModifierMetaTable.Meta(op.wire(), base, measure, digits, positive, titleKey);
    }
}
