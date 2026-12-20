package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code meta/tech-tree.json}（05 文档 §5.6）：全部来自 Ship 实体（level/group/nextShips/造价）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TechTreeTable(int schema, List<Nation> nations) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Nation(String nation, String species, List<Ship> ships) {
    }

    /** {@code next} 为后继 shipId 列表；不需 region/regionID（前端按 nation 分组）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ship(long id, String index, String name, int tier, String group, String species,
                       String nation, Cost cost, List<Long> next) {
    }
}
