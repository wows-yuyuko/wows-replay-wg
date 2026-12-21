package com.shinoaki.wowsreplay.shipdata.build;

/** 同名 modifier 的折叠方式（04 文档 §2.1）。契约 wire：mul / add / min / max。 */
public enum ModifierOp {
    MUL("mul"),
    ADD("add"),
    MIN("min"),
    MAX("max");

    private final String wire;

    ModifierOp(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}
