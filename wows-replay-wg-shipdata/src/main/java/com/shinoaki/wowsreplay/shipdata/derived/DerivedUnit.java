package com.shinoaki.wowsreplay.shipdata.derived;

/**
 * 派生值的单位（产物 {@code stats.stock.derived[].unit}）。
 *
 * <p>对应 wows-ship-stats {@code DerivedValue} 的 11 个变体。</p>
 */
public enum DerivedUnit {
    Count("count"),
    Hp("hp"),
    DamagePerMinute("hp/min"),
    Meters("m"),
    Seconds("s"),
    FiresPerMinute("fires/min"),
    TorpedoesPerMinute("torpedoes/min"),
    Percent("%"),
    Ratio("ratio"),
    DamagePerSecond("hp/s"),
    Km("km");

    private final String wire;

    DerivedUnit(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}
