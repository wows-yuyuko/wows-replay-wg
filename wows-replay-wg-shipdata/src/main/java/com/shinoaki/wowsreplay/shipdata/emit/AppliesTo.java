package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** 选项适用范围（04 文档 §3.1）。空数组可省略。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AppliesTo(List<String> ships, List<String> excludes, List<String> shipTypes,
                        List<Integer> tiers, List<String> nations, List<String> groups) {
}