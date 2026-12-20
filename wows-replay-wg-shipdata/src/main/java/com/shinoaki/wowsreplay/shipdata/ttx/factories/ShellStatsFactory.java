package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Projectile;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.WeaponTables.BurnSpecies;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.WeaponTables.StatWeaponType;

/**
 * 单发炮弹的卡面统计（移植 wows-toolkit {@code ttx/factories.rs:756-955} 的 {@code shell_stats}，
 * 对应客户端 {@code FactoryArtillery.py:147-190} 的 {@code createAmmoTTX}）。
 *
 * <p>主炮与副炮（ATBA）共用：{@code isAtba} 把 weapon 经 {@code toAtba()} 映射到 ATBA 家族，
 * 使 alpha/artillery 伤害系数读 GS*、HE 穿深读 GSPenetrationCoeffHE。ammo 保留 Projectile 原始
 * ammoType 字符串（可为 null）；maxAmmo 恒为 -1（AmmoCount::Infinite）；disabledUnderwater 留给上层
 * （hull 的 canBeUnderwater，未传入本路径 → null）。</p>
 */
public final class ShellStatsFactory {

    private ShellStatsFactory() {
    }

    /**
     * 由已解析的 Projectile 计算一行 {@link ShipStats.Shell}（factories.rs:774-955）。
     *
     * @param name      ammoList 里的内部名（= 查 GameParams 用的名字）
     * @param p         已解析的 Projectile（非 null）
     * @param level     ship tier（burnChance 的高低等级分支，ModifiersApply.py:43）
     * @param isAtba    是否副炮（ATBA）路径（FactoryArtillery.py:159-161）
     * @param modifiers 折叠后的修饰符
     */
    public static ShipStats.Shell shellStats(String name, Projectile p, int level, boolean isAtba,
                                             ModifierBundle modifiers) {
        // ammoToStatWeaponTable.get(ammo, default)：ammoType 缺失取 default（factories.rs:785-791）。
        String ammo = p.ammoType();
        StatWeaponType weapon = ammo == null ? StatWeaponType.Other : WeaponTables.ammoToStatWeaponTable(ammo);
        if (isAtba) {
            weapon = weapon.toAtba();
        }

        // caliber(m) = bulletDiametr；显示口径 = caliber * 1000（FactoryArtillery.py:155；factories.rs:799-801）。
        Double caliberM = p.bulletDiametr();
        Double caliber = caliberM == null ? null : caliberM * 1000.0;

        // speed = bulletSpeed * timeFactor；timeFactor 缺省 1.0（PreprocessedAmmo.py:16；factories.rs:809-812）。
        Double bulletSpeed = p.bulletSpeed();
        Double timeFactor = p.timeFactor();
        Double speed = bulletSpeed == null ? null : bulletSpeed * (timeFactor == null ? 1.0 : timeFactor);

        // damage = alphaDamage * getAlphaDamageCoeff * controllableWeaponDamageCoeff
        //        * getArtilleryDamageCoeff * citadelCSAP(若 weapon ∈ WEAPONS_CSAP)
        // （FactoryArtillery.py:164；factories.rs:820-848）。alpha 或口径任一缺失 → null。
        Double damage = null;
        Double alphaDamage = p.alphaDamage();
        if (alphaDamage != null && caliberM != null) {
            double alphaCoeff = WeaponTables.alphaDamageCoeff(weapon, modifiers, false);
            double artyCoeff = WeaponTables.artilleryDamageCoeff(caliberM, weapon, modifiers,
                    Constants.HEAVY_CRUISER_SHELL_DIAMETER_M);
            double csap = weapon.isCsap() ? modifiers.coef("citadelDamageMultiplierCSAP") : 1.0;
            damage = alphaDamage * alphaCoeff * modifiers.coef("controllableWeaponDamageCoeff") * artyCoeff * csap;
        }

        // 穿深（FactoryArtillery.py:175-185；factories.rs:850-883）：
        //   HE  → floor(alphaPiercingHE * penetrationCoeffHE * GMPenetrationCoeffHE / GSPenetrationCoeffHE)
        //   CS  → floor(alphaPiercingCS)
        //   AP  → null（弹道模拟，无闭式公式）
        Double penetration;
        switch (weapon) {
            case MainHe, AtbaHe -> {
                Double alphaPiercingHe = p.alphaPiercingHe();
                if (alphaPiercingHe == null) {
                    penetration = null;
                } else {
                    double batteryHePenCoef = modifiers.coef(
                            isAtba ? "GSPenetrationCoeffHE" : "GMPenetrationCoeffHE");
                    double hePenCoef = modifiers.coef("penetrationCoeffHE") * batteryHePenCoef;
                    penetration = Math.floor(alphaPiercingHe * hePenCoef);
                }
            }
            case MainCs, AtbaCs -> {
                Double alphaPiercingCs = p.alphaPiercingCs();
                penetration = alphaPiercingCs == null ? null : Math.floor(alphaPiercingCs);
            }
            default -> penetration = null;
        }

        // 起火率：HE 与 AP 才有；CS 无（FactoryArtillery.py:171/188；factories.rs:885-923）。
        // 客户端 calculateBurnChance 返回 0..1 比例，卡面存百分比 → max(0, pre-clamp) * 100。
        Double burnChance = null;
        if (weapon == StatWeaponType.MainHe || weapon == StatWeaponType.MainAp
                || weapon == StatWeaponType.AtbaHe || weapon == StatWeaponType.AtbaAp) {
            Double burnProb = p.burnProb();
            if (burnProb != null) {
                boolean isSmall = WeaponTables.isSmallProjectile(BurnSpecies.Artillery, caliberM,
                        Constants.SMALL_PROJECTILE_MAX_DIAMETER_M);
                double preClamp = WeaponTables.calculateBurnChance(BurnSpecies.Artillery, level,
                        burnProb, modifiers, isSmall);
                burnChance = Math.max(0.0, preClamp) * 100.0;
            }
        }

        // 进水率 = uwCritical，HE 才有，百分比（FactoryArtillery.py:172；factories.rs:925-935）。
        Double floodChance = null;
        if (weapon == StatWeaponType.MainHe || weapon == StatWeaponType.AtbaHe) {
            Double uwCritical = p.uwCritical();
            if (uwCritical != null) {
                floodChance = uwCritical * 100.0;
            }
        }

        // 主/副炮备弹无限：AmmoCount::Infinite → Java 契约 -1（factories.rs:937-939；PreprocessedAmmo.py:6）。
        Integer maxAmmo = -1;

        return new ShipStats.Shell(name, ammo, damage, caliber, speed, penetration,
                burnChance, floodChance, maxAmmo, null);
    }
}
