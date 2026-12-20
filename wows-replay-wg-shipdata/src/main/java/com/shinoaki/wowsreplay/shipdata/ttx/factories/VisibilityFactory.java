package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

/**
 * 隐蔽分区（对齐 wows-toolkit {@code ttx/factories.rs} 的 {@code visibility}，1471-1604 行；
 * 客户端 {@code ma6320f36/ttx/FactoryVisibility.pyc createVisibilityTTX}，括号内为字节码偏移）。
 */
public final class VisibilityFactory {

    private VisibilityFactory() {
    }

    /**
     * <p>{@code coeff = coef("visibilityDistCoeff") * (hasBigGunArtillery ? coef("GMBigGunVisibilityCoeff") : 1)}
     * （@21/@49-58；hasBigGunArtillery = 有非小口径主炮，即 artillery 且 not artillery.isSmall）。</p>
     * <ul>
     *   <li>{@code seaDetection} = {@code hull.visibilityFactor * coeff}（@65-94）。hull 基础值缺省 → null。</li>
     *   <li>{@code seaDetectionOnFire} = {@code seaDetection + hull.visibilityCoefFire}（@97-128）；
     *       任一元缺省 → null。</li>
     *   <li>{@code detectionInSmoke} = {@code hull.visibilityCoefGKInSmoke}（@131-167；已在
     *       ComponentsFactory 做 MINIMAL_VALID_VALUE 门）。</li>
     *   <li>{@code airDetection} = {@code hull.visibilityFactorByPlane * coeff}（@278-307）。</li>
     *   <li>{@code airDetectionOnFire} = {@code airDetection + hull.visibilityCoefFireByPlane}（@310-341）；
     *       任一元缺省 → null。</li>
     *   <li>{@code mainGunRangeDetection} = {@code max(seaDetection, mgMaxDistKm)}（@188-224）；
     *       任一缺省 → null。</li>
     *   <li>{@code secondaryRangeDetection} = {@code max(seaDetection, atbaMaxDistKm)}（@227-272）；
     *       任一缺省 → null。</li>
     *   <li>{@code periscopeDepthDetection} = {@code hull.visibilityFactorByPeriscope
     *       * coef("visibilityForSubmarineCoeff")}（@359-384）。</li>
     * </ul>
     *
     * <p>防御性约定：Rust 签名里 hull 非空；Java 侧 {@code hull == null} 视为全部字段缺省。</p>
     */
    public static ShipStats.Visibility visibility(Components.Hull hull, boolean hasBigGunArtillery,
                                                  Double mgMaxDistKm, Double atbaMaxDistKm,
                                                  ModifierBundle modifiers) {
        if (hull == null) {
            return new ShipStats.Visibility(null, null, null, null, null, null, null, null);
        }

        double coeff = modifiers.coef("visibilityDistCoeff");
        if (hasBigGunArtillery) {
            coeff *= modifiers.coef("GMBigGunVisibilityCoeff");
        }

        Double sea = hull.visibilityFactor() == null ? null : hull.visibilityFactor() * coeff;
        Double seaOnFire = sea != null && hull.visibilityCoefFire() != null
                ? sea + hull.visibilityCoefFire() : null;

        Double detectionInSmoke = hull.visibilityCoefGkInSmoke();

        Double mainGunRangeDetection = sea != null && mgMaxDistKm != null ? maxNum(sea, mgMaxDistKm) : null;
        Double secondaryRangeDetection = sea != null && atbaMaxDistKm != null
                ? maxNum(sea, atbaMaxDistKm) : null;

        Double air = hull.visibilityFactorByPlane() == null ? null : hull.visibilityFactorByPlane() * coeff;
        Double airOnFire = air != null && hull.visibilityCoefFireByPlane() != null
                ? air + hull.visibilityCoefFireByPlane() : null;

        Double periscopeDepthDetection = hull.visibilityFactorByPeriscope() == null ? null
                : hull.visibilityFactorByPeriscope() * modifiers.coef("visibilityForSubmarineCoeff");

        return new ShipStats.Visibility(sea, seaOnFire, air, airOnFire, detectionInSmoke,
                mainGunRangeDetection, secondaryRangeDetection, periscopeDepthDetection);
    }

    /** Rust {@code f32::max}：忽略 NaN（IEEE maxNum，任一为 NaN 返回另一个）。 */
    private static double maxNum(double a, double b) {
        if (Double.isNaN(a)) return b;
        if (Double.isNaN(b)) return a;
        return Math.max(a, b);
    }
}
