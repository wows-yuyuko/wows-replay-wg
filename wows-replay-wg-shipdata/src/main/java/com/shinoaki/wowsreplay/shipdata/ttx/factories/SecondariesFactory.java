package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Projectile;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 副炮（ATBA）卡面分区。移植 wows-toolkit {@code ttx/factories.rs:1215-1439} 的 {@code secondaries}
 * 与同文件 1224-1256 的 {@code group_secondary_guns} / {@code secondary_labels}。
 *
 * <p>流程：按 {@link Components.Gun#sameGunStats} 把硬点分组（保持首次出现顺序、组内收集原 hardpoint）；
 * 只在“有口径（barrelDiameter != null）”的组上按顺序生成显示标签；再逐组算射程/装填/转速/散布，
 * 并解析 ammoList 首个名字对应的唯一发炮弹（{@code isAtba=true}）。缺内禀字段或解析不到弹药的
 * 组整组跳过；没有副炮、{@code maxDist == null}、或全部组都被跳过 → {@code null}。</p>
 *
 * <p>所有缺省值保持 {@code null}（Rust {@code Option::None}），不编造 0。stock 卡走
 * {@link ModifierBundle#identity()}；P3 只需传入折叠后的 bundle 即可复用。</p>
 *
 * <p>散布换算：Rust {@code factories.rs:1374,1382} 的 {@code h.to_meters()} /
 * {@code (h * coeff).to_meters()} 经 {@code BigWorldDistance::to_meters()}（wows-core units.rs:24,396-398）
 * 乘 30 = 卡面米（constants.rs:240-245 用 NC 271 m 校验），即 {@link Constants#BW_TO_METERS}。</p>
 */
public final class SecondariesFactory {

    private SecondariesFactory() {
    }

    /** 炮 stats 完全相同的一组副炮硬点（对齐 Rust {@code SecondaryGroup}，factories.rs:1215-1233）。 */
    private static final class Group {
        final Components.Gun gun;
        final List<String> hardpoints = new ArrayList<>();

        Group(Components.Gun gun) {
            this.gun = gun;
        }
    }

    /**
     * 副炮分区（factories.rs:1265-1439 {@code secondaries}）。
     *
     * @param atba      {@code _ATBA} 组件快照（guns / maxDist 均可缺省）
     * @param level     ship tier（透传 {@link ShellStatsFactory#shellStats} 的 burnChance 等级分支）
     * @param index     GameParams 索引（按 ammoList 名字查 Projectile）
     * @param modifiers 折叠后的修饰符（stock = identity）
     * @return 副炮分区；无炮 / 无 maxDist / 无可用 mount → {@code null}
     */
    public static ShipStats.Secondaries secondaries(Components.Secondaries atba, int level,
                                                    GameParamsIndex index, ModifierBundle modifiers) {
        // factories.rs:1278-1280：atba.guns 为空 → None。
        if (atba == null || atba.guns().isEmpty()) {
            return null;
        }
        // factories.rs:1288-1290：range = (maxDist / KM_TO_M) * GSMaxDist（battery 级，所有 mount 共用）。
        // Rust `atba.max_dist.map(...)?` 的 `?`：缺 maxDist 直接 None（早退）。
        if (atba.maxDist() == null) {
            return null;
        }
        double shotDelayCoef = modifiers.coef("GSShotDelay");
        double maxDistCoef = modifiers.coef("GSMaxDist");
        double idealRadiusCoef = modifiers.coef("GSIdealRadius");
        double yawCoef = modifiers.coef("GSRotationSpeed");
        double yawBonus = modifiers.bonus("GSRotationSpeedBonus");

        double rangeKm = (atba.maxDist() / Constants.KM_TO_M) * maxDistCoef;

        // 按 gun stats 完全相同分组（sameGunStats 对齐 Rust ArtilleryGunStats 的 PartialEq：
        // 含口径/装填/转速/管数/弹种/散布曲线，忽略 hardpoint；factories.rs:1221-1233），首次出现顺序。
        List<Group> groups = groupSecondaryGuns(atba.guns());

        // factories.rs:1297-1307：只保留有口径的组（label 由 caliber 决定）；无口径组 warn+跳过。
        List<Group> kept = new ArrayList<>();
        List<Double> calibers = new ArrayList<>();
        for (Group group : groups) {
            Double barrelDiameter = group.gun.barrelDiameter();
            if (barrelDiameter != null) {
                kept.add(group);
                calibers.add(barrelDiameter * 1000.0); // to_mm（units.rs:382-384）
            }
        }
        // factories.rs:1307、1235-1256：标签在“已保留（有口径）组”的全集上分配，
        // 后续组因缺字段被跳过时不会重排后缀。
        List<String> labels = secondaryLabels(calibers);

        List<ShipStats.SecondaryMount> mounts = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            Group group = kept.get(i);
            Components.Gun gun = group.gun;
            double caliber = calibers.get(i);
            String label = labels.get(i);
            int numMounts = group.hardpoints.size();

            // factories.rs:1318-1323：shotDelay/rotationSpeed/numBarrels/minRadius/idealRadius/
            // idealDistance 任一缺失 → 该组跳过。
            Double shotDelay = gun.shotDelay();
            Double rot = gun.rotationSpeed();
            Double numBarrels = gun.numBarrels();
            Double minR = gun.minRadius();
            Double idealR = gun.idealRadius();
            Double idealD = gun.idealDistance();
            if (shotDelay == null || rot == null || numBarrels == null
                    || minR == null || idealR == null || idealD == null) {
                continue;
            }

            // reload = shotDelay * GSShotDelay（factories.rs:1325-1328；Java 签名不含 reload_coeff，
            // 即 Rust 的 reload_coeff = None 分支）。
            double reloadValue = shotDelay * shotDelayCoef;

            // rotationSpeed = rotationSpeed * GSRotationSpeed + GSRotationSpeedBonus；
            // <= 0 → 跳过；rotationTime = 180 / rotationSpeed（factories.rs:1338-1343）。
            double rotationValue = rot * yawCoef + yawBonus;
            if (rotationValue <= 0.0) {
                continue;
            }
            double rotationTimeValue = 180.0 / rotationValue;

            // 散布在共享副炮射程（rangeKm）处求值：
            //   h = dispersion_horizontal(minRadius, idealRadius, idealDistance, rangeKm, GSIdealRadius)
            // 出处：getEllipse（md938aab1.py:209-228）/ constants.rs:123-133；factories.rs:1373-1374。
            // 卡面米 = BigWorld × Constants.BW_TO_METERS（=30，对齐 Rust `h.to_meters()`；wows-core units.rs:396-398）。
            double h = Constants.dispersionHorizontal(minR, idealR, idealD, rangeKm, idealRadiusCoef);
            double hM = h * Constants.BW_TO_METERS;

            // factories.rs:1375-1382：四字段不全 → 跳过；dist = maxDist = rangeKm。
            // clamped_dispersion_coeff = getClampedCoeff（md938aab1.py:14-28）/ constants.rs:140-155。
            Double z = gun.radiusOnZero();
            Double dl = gun.radiusOnDelim();
            Double mx = gun.radiusOnMax();
            Double dm = gun.delim();
            if (z == null || dl == null || mx == null || dm == null) {
                continue;
            }
            double coeff = Constants.clampedDispersionCoeff(z, dl, mx, dm, rangeKm, rangeKm);
            double verticalM = h * coeff * Constants.BW_TO_METERS;

            // factories.rs:1404-1418：只取 ammoList 第一个名字（每个副炮只有一种弹）→ index.byName
            // → Projectile.of → shell_stats(is_atba=true)（FactoryArtillery.py:147-190）。
            // 任一环节解析不到 → 该组跳过（Rust warn_unresolved_ammo）。
            if (gun.ammo().isEmpty()) {
                continue;
            }
            String ammoName = gun.ammo().get(0);
            Param param = index.byName(ammoName);
            Projectile projectile = param == null ? null : Projectile.of(param);
            if (projectile == null) {
                continue;
            }
            ShipStats.Shell shell = ShellStatsFactory.shellStats(ammoName, projectile, level, true, modifiers);

            // factories.rs:1420-1432：SecondaryMount 字段逐项对齐（硬点列表 = 组内原 hardpoint）。
            mounts.add(new ShipStats.SecondaryMount(
                    caliber,
                    label,
                    reloadValue,
                    rotationValue,
                    rotationTimeValue,
                    (int) (double) numBarrels,
                    numMounts,
                    hM,
                    verticalM,
                    shell,
                    group.hardpoints,
                    Constants.DispersionCurve.of(gun)));
        }

        // factories.rs:1435-1438：mounts 空 → None；否则 SecondaryBattery { range, mounts }。
        if (mounts.isEmpty()) {
            return null;
        }
        // 副炮的散布加成走 GSIdealRadius，没有改 σ 的加成 → sigmaCount 原值。
        return new ShipStats.Secondaries(rangeKm, mounts, atba.sigmaCount());
    }

    /**
     * 按 gun stats 完全相同分组，保持首次出现顺序（factories.rs:1221-1233）。
     * 组内 hardpoints 追加原 hardpoint（不排序、不去重）。
     */
    private static List<Group> groupSecondaryGuns(List<Components.SecondaryGun> guns) {
        List<Group> groups = new ArrayList<>();
        for (Components.SecondaryGun mount : guns) {
            if (mount == null || mount.gun() == null) {
                continue;
            }
            Group found = null;
            for (Group group : groups) {
                if (group.gun.sameGunStats(mount.gun())) {
                    found = group;
                    break;
                }
            }
            if (found == null) {
                found = new Group(mount.gun());
                groups.add(found);
            }
            found.hardpoints.add(mount.hardpoint());
        }
        return groups;
    }

    /**
     * 每组 mount 的显示标签（factories.rs:1235-1256 {@code secondary_labels}）。
     *
     * <p>基础标签对齐 Rust {@code Millimeters} 的 Display（{@code {:.0} mm}，units.rs:693-698），
     * 即四舍六入五成双取整：{@code (long) Math.rint(caliber) + " mm"}（如 {@code 150 mm}）。
     * 同基础标签出现多次时第 1 个仍为 base，第 2 个起为 {@code "base (2)"}、{@code "base (3)"}…；
     * 只出现一次的基础标签不加后缀。</p>
     */
    private static List<String> secondaryLabels(List<Double> calibers) {
        List<String> base = new ArrayList<>(calibers.size());
        Map<String, Integer> totals = new HashMap<>();
        for (Double caliber : calibers) {
            String b = (long) Math.rint(caliber) + " mm";
            base.add(b);
            totals.merge(b, 1, Integer::sum);
        }
        Map<String, Integer> seen = new HashMap<>();
        List<String> labels = new ArrayList<>(calibers.size());
        for (String b : base) {
            if (totals.getOrDefault(b, 0) <= 1) {
                labels.add(b);
            } else {
                int n = seen.merge(b, 1, Integer::sum);
                labels.add(n == 1 ? b : b + " (" + n + ")");
            }
        }
        return labels;
    }
}