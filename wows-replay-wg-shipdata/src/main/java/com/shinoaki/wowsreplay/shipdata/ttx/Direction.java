package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * 数值方向（越大越好 / 越小越好），对应产物 {@code view.rows[].positive}。
 */
public enum Direction {
    HIGHER("higher"),
    LOWER("lower");

    private final String wire;

    Direction(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}
