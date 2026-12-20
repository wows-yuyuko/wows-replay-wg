package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * TTX 公式常量（移植 wows-toolkit {@code ttx/constants.rs}；每条注明客户端/参考实现出处）。
 * Java 侧统一 {@code double}（参考实现是 f32）。
 */
public final class Constants {

    private Constants() {
    }

    /** {@code KM_TO_M = 1000.0}（me658a8e4.py:41）。 */
    public static final double KM_TO_M = 1000.0;

    /** 1 GameParams BigWorld 单位 = 30 m（wows-core units.rs）。 */
    public static final double BW_TO_METERS = 30.0;

    /** {@code BW_TO_BALLISTIC = 30.0}（鱼雷射程 maxDist × 30 / 1000 = km；constants.rs）。 */
    public static final double BW_TO_BALLISTIC = 30.0;

    /** {@code BALLISTIC_TO_BW = 1 / 30}。 */
    public static final double BALLISTIC_TO_BW = 1.0 / 30.0;

    /** 1 船模/回放距离单位 = 15 m。 */
    public static final double BW_TO_SHIP = 15.0;

    /** {@code SHIP_TO_BW = 1 / 15}。 */
    public static final double SHIP_TO_BW = 1.0 / BW_TO_SHIP;

    /** {@code PORT_SHIP_TIME_SCALE = 2.61}（m63fc2621.py:45；舵/潜平面时间 raw*2/2.61）。 */
    public static final double PORT_SHIP_TIME_SCALE = 2.61;

    /** {@code BW_KNOTS_TO_MPS = 1.852/3.6 * SHIP_TO_BW * PORT_SHIP_TIME_SCALE}（~0.0895）。 */
    public static final double BW_KNOTS_TO_MPS = 1.852 / 3.6 * SHIP_TO_BW * PORT_SHIP_TIME_SCALE;

    /** {@code TORPEDO_DAMAGE_CONSTANT = 3.0}（me658a8e4.py:90；鱼雷伤害 alpha/3 + damage）。 */
    public static final double TORPEDO_DAMAGE_CONSTANT = 3.0;

    /** {@code HULL_HEALTH_ROUND = 50}（me658a8e4.py:50；血量向上取整到 50 的倍数）。 */
    public static final double HULL_HEALTH_ROUND = 50.0;

    /** {@code DEFAULT_UW_DAMAGE_COEFF = 0.333}（floodNodes[0][0] 缺省=无鱼雷防护）。 */
    public static final double DEFAULT_UW_DAMAGE_COEFF = 0.333;

    /** {@code SMALL_SHELL_MAX_DIAMETER = 0.149 m}（isSmallGun 门槛，ConstantsShip 反编译值）。 */
    public static final double SMALL_SHELL_MAX_DIAMETER_M = 0.149;

    /** {@code SMALL_PROJECTILE_MAX_DIAMETER = 0.16 m}（isSmallProjectile 门槛）。 */
    public static final double SMALL_PROJECTILE_MAX_DIAMETER_M = 0.16;

    /** {@code HEAVY_CRUISER_SHELL_DIAMETER = 0.19 m}（AP 重巡口径门槛，ModifiersApply.py:26）。 */
    public static final double HEAVY_CRUISER_SHELL_DIAMETER_M = 0.19;

    /** {@code MAX_SMALL_CATEGORY_LEVEL = 7}（higher tier 走 burnChanceFactorHighLevel）。 */
    public static final int MAX_SMALL_CATEGORY_LEVEL = 7;

    /**
     * 水平散布半轴（BigWorld 单位）：{@code min_r + dist_km * BALLISTIC_TO_BW * 1000 * (ideal_r - min_r) / ideal_distance}。
     * 出处：{@code getEllipse}（md938aab1.py:209-228）/ constants.rs dispersion_horizontal。
     */
    public static double dispersionHorizontal(double minRadius, double idealRadius, double idealDistance,
                                              double distKm, double idealRadiusCoef) {
        double minR = minRadius * idealRadiusCoef;
        double idealR = idealRadius * idealRadiusCoef;
        return minR + distKm * BALLISTIC_TO_BW * KM_TO_M * (idealR - minR) / idealDistance;
    }

    /**
     * 垂直/水平散布比（getClampedCoeff，md938aab1.py:14-28）：按 {@code delim*max_dist} 分两段线性插值。
     */
    public static double clampedDispersionCoeff(double radiusOnZero, double radiusOnDelim, double radiusOnMax,
                                                double delim, double distKm, double maxDistKm) {
        double delimDist = maxDistKm * delim;
        double f = distKm / delimDist;
        if (f < 1.0) {
            return lerp(radiusOnZero, radiusOnDelim, f);
        }
        return lerp(radiusOnDelim, radiusOnMax, (distKm - delimDist) / (maxDistKm - delimDist));
    }

    /** 散布曲线原始七字段（{@code getEllipse} 的 params；单位混合，故全是 f32 语义的 double）。 */
    public record DispersionCurve(double minRadius, double idealRadius, double idealDistance,
                                  double radiusOnZero, double radiusOnDelim, double radiusOnMax, double delim) {
        public static DispersionCurve of(Components.Gun gun) {
            if (gun == null || !gun.hasDispersionCurve()) return null;
            return new DispersionCurve(gun.minRadius(), gun.idealRadius(), gun.idealDistance(),
                    gun.radiusOnZero(), gun.radiusOnDelim(), gun.radiusOnMax(), gun.delim());
        }
    }

    /** 散布椭圆两半轴：BigWorldDistance 单位（×{@link #BW_TO_METERS}=30 = 卡面米，与 Rust `.to_meters()` 一致）。 */
    public record DispersionEllipse(double horizontal, double vertical) {
        public double horizontalMeters() { return horizontal * BW_TO_METERS; }
        public double verticalMeters() { return vertical * BW_TO_METERS; }
    }

    /** 完整 {@code getEllipse}（md938aab1.py:209-228）：dist 先夹到 maxDist；vertical = horizontal × coeff。 */
    public static DispersionEllipse dispersionEllipse(DispersionCurve curve, double distKm, double maxDistKm,
                                                     double idealRadiusCoef) {
        double clamped = Math.min(distKm, maxDistKm);
        double h = dispersionHorizontal(curve.minRadius(), curve.idealRadius(), curve.idealDistance(),
                clamped, idealRadiusCoef);
        double coeff = clampedDispersionCoeff(curve.radiusOnZero(), curve.radiusOnDelim(), curve.radiusOnMax(),
                curve.delim(), clamped, maxDistKm);
        return new DispersionEllipse(h, h * coeff);
    }

    /** 线性插值，factor 上限 1.0（md938aab1.py:31-34）。 */
    private static double lerp(double a, double b, double factor) {
        return a + (b - a) * Math.min(factor, 1.0);
    }
}