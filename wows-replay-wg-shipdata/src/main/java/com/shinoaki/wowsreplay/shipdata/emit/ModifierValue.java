package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/** 一条修饰符取值（04 文档 §3.1）。按舰种取值不同时用 {@code speciesValues}。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModifierValue(String name, Double value, Map<String, Double> speciesValues) {
}
