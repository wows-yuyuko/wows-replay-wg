package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** {@code meta/commanders.json}：舰长精简版（取代旧 1.6MB 导出，05 文档 §5.3）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommandersTable(int schema, List<Commander> commanders) {

    public static final int SCHEMA = 1;

    /**
     * {@code id} 是 GameParams 数字 id（回放里的 {@code commander_id}）；{@code personName} 是人名的 IDS key，
     * 译文优先查它，查不到再查 {@code name}；{@code nations} 是能指挥的国家，空 = 不限；
     * {@code peculiarity} 是联动 / 活动标识，普通舰长省略；{@code skillOverrides} 只列和标准技能不一样的，没有就省略。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Commander(long id, String index, String key, String name, String personName,
                            String nation, List<String> nations, Boolean unique, String peculiarity,
                            List<String> talents, List<String> skills,
                            List<SkillOverride> skillOverrides,
                            List<UniqueSkill> uniqueSkills, String icon) {
    }

    /**
     * 这位舰长的某个技能和 {@code equipment.skills[]} 里的标准版不一样（强化技能）。
     * 列出来的几项整体替换标准版的同名字段，不是合并：缺省 = 没有，不是「同标准版」。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SkillOverride(String key, Boolean epic, List<ModifierValue> modifiers,
                                EquipmentTable.TriggeredEffects triggered, EquipmentTable.SkillTraits traits) {
    }

    /**
     * 传奇舰长的一条天赋。{@code talent} 对应 {@code talents.json} 的 key；同一条天赋在常规 / 行动模式下数值可以不同，
     * 各占一项，用 {@code battleGroup} 区分。{@code modifiers} 是基础值；分档的天赋真实数值在 {@code levels} 里，
     * 第 N 项 = 第 N 档，只写和基础值不同的。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UniqueSkill(String key, String talent, String battleGroup, Integer sortIndex, Integer maxTriggers,
                              String trigger, Activation activation, List<ModifierValue> modifiers,
                              List<Level> levels) {
    }

    /**
     * 天赋的触发条件，字段名沿用 GameParams：{@code type} = 激活器类型；{@code values} = 数值条件
     * （{@code requiredCount} / {@code damageIncrement} / {@code thresholdPerMaxHealth}…，为 0 的省略）；
     * {@code parts} = 要同时满足的子条件（{@code AllInGroupActivator}）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Activation(String type, List<Integer> ribbons, List<String> damageTypes,
                             Map<String, Double> values, List<Activation> parts) {
    }

    /**
     * 分档天赋的一档：{@code activation} 是这一档改掉的条件数值，{@code modifiers} 是激活这一档时新增的加成。
     * 前面几档不会失效，所以 {@code totals} 给出到这一档为止的累计值（客户端天赋面板显示的就是它），
     * 只列和 {@code modifiers} 不同的；展示用 {@code modifiers} 叠上 {@code totals}。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Level(Map<String, Double> activation, List<ModifierValue> modifiers, List<ModifierValue> totals) {
    }
}
