package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 造价/前置消耗。{@code gold} 仅舰船造价有；模块选项与 {@code nextShips[].requires} 为 null（省略）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Cost(Long xp, Long gold, Long cr) {
}
