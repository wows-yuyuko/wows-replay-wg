package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Projectile;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 主炮分区（移植 wows-toolkit {@code ttx/factories.rs:990-1213} 的 {@code artillery}，
 * 对应客户端 {@code FactoryArtillery.py} + {@code TTXFactory.py}）。
 *
 * <p>装填 = {@code shotDelay * GMShotDelay}（FactoryArtillery.py:32）；射程 =
 * {@code (maxDist / 1000) * fcMaxDistCoef * GMMaxDist} 再受 {@code GMMaxDistAbsoluteCap} 限制
 * （FactoryArtillery.py:42、34/234）；散布在 FC 调整后的射程上求 getEllipse
 * （FactoryArtillery.py:47；md938aab1.py:209-228；半轴 × BW_TO_METERS(30) = 卡面米，见 wows-core units.rs:23-24,396-398）；弹种切换时间 =
 * {@code shotDelay * ammoSwitchCoeff * GMShotDelay * switchAmmoReloadCoef}（Components/Artillery.py:311）；
 * 炮塔转速 = {@code rotationSpeed * GMRotationSpeed + GMRotationSpeedBonus}，旋转时间 = 180 / 转速
 * （PreprocessedGun.py:18-23）。</p>
 */
public final class ArtilleryFactory {

    /** {@code MAIN_BATTERY_RANGE_CAP} = "GMMaxDistAbsoluteCap"（modifiers.rs:45；FactoryArtillery.py:34, 234）。 */
    private static final String MAIN_BATTERY_RANGE_CAP = "GMMaxDistAbsoluteCap";

    private ArtilleryFactory() {
    }

    /**
     * 主炮卡面（factories.rs:1012-1213）。无炮组（guns 为空）→ null。
     *
     * @param artillery     主炮组件（A_Artillery 快照）
     * @param fcMaxDistCoef 火控 maxDistCoef（无火控时调用方传 1.0）
     * @param level         ship tier（传给 shellStats 的起火率等级分支）
     * @param index         GameParams 实体索引（按 ammoList 名字解析 Projectile）
     * @param modifiers     折叠后的修饰符
     */
    public static ShipStats.Artillery artillery(Components.Artillery artillery, double fcMaxDistCoef, int level,
                                                GameParamsIndex index, ModifierBundle modifiers) {
        return artillery(artillery, fcMaxDistCoef, 1.0, level, index, modifiers);
    }

    /** 同上；{@code fcSigmaCoef} = 火控 sigmaCountCoef（只影响 {@code sigma}）。 */
    public static ShipStats.Artillery artillery(Components.Artillery artillery, double fcMaxDistCoef,
                                                double fcSigmaCoef, int level,
                                                GameParamsIndex index, ModifierBundle modifiers) {
        if (artillery == null || artillery.guns().isEmpty()) {
            return null; // factories.rs:1025-1027
        }

        double shotDelayCoef = modifiers.coef("GMShotDelay");
        double idealRadiusCoef = modifiers.coef("GMIdealRadius");
        double switchCoef = modifiers.coef("switchAmmoReloadCoef");
        double yawCoef = modifiers.coef("GMRotationSpeed");
        double yawBonus = modifiers.bonus("GMRotationSpeedBonus");

        // 所有主炮塔共用同一装填；取 first gun 的 shotDelay（factories.rs:1037-1038）。
        Components.Gun first = artillery.guns().get(0);

        // reloadTime = shotDelay * GMShotDelay（FactoryArtillery.py:32；factories.rs:1040-1054）。
        Double shotDelay = first.shotDelay();
        Double reloadTime = shotDelay == null ? null : shotDelay * shotDelayCoef;

        // rangeKm = (maxDist / 1000) * fcMaxDistCoef * GMMaxDist（FactoryArtillery.py:42；factories.rs:964-978）。
        // maxDist 是 A_Artillery 组件的 BigWorld 射程（PreprocessedArtillery.py:32），不是炮的字段。
        // 再按 GMMaxDistAbsoluteCap（米）夹紧（FactoryArtillery.py:34, 234；factories.rs:983-988）。
        Double maxDist = artillery.maxDist();
        Double rangeKm = null;
        if (maxDist != null) {
            double range = (maxDist / Constants.KM_TO_M) * fcMaxDistCoef * modifiers.coef("GMMaxDist");
            Double cap = modifiers.cap(MAIN_BATTERY_RANGE_CAP);
            if (cap != null) {
                range = Math.min(range, cap / Constants.KM_TO_M);
            }
            rangeKm = range;
        }

        // 散布椭圆半轴（米）：在 FC 调整后的射程上求 getEllipse（FactoryArtillery.py:47；factories.rs:1087-1128）。
        // Rust `h.to_meters()` = × BW_TO_METERS(30)（wows-core units.rs:23-24,396-398；constants.rs:240-245 的 NC 271 m 校验）。
        // 水平只需要 minRadius/idealRadius/idealDistance；垂直另需 radiusOnZero/radiusOnDelim/
        // radiusOnMax/delim 四字段齐全（Rust 的 Option 配对）。
        Double dispersion = null;
        Double dispersionVertical = null;
        if (rangeKm != null && first.minRadius() != null && first.idealRadius() != null
                && first.idealDistance() != null) {
            double hBw = Constants.dispersionHorizontal(first.minRadius(), first.idealRadius(),
                    first.idealDistance(), rangeKm, idealRadiusCoef);
            dispersion = hBw * Constants.BW_TO_METERS;
            if (first.radiusOnZero() != null && first.radiusOnDelim() != null
                    && first.radiusOnMax() != null && first.delim() != null) {
                double coeff = Constants.clampedDispersionCoeff(first.radiusOnZero(), first.radiusOnDelim(),
                        first.radiusOnMax(), first.delim(), rangeKm, rangeKm);
                dispersionVertical = hBw * coeff * Constants.BW_TO_METERS;
            }
        }

        // ammoSwitchTime = shotDelay * ammoSwitchCoeff * GMShotDelay * switchAmmoReloadCoef
        // （Components/Artillery.py:311；factories.rs:1130-1142）。
        Double ammoSwitchTime = null;
        if (shotDelay != null && first.ammoSwitchCoeff() != null) {
            ammoSwitchTime = shotDelay * first.ammoSwitchCoeff() * shotDelayCoef * switchCoef;
        }

        // rotationSpeed = rotationSpeed * GMRotationSpeed + GMRotationSpeedBonus；
        // rotationTime = 180 / rotationSpeed（转速 0 → null）（PreprocessedGun.py:18-23；factories.rs:1144-1145）。
        Double rotationSpeed = null;
        Double rotationTime = null;
        if (first.rotationSpeed() != null) {
            rotationSpeed = first.rotationSpeed() * yawCoef + yawBonus;
            if (rotationSpeed != 0.0) {
                rotationTime = 180.0 / rotationSpeed;
            }
        }

        // caliber = barrelDiameter * 1000；numBarrels = numBarrels as u32；numGuns = 硬点数
        // （FactoryArtillery.py:70-76；PreprocessedGun.py:18-23；factories.rs:1162-1164）。
        Double caliber = first.barrelDiameter() == null ? null : first.barrelDiameter() * 1000.0;
        Integer numBarrels = first.numBarrels() == null ? null : (int) first.numBarrels().doubleValue();
        Integer numGuns = artillery.guns().size();

        ShipStats.MainGun gun = new ShipStats.MainGun(caliber, numBarrels, numGuns,
                rotationSpeed, rotationTime);

        // 弹种：按 first gun 的 ammoList 名字解析，保序去重；解析不到/非 Projectile 静默跳过
        // （factories.rs:1184-1210）。
        List<ShipStats.Shell> shells = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String ammoName : first.ammo()) {
            if (!seen.add(ammoName)) {
                continue;
            }
            Param param = index.byName(ammoName);
            Projectile projectile = Projectile.of(param);
            if (projectile != null) {
                shells.add(ShellStatsFactory.shellStats(ammoName, projectile, level, false, modifiers));
            }
        }

        // σ = sigmaCount * fc.sigmaCountCoef * GMSigmaCount（与 Orchestrator.artillerySigma 同式）。
        Double sigma = artillery.sigmaCount() == null ? null
                : artillery.sigmaCount() * fcSigmaCoef * modifiers.coef("GMSigmaCount");

        return new ShipStats.Artillery(reloadTime, rangeKm, dispersion, dispersionVertical,
                ammoSwitchTime, gun, shells, sigma, Constants.DispersionCurve.of(first),
                gunGroups(artillery.guns(), shotDelayCoef, yawCoef, yawBonus));
    }

    /** 参数和仰角上限都相同的炮座合并计数，保持首次出现顺序。 */
    private static List<ShipStats.GunGroup> gunGroups(List<Components.Gun> guns, double shotDelayCoef,
                                                      double yawCoef, double yawBonus) {
        var kinds = new ArrayList<Components.Gun>();
        var counts = new ArrayList<Integer>();
        for (Components.Gun gun : guns) {
            int at = -1;
            for (int i = 0; i < kinds.size() && at < 0; i++) {
                if (kinds.get(i).sameGunStats(gun)
                        && Objects.equals(kinds.get(i).maxElevation(), gun.maxElevation())) at = i;
            }
            if (at < 0) {
                kinds.add(gun);
                counts.add(1);
            } else {
                counts.set(at, counts.get(at) + 1);
            }
        }
        var out = new ArrayList<ShipStats.GunGroup>(kinds.size());
        for (int i = 0; i < kinds.size(); i++) {
            Components.Gun g = kinds.get(i);
            Double speed = g.rotationSpeed() == null ? null : g.rotationSpeed() * yawCoef + yawBonus;
            out.add(new ShipStats.GunGroup(counts.get(i),
                    g.numBarrels() == null ? null : (int) g.numBarrels().doubleValue(),
                    g.barrelDiameter() == null ? null : g.barrelDiameter() * 1000.0,
                    g.shotDelay() == null ? null : g.shotDelay() * shotDelayCoef,
                    speed, speed == null || speed == 0.0 ? null : 180.0 / speed,
                    g.maxElevation(), g.ammo()));
        }
        return out;
    }
}