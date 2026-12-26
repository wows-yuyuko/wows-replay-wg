package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** {@code meta/equipment.json}：升级品 + 舰长技能（05 文档 §5.2）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EquipmentTable(int schema, List<Modernization> modernizations, List<Skill> skills) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Modernization(String key, String name, String description, String icon, Integer slot,
                                Boolean unique, AppliesTo appliesTo, List<ModifierValue> modifiers,
                                List<Trigger> triggers) {
    }

    /**
     * {@code name} 是新版 {@code UPPER_SNAKE} 主 key；{@code nameAlt} 是旧版拼写 fallback。
     * {@code points} 是各舰种里最高的点数；各舰种不一样时，{@code pointsBySpecies} 给出每个舰种的点数，都一样就省略。
     * {@code uiTrigger} = 客户端把它当触发型技能展示（{@code uiTreatAsTrigger}），不是就省略。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Skill(String key, String name, String nameAlt, String description, String icon,
                        Integer tier, List<String> species, Integer points, Map<String, Integer> pointsBySpecies,
                        Boolean epic, List<ModifierValue> modifiers, List<Trigger> triggers, Boolean uiTrigger,
                        TriggeredEffects triggered, SkillTraits traits) {
    }

    /**
     * 满足触发条件后才有的加成（{@code LogicTrigger}）；不是常驻，不能和 {@code modifiers} 一起折叠。
     * {@code modifiers} = 触发后；{@code firstTimeModifiers} = 仅第一次触发；
     * {@code stages} = 按次数分档（怒火满腔），每一档是这一次新增的。三项都没有 → 整个省略。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TriggeredEffects(List<ModifierValue> modifiers, List<ModifierValue> firstTimeModifiers,
                                   List<Stage> stages) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stage(int count, List<ModifierValue> modifiers) {
    }

    /**
     * 技能的非数值控制项（数据源，供外部实现折叠 / 应用加成）：
     * {@code reloadExcludedConsumables} = 技能 {@code excludedConsumables}（{@code reloadFactor} 不作用的消耗品类型）；
     * {@code mergesFireZones} = 技能 {@code fireResistanceEnabled}（防火专家：起火点减 1）。都没有 → traits 省略。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SkillTraits(List<String> reloadExcludedConsumables, Boolean mergesFireZones) {
    }
}
