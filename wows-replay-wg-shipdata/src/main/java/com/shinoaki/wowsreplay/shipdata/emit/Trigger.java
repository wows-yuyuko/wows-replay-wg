package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 触发/动态项描述（04 文档 §3.4）：{@code kind = binary|stacking|heat|healthScaled}。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Trigger(String kind, String key, String descKey) {
}
