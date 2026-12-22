package com.shinoaki.wowsreplay.shipdata.spi;

import java.util.Map;

/**
 * SPI：船体模型 hardpoint 朝向（yaw）数据源 —— 由其它项目实现（本库不依赖具体数据文件）。
 *
 * <p>数据来自 wows-toolkit 的 armor extract（{@code armor/vehicles/<index>.armor}，
 * {@code hull_models[].hardpoints[]} 的节点矩阵 → {@code yaw = atan2(m[8], m[10])}）或等价的
 * 模型导出。hull model 的 {@code HP_*} 硬点朝向是 by-bearing 派生（{@code FiresPerMinuteTotal} 等
 * 10 项）的唯一外部输入；不实现 / 返回空 → 这些派生按 Rust {@code coverage: None} 语义不产出。</p>
 *
 * <p><b>契约</b>：
 * <ul>
 *   <li>返回值 key = hardpoint 名（{@code HP_*}），value = yaw 度；{@code 0} 朝船头、右舷为正、
 *       范围 {@code (-180, 180]}（与 armor extract 的 {@code Hardpoint::yaw()} 一致）。</li>
 *   <li>选中的 hull 的任一 aiming mount 在 map 中缺失 → 整条 coverage 视为不可用（不出 by-bearing 行）。</li>
 *   <li>实现方可以返回 {@code null}（= 无数据）。本接口不应抛异常；抛异常时调用方按无数据处理。</li>
 *   <li>只读、无副作用、可在多线程调用（调用方不缓存结果）。</li>
 * </ul>
 */
@FunctionalInterface
public interface HullHardpointFacings {

    /** 默认实现：没有任何朝向数据。 */
    HullHardpointFacings NONE = query -> Map.of();

    /** hardpoint 名 → yaw 度；无数据返回空 map / null。 */
    Map<String, Double> facings(HullGeometryQuery query);
}
