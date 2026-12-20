package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * 卡面值的单位标记（对应 wows-toolkit {@code wows-ship-stats/src/stat.rs} 的 {@code Unit}）。
 */
public enum Unit {
    Hp("hp", " hp"),
    HpPerMinute("hp/min", " hp/min"),
    HpPerSecond("hp/s", " hp/s"),
    FiresPerMinute("fires/min", " fires/min"),
    TorpedoesPerMinute("torpedoes/min", " torpedoes/min"),
    Knots("kn", " kn"),
    Seconds("s", " s"),
    Meters("m", " m"),
    MetersPerSecond("m/s", " m/s"),
    Km("km", " km"),
    Millimeters("mm", " mm"),
    /** 0–100（不是 0–1）。 */
    Percent("percent 0-100", "%"),
    DegreesPerSecond("deg/s", " deg/s"),
    Degrees("deg", " deg"),
    Count("count", ""),
    Ratio("ratio", ""),
    /** 潜艇水面电池回充：每秒回充的潜航秒数。 */
    DiveCapacityPerSecond("s of dive capacity per s", "/s"),
    Flag("yes/no", "");

    private final String wire;
    private final String suffix;

    Unit(String wire, String suffix) {
        this.wire = wire;
        this.suffix = suffix;
    }

    /** 单位名（产物/日志用）。 */
    public String wire() {
        return wire;
    }

    /** 值后显示的短后缀。 */
    public String suffix() {
        return suffix;
    }
}
