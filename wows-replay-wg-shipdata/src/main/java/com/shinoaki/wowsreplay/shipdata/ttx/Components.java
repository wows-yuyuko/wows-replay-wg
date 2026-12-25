package com.shinoaki.wowsreplay.shipdata.ttx;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 舰船组件快照（按升级名索引；对齐 wows-toolkit {@code ShipTtxComponents} 的卡面核心子集）。
 * 只保存卡面计算要用的原始值，不做单位换算、不加 modifier。
 *
 * <p>构建入口：{@link ComponentsFactory#build(com.shinoaki.wowsreplay.shipdata.model.Ship)}。</p>
 */
public final class Components {

    /** 潜艇浮力状态（顺序 = wows-core {@code BuoyancyState} 枚举，去掉 Invalid）。 */
    public enum BuoyancyState {
        SURFACE, PERISCOPE, SEMI_DEEP_WATER, DEEP_WATER, DEEP_WATER_INVUL
    }

    /** 一个起火区段：{@code burnNodes[i] = [probability, damagePerSec, duration]}。 */
    public record BurnNode(double probability, double damagePerSec, double duration) {
    }

    /** 一个进水区段：{@code floodNodes[i] = [torpedoDamageCoeff, damagePerSec, duration]}。 */
    public record FloodNode(double torpedoDamageCoeff, double damagePerSec, double duration) {
    }

    /** {@code buoyancyStates[state][1]}：该深度状态的最高航速倍率。 */
    public record DepthSpeedCoef(BuoyancyState state, double speedCoef) {
    }

    /** Hull 组件（A_Hull / B_Hull…）。{@code armor} 为原始 key→厚度（mm）；key = (model_index << 16) | materialId。 */
    public record Hull(Double health, Double maxSpeed, Double speedCoef, Double turningRadius, Double rudderTime,
                       Double visibilityFactor, Double visibilityFactorByPlane, Double visibilityCoefFire,
                       Double visibilityCoefFireByPlane, Double visibilityCoefGkInSmoke,
                       Double visibilityFactorByPeriscope, Double floodProb,
                       Double batteryCapacity, Double batteryRegenRate,
                       List<BurnNode> burnNodes, List<FloodNode> floodNodes,
                       List<DepthSpeedCoef> depthSpeedCoefs, Double buoyancyRudderTime,
                       Double maxBuoyancySpeed, Map<Long, Double> armor) {
        public Hull {
            burnNodes = burnNodes == null ? List.of() : List.copyOf(burnNodes);
            floodNodes = floodNodes == null ? List.of() : List.copyOf(floodNodes);
            depthSpeedCoefs = depthSpeedCoefs == null ? List.of() : List.copyOf(depthSpeedCoefs);
            armor = armor == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(armor));
        }
    }

    public record Engine(Double speedCoef) {
    }

    /**
     * 主炮/副炮通用炮座统计（一个 HP_* 硬点一份）。
     * {@code rotationSpeed} 取 rotationSpeed[0]；{@code armor} 是该硬点的原始装甲表；
     * {@code hasTraverse} = 有合法的 {@code horizSector} 二元组（映射 {@code MountPoint::traverse} 的 Some）。
     * {@code maxElevation} = {@code vertSector[1]}（度），不参与 {@link #sameGunStats}。
     */
    public record Gun(Double shotDelay, Double rotationSpeed, Double numBarrels, Double barrelDiameter,
                      Double ammoSwitchCoeff, Double minRadius, Double idealRadius, Double idealDistance,
                      Double radiusOnZero, Double radiusOnDelim, Double radiusOnMax, Double delim,
                      List<String> ammo, Map<Long, Double> armor, boolean hasTraverse, Double maxElevation) {
        public Gun {
            ammo = ammo == null ? List.of() : List.copyOf(ammo);
            armor = armor == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(armor));
        }

        /** 散布曲线七字段齐全才可用（对齐 {@code dispersion_curve()} 全有或全无）。 */
        public boolean hasDispersionCurve() {
            return minRadius != null && idealRadius != null && idealDistance != null
                    && radiusOnZero != null && radiusOnDelim != null && radiusOnMax != null && delim != null;
        }

        /** 对齐 Rust {@code ArtilleryGunStats} 的相等语义（不含 hardpoint/armor/traverse）。 */
        public boolean sameGunStats(Gun o) {
            if (o == null) return false;
            return java.util.Objects.equals(shotDelay, o.shotDelay)
                    && java.util.Objects.equals(rotationSpeed, o.rotationSpeed)
                    && java.util.Objects.equals(numBarrels, o.numBarrels)
                    && java.util.Objects.equals(barrelDiameter, o.barrelDiameter)
                    && java.util.Objects.equals(ammoSwitchCoeff, o.ammoSwitchCoeff)
                    && java.util.Objects.equals(minRadius, o.minRadius)
                    && java.util.Objects.equals(idealRadius, o.idealRadius)
                    && java.util.Objects.equals(idealDistance, o.idealDistance)
                    && java.util.Objects.equals(radiusOnZero, o.radiusOnZero)
                    && java.util.Objects.equals(radiusOnDelim, o.radiusOnDelim)
                    && java.util.Objects.equals(radiusOnMax, o.radiusOnMax)
                    && java.util.Objects.equals(delim, o.delim)
                    && java.util.Objects.equals(ammo, o.ammo);
        }
    }

    public record Artillery(Double maxDist, Double sigmaCount, List<Gun> guns) {
        public Artillery {
            guns = guns == null ? List.of() : List.copyOf(guns);
        }
    }

    public record SecondaryGun(String hardpoint, Gun gun) {
    }

    public record Secondaries(Double maxDist, Double sigmaCount, List<SecondaryGun> guns) {
        public Secondaries {
            guns = guns == null ? List.of() : List.copyOf(guns);
        }
    }

    public record TorpedoLauncher(Double shotDelay, Double rotationSpeed, Double numBarrels,
                                  Double ammoSwitchCoeff, List<String> ammo) {
        public TorpedoLauncher {
            ammo = ammo == null ? List.of() : List.copyOf(ammo);
        }
    }

    public record FireControl(double maxDistCoef, double sigmaCountCoef) {
    }

    private final Map<String, Hull> hulls;
    private final Map<String, Engine> engines;
    private final Map<String, Artillery> artillery;
    private final Map<String, Secondaries> secondaries;
    private final Map<String, List<TorpedoLauncher>> torpedoes;
    private final Map<String, FireControl> fireControls;

    public Components(Map<String, Hull> hulls, Map<String, Engine> engines, Map<String, Artillery> artillery,
                      Map<String, Secondaries> secondaries, Map<String, List<TorpedoLauncher>> torpedoes,
                      Map<String, FireControl> fireControls) {
        this.hulls = Collections.unmodifiableMap(new LinkedHashMap<>(hulls));
        this.engines = Collections.unmodifiableMap(new LinkedHashMap<>(engines));
        this.artillery = Collections.unmodifiableMap(new LinkedHashMap<>(artillery));
        this.secondaries = Collections.unmodifiableMap(new LinkedHashMap<>(secondaries));
        this.torpedoes = Collections.unmodifiableMap(new LinkedHashMap<>(torpedoes));
        this.fireControls = Collections.unmodifiableMap(new LinkedHashMap<>(fireControls));
    }

    public Map<String, Hull> hulls() {
        return hulls;
    }

    public Hull hull(String upgradeName) {
        return upgradeName == null ? null : hulls.get(upgradeName);
    }

    public Engine engine(String upgradeName) {
        return upgradeName == null ? null : engines.get(upgradeName);
    }

    public Artillery artillery(String upgradeName) {
        return upgradeName == null ? null : artillery.get(upgradeName);
    }

    public Secondaries secondaries(String hullUpgradeName) {
        return hullUpgradeName == null ? null : secondaries.get(hullUpgradeName);
    }

    public List<TorpedoLauncher> torpedoes(String upgradeName) {
        return upgradeName == null ? null : torpedoes.get(upgradeName);
    }

    public FireControl fireControl(String upgradeName) {
        return upgradeName == null ? null : fireControls.get(upgradeName);
    }

    public Double fireControlMaxDistCoef(String upgradeName) {
        FireControl fc = fireControl(upgradeName);
        return fc == null ? null : fc.maxDistCoef();
    }

    public Double fireControlSigmaCountCoef(String upgradeName) {
        FireControl fc = fireControl(upgradeName);
        return fc == null ? null : fc.sigmaCountCoef();
    }

    public Map<String, Artillery> artillery() {
        return artillery;
    }

    public Map<String, Secondaries> secondaries() {
        return secondaries;
    }

    public Map<String, FireControl> fireControls() {
        return fireControls;
    }

    public Map<String, Engine> engines() {
        return engines;
    }

    public Map<String, List<TorpedoLauncher>> torpedoes() {
        return torpedoes;
    }
}
