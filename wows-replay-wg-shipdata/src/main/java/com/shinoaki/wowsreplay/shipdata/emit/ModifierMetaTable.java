package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * {@code meta/modifier-meta.json}：修饰符名 → 折叠方式/单位/正负/显示格式（04 文档 §3.2）。
 *
 * <p>{@code op = mul|add|max|min}；未登记的 modifier 名进编译报告 {@code unknownModifiers}。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModifierMetaTable(int schema, Map<String, Meta> modifiers) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Meta(String op, Double base, String measure, Integer digits, Boolean positive, String titleKey) {
    }
}
