package com.shinoaki.wowsreplay.shipdata.view;

/**
 * {@code view.rows[].format} 取值（05 文档 §3.3）；不认识的 format 前端按 {@link #RAW} 输出。
 */
public enum ViewFormat {
    INT("int"),
    DEC0("dec0"),
    DEC1("dec1"),
    DEC2("dec2"),
    KM1("km1"),
    KM2("km2"),
    SEC1("sec1"),
    SEC2("sec2"),
    KN0("kn0"),
    KN1("kn1"),
    M0("m0"),
    MM0("mm0"),
    PCT0("pct0"),
    PCT1("pct1"),
    RATIO("ratio"),
    BOOL("bool"),
    RAW("raw");

    private final String wire;

    ViewFormat(String wire) {
        this.wire = wire;
    }

    /** 产物里的 format 字符串。 */
    public String wire() {
        return wire;
    }
}
