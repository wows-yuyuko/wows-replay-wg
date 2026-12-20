package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.ArmorMaterials;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

import java.util.List;
import java.util.Map;

/**
 * 装甲分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code armor} 与 {@code armor_list_min_max}，
 * 350-435 行；客户端 {@code ma6320f36/ttx/FactoryArmor.py:5 createArmorTTX}）。
 */
public final class ArmorFactory {

    /**
     * 无归类装甲时的默认极值（{@code PreprocessedArmor.py:8} 的 armorMin/armorMax 种子，
     * {@code ArmorConstants.DEFAULT_LOWEST_ARMOR_THICKNESS}；factories.rs:350）。
     */
    private static final double DEFAULT_LOWEST_ARMOR_THICKNESS = 6.0;

    private ArmorFactory() {
    }

    /**
     * {@code hullArmor} 为 null 或空 → null（factories.rs:410-412）。
     *
     * <p>先对 hull 装甲表求归类装甲的 (min, max)；再对每个主炮装甲表求 (min, max)，存在至少一个
     * map 时 {@code min = min(hullMin, artiMin)}、{@code max = max(hullMax, artiMax)}
     * （{@code FactoryArmor.py:7-12}；artillery 侧是合并所有主炮塔的 {@code getArmorDictByComponent}）。</p>
     *
     * <p>装甲表 key = {@code (model_index << 16) | materialId}；材质取低字节
     * （{@code Avatar.py:1386} 的 {@code & 255}），经 {@link ArmorMaterials#collisionMaterialName(int)}
     * 映射后用 {@link ArmorMaterials#armorTypeClassifies(String)}（{@code getArmorType}）归类；
     * 只计厚度 &gt; 0 的板。该表已被 ComponentsFactory 展平，同材质不同 model 的层各自是一条 entry。</p>
     *
     * <p>约定：调用方只传非空主炮 armor map；若传入空 map，仍按 Rust 语义得 (6, 6) 参与合并。
     * 列表为 null 视为无主炮装甲。</p>
     */
    public static ShipStats.Armor armor(Map<Long, Double> hullArmor, List<Map<Long, Double>> artilleryArmorMaps) {
        if (hullArmor == null || hullArmor.isEmpty()) return null;

        MinMax hull = armorListMinMax(hullArmor);

        Double artilleryMin = null;
        Double artilleryMax = null;
        if (artilleryArmorMaps != null) {
            for (Map<Long, Double> map : artilleryArmorMaps) {
                if (map == null) continue; // Rust 不会收到 null map；防御性跳过
                MinMax m = armorListMinMax(map);
                artilleryMin = artilleryMin == null ? m.min() : minNum(artilleryMin, m.min());
                artilleryMax = artilleryMax == null ? m.max() : maxNum(artilleryMax, m.max());
            }
        }

        double min;
        double max;
        if (artilleryMin != null) {
            min = minNum(hull.min(), artilleryMin);
            max = maxNum(hull.max(), artilleryMax);
        } else {
            min = hull.min();
            max = hull.max();
        }
        return new ShipStats.Armor(min, max);
    }

    /** 一个装甲表归类板的 (min, max)；无归类板 / 全 &lt;= 0 → 6 / 6（{@code PreprocessedArmor.py:7-15}）。 */
    private static MinMax armorListMinMax(Map<Long, Double> armor) {
        double min = DEFAULT_LOWEST_ARMOR_THICKNESS;
        double max = DEFAULT_LOWEST_ARMOR_THICKNESS;
        boolean found = false;

        for (Map.Entry<Long, Double> entry : armor.entrySet()) {
            Long key = entry.getKey();
            Double thickness = entry.getValue();
            if (key == null || thickness == null) continue; // 防御性；ComponentsFactory 已过滤 null
            int materialId = (int) (key & 0xFFL);
            if (!ArmorMaterials.armorTypeClassifies(ArmorMaterials.collisionMaterialName(materialId))) {
                continue;
            }
            if (thickness <= 0.0) continue;
            if (found) {
                min = minNum(min, thickness);
                max = maxNum(max, thickness);
            } else {
                min = thickness;
                max = thickness;
                found = true;
            }
        }
        return new MinMax(min, max);
    }

    private record MinMax(double min, double max) {
    }

    /** Rust {@code f32::min}：忽略 NaN（IEEE minNum，任一为 NaN 返回另一个）。 */
    private static double minNum(double a, double b) {
        if (Double.isNaN(a)) return b;
        if (Double.isNaN(b)) return a;
        return Math.min(a, b);
    }

    /** Rust {@code f32::max}：忽略 NaN（IEEE maxNum，任一为 NaN 返回另一个）。 */
    private static double maxNum(double a, double b) {
        if (Double.isNaN(a)) return b;
        if (Double.isNaN(b)) return a;
        return Math.max(a, b);
    }
}
