package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * {@code meta/skill-grid.json}：各舰种技能网格（05 文档 §5.4）。
 *
 * <p>格位布局来自内置布局常量表（移植 wows-toolkit {@code scripts/skill_grids.json}），不来自 GameParams；
 * 技能名/描述/点数/修饰符在 {@code equipment.json.skills[]}。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SkillGridTable(int schema, Map<String, Grid> grids) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Grid(List<List<Cell>> rows) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Cell(String key, Integer tier, Integer column, String group) {
    }
}
