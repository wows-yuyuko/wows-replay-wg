package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code meta/signals.json}：信号旗（05 文档 §5.3）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SignalsTable(int schema, List<Signal> signals) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Signal(String key, String name, String description, String icon, Integer sortOrder,
                         List<ModifierValue> modifiers) {
    }
}
