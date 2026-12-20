package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** {@code meta/commanders.json}：舰长精简版（取代旧 1.6MB 导出，05 文档 §5.3）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommandersTable(int schema, List<Commander> commanders) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Commander(String key, String name, String nation, Boolean unique,
                            List<String> talents, List<String> skills,
                            Map<String, Double> skillInstances,
                            List<UniqueSkill> uniqueSkills, String icon) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UniqueSkill(String key, List<ModifierValue> modifiers, String trigger) {
    }
}
