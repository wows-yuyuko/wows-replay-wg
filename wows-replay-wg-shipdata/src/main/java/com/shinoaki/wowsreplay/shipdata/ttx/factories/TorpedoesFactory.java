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
import java.util.Set;

/**
 * 鱼雷卡面分区。移植 wows-toolkit {@code ttx/factories.rs:569-706} 的 {@code torpedoes}、
 * 437-557 的 {@code torpedo_stats} 与 559-567 的 {@code torpedo_arming_run}
 * （客户端 FactoryTorpedoes.py:12-24 / 74-80 / 82-122 / 131-147）。
 *
 * <p>launchers 逐项镜像为卡面 {@link ShipStats.Launcher}（不丢行）；reloadTime 取所有 launcher 的
 * {@code shotDelay × GTShotDelay} 中最小非零值（相等保留先出现者）；鱼雷行按所有 ammoList 名字
 * 首次出现顺序去重解析（{@code index.byName → Projectile.of}），解析不到的名字不产生行。
 * 所有缺省值保持 {@code null}（Rust {@code Option::None}）；launchers 为空 → {@code null}。</p>
 */
public final class TorpedoesFactory {

    /** {@code AMMO_TYPES.TORPEDO} 字符串判别值（ProjectileConstants.py:13；factories.rs:73-75, 482）。 */
    private static final String AMMO_TYPE_TORPEDO = "torpedo";

    private TorpedoesFactory() {
    }

    /**
     * 鱼雷分区（factories.rs:601-706 {@code torpedoes}）。
     *
     * @param launchers 所选 {@code _Torpedoes} 组件的发射管快照
     * @param index     GameParams 索引（按 ammoList 名字查 Projectile）
     * @param modifiers 折叠后的修饰符（stock = identity）
     * @return 鱼雷分区；launchers 为空 → {@code null}
     */
    public static ShipStats.Torpedoes torpedoes(List<Components.TorpedoLauncher> launchers,
                                                GameParamsIndex index, ModifierBundle modifiers) {
        // factories.rs:610-612：launchers 为空 → None。
        if (launchers == null || launchers.isEmpty()) {
            return null;
        }

        // 真实修饰符名（GunRotationSpeed.py:10-13 / ModifiersApply.py:123；factories.rs:616-620）。
        double yawCoef = modifiers.coef("GTRotationSpeed");
        double yawBonus = modifiers.bonus("GTRotationSpeedBonus");
        double shotDelayCoef = modifiers.coef("GTShotDelay");

        List<ShipStats.Launcher> resultLaunchers = new ArrayList<>(launchers.size());
        // reload 候选：shotDelay × GTShotDelay，非 0 才参与取最小（initAmmoReloadParams，
        // FactoryTorpedoes.py:40；factories.rs:658-667、684-703）。相等时保留先出现者。
        Double minReload = null;
        Set<String> seenAmmo = new LinkedHashSet<>();
        List<ShipStats.Torpedo> torpedoRows = new ArrayList<>();

        for (Components.TorpedoLauncher launcher : launchers) {
            if (launcher == null) {
                continue;
            }
            // createLauncherTTX（FactoryTorpedoes.py:74-80；factories.rs:628-656）：
            // rotationSpeed = rotationSpeed * GTRotationSpeed + GTRotationSpeedBonus；
            // rotationTime = 180 / rotationSpeed（仅 rotationSpeed 非 null 且 != 0）。
            Double r = launcher.rotationSpeed();
            Double rotationSpeed = r == null ? null : r * yawCoef + yawBonus;
            Double rotationTime = (rotationSpeed != null && rotationSpeed != 0.0)
                    ? 180.0 / rotationSpeed : null;
            Integer numBarrels = launcher.numBarrels() == null ? null : (int) (double) launcher.numBarrels();
            Double launcherReload = launcher.shotDelay() == null ? null : launcher.shotDelay() * shotDelayCoef;
            resultLaunchers.add(new ShipStats.Launcher(rotationSpeed, rotationTime, numBarrels,
                    launcherReload, launcher.ammo()));

            if (launcher.shotDelay() != null) {
                double reload = launcher.shotDelay() * shotDelayCoef;
                if (reload != 0.0 && (minReload == null || !(minReload <= reload))) {
                    // 对齐 Rust reduce `if ra <= rb { ra } else { rb }`：相等保留先出现者。
                    minReload = reload;
                }
            }

            // 遍历所有 launcher 的 ammoList 去重（先记 seen 再解析，失败的名字也不再重试）；
            // factories.rs:669-681。
            for (String ammoName : launcher.ammo()) {
                if (!seenAmmo.add(ammoName)) {
                    continue;
                }
                Param param = index.byName(ammoName);
                Projectile projectile = param == null ? null : Projectile.of(param);
                if (projectile == null) {
                    continue; // 解析不到 → 该鱼雷行省略（Rust warn_unresolved_ammo，factories.rs:678-680）
                }
                torpedoRows.add(torpedoStats(ammoName, projectile, modifiers));
            }
        }

        // factories.rs:684-705：无候选 → reloadTime = null；否则为最小的非零 reload。
        return new ShipStats.Torpedoes(minReload, resultLaunchers, torpedoRows);
    }

    /**
     * 单弹种鱼雷统计（factories.rs:447-557 {@code torpedo_stats}；客户端 FactoryTorpedoes.py:82-122
     * {@code createTorpedoTTX}）。{@code name} = launcher ammoList 里的名字；
     * {@code disabledUnderwater} 在水面舰路径恒为 {@code null}（FactoryTorpedoes.py:100-101 仅潜艇用）。
     */
    private static ShipStats.Torpedo torpedoStats(String name, Projectile p, ModifierBundle modifiers) {
        // damage = (alphaDamage / TORPEDO_DAMAGE_CONSTANT + damage)
        //          * torpedoDamageCoeff * controllableWeaponDamageCoeff
        // 出处：getTorpedoDamage（ModifiersApply.py:477-488；水面分支 :484，可控武器系数 :488）；
        // factories.rs:459-476。alpha 或 flood 任一缺 → null。
        Double damage = null;
        if (p.alphaDamage() != null && p.damage() != null) {
            double base = p.alphaDamage() / Constants.TORPEDO_DAMAGE_CONSTANT + p.damage();
            damage = base * modifiers.coef("torpedoDamageCoeff")
                    * modifiers.coef("controllableWeaponDamageCoeff");
        }

        // speed = speed * torpedoSpeedMultiplier
        //         * (ammoType == "torpedo" ? normalTorpedoSpeedMultiplier : 1.0) + torpedoSpeedBonus
        // 出处：getTorpedoSpeed（ModifiersApply.py:491-499；normal 门 :495）；factories.rs:478-497。
        Double speed = null;
        if (p.speed() != null) {
            boolean isTorpedo = AMMO_TYPE_TORPEDO.equals(p.ammoType());
            double normal = isTorpedo ? modifiers.coef("normalTorpedoSpeedMultiplier") : 1.0;
            speed = p.speed() * modifiers.coef("torpedoSpeedMultiplier") * normal
                    + modifiers.bonus("torpedoSpeedBonus");
        }

        // range = maxDist * BW_TO_BALLISTIC / KM_TO_M * torpedoRangeCoefficient
        // （FactoryTorpedoes.py:93；factories.rs:499-509；BW_TO_BALLISTIC=30 constants.rs:53）。
        Double range = null;
        if (p.maxDist() != null) {
            double base = p.maxDist() * Constants.BW_TO_BALLISTIC / Constants.KM_TO_M;
            range = base * modifiers.coef("torpedoRangeCoefficient");
        }

        // visibility = visibilityFactor * torpedoVisibilityFactor（FactoryTorpedoes.py:92；factories.rs:511-520）。
        Double visibility = null;
        if (p.visibilityFactor() != null) {
            visibility = p.visibilityFactor() * modifiers.coef("torpedoVisibilityFactor");
        }

        // isDamageIncreasing / distanceOfMaxDamage（FactoryTorpedoes.py:131-147；factories.rs:522-543）。
        // Python min/max 对相同系数保留第一个：找 coeff 最小/最大的首个点（严格比较）。
        // distanceOfDamage 为空 → 两字段均 null。
        List<Projectile.FalloffPoint> falloff = p.distanceOfDamage();
        if (falloff != null && falloff.isEmpty()) {
            falloff = null;
        }
        Boolean isDamageIncreasing = null;
        Double distanceOfMaxDamage = null;
        if (falloff != null) {
            Double minCoeff = null;
            Double maxCoeff = null;
            Double distOfMin = null;
            Double distOfMax = null;
            for (Projectile.FalloffPoint point : falloff) {
                // first_by（factories.rs:525-532）：只有严格更小/更大才替换 → 相等保留第一个。
                if (minCoeff == null || point.coeff() < minCoeff) {
                    minCoeff = point.coeff();
                    distOfMin = point.distance();
                }
                if (maxCoeff == null || point.coeff() > maxCoeff) {
                    maxCoeff = point.coeff();
                    distOfMax = point.distance();
                }
            }
            if (distOfMin != null && distOfMax != null) {
                isDamageIncreasing = distOfMax > distOfMin;
                // distanceOfMaxDamage 需 falloff 非空且 speed 非 null（Rust `speed?`，factories.rs:535-543）。
                if (speed != null) {
                    Double run = torpedoArmingRun(p, speed);
                    if (run != null) {
                        distanceOfMaxDamage = (run + distOfMax) * Constants.BW_TO_BALLISTIC / Constants.KM_TO_M;
                    }
                }
            }
        }

        // disabledUnderwater 恒 null（水面舰路径；FactoryTorpedoes.py:100-101；factories.rs:545）。
        return new ShipStats.Torpedo(name, damage, speed, range, visibility,
                distanceOfMaxDamage, isDamageIncreasing, null);
    }

    /**
     * 鱼雷引信起爆前的 BigWorld 航程（factories.rs:559-567 {@code torpedo_arming_run}；
     * FactoryTorpedoes.py:136-139）：{@code maneuverDist > 0} 时用它；否则
     * {@code speed × BW_KNOTS_TO_MPS × armingTime}（armingTime 缺 → null）。这里的 speed 是修正后的
     * 航速（Knots），不是基础 Projectile 航速。
     */
    public static Double torpedoArmingRun(Projectile p, double speedKnots) {
        Double maneuver = p.maneuverDist();
        if (maneuver != null && maneuver > 0.0) {
            return maneuver;
        }
        Double armingTime = p.armingTime();
        if (armingTime == null) {
            return null;
        }
        return speedKnots * Constants.BW_KNOTS_TO_MPS * armingTime;
    }
}
