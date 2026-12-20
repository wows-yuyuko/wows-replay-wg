package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;

/**
 * 一条派生统计（对应 wows-toolkit {@code wows-ship-stats/src/derived.rs:834-846} 的 {@code DerivedRow}）。
 *
 * <p>输出契约见 docs/ship-data-pipeline/05-output-contract.md §3.1：
 * {@code stat} 用 {@link DerivedStat#name()}（PascalCase），{@code unit} 用 {@link DerivedUnit#wire()}
 * （count / hp / hp/min / m / ratio …）。qualifier 与 consumable 为 null 时由产物序列化省略。</p>
 *
 * @param stat       派生量（{@link DerivedStat} 的枚举名即产物 stat 字符串）
 * @param qualifier  弹种（HE/AP/CS）或副炮组 label；无则 null
 * @param value      数值；{@link DerivedUnit#Count} 时是整数（输出转 long），其余保留 double
 * @param unit       单位
 * @param consumable 按哪个消耗品平均的卡面 label；P2 核心派生恒为 null，原样输出
 */
public record DerivedRow(DerivedStat stat, String qualifier, double value, DerivedUnit unit, String consumable) {

    /**
     * 转成产物契约行 {@link ShipVo.DerivedRow}。
     *
     * <p>value 转 {@link Number}：{@code unit == DerivedUnit.Count} 时用 {@link Math#round(double)}
     * 的 long（对齐 Rust {@code DerivedValue::Count(u32)}，如 {@code DerivedStat.MainBatteryBarrels}），
     * 其余单位保留 double（Rust f32 数值的 Java double 对应）。qualifier/consumable 原样传递。</p>
     */
    public ShipVo.DerivedRow toShipVo() {
        Number number = unit == DerivedUnit.Count ? (Number) Math.round(value) : (Number) value;
        return new ShipVo.DerivedRow(stat.name(), qualifier, number, unit.wire(), consumable);
    }
}
