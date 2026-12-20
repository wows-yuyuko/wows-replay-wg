package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code meta/talents.json}：传奇舰长天赋（05 文档 §5.3）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TalentsTable(int schema, List<Talent> talents) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Talent(String key, String name, String description, String commander, String icon,
                         List<ModifierValue> modifiers, List<Trigger> triggers) {
    }
}
