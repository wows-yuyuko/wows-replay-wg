package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code meta/equipment.json}：升级品 + 舰长技能（05 文档 §5.2）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EquipmentTable(int schema, List<Modernization> modernizations, List<Skill> skills) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Modernization(String key, String name, String description, String icon, Integer slot,
                                Boolean unique, AppliesTo appliesTo, List<ModifierValue> modifiers,
                                List<Trigger> triggers) {
    }

    /** {@code name} 是新版 {@code UPPER_SNAKE} 主 key；{@code nameAlt} 是旧版拼写 fallback。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Skill(String key, String name, String nameAlt, String description, String icon,
                        Integer tier, List<String> species, Integer points, Boolean epic,
                        List<ModifierValue> modifiers, List<Trigger> triggers) {
    }
}
