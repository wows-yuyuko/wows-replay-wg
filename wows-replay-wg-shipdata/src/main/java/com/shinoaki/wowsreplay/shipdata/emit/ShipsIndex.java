package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code meta/ships-index.json}：全船轻量索引（05 文档 §5.1）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ShipsIndex(int schema, List<Entry> ships) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Entry(long id, String index, String name, int tier, String species, String nation, String group) {
    }
}
