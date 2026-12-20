package com.shinoaki.wowsreplay.shipdata.model;

import java.util.Map;

/** 组件按需视图：组件名 + 原始字段表（A_Hull / A_Artillery / A_FireControl…）。 */
public record ComponentUnit(String name, Map<String, Object> fields) {

    /** 由 Ship 字段值或 Unit 实体字段构建；非 dict 返回 null。 */
    public static ComponentUnit of(String name, Object raw) {
        Map<String, Object> fields = Fields.asMap(raw);
        return fields == null ? null : new ComponentUnit(name, fields);
    }
}
