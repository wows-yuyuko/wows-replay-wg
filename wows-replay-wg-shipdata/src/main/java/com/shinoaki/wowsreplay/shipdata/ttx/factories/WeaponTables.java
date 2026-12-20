package com.shinoaki.wowsreplay.shipdata.ttx.factories;

import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;

/**
 * 武器类型分类表与炮弹伤害/起火公式（移植 wows-toolkit {@code ttx/weapon_tables.rs:1-323}）。
 *
 * <p>出处：客户端编译模块 {@code me5c906db}（ammoToStatWeaponTable、WEAPONS_* 集合）与
 * {@code Modifiers/ModifiersApply.py}（getAlphaDamageCoeff:430-474、getArtilleryDamageCoeff:355-392、
 * calculateBurnChance:39-66）。修饰符一律通过 {@link ModifierBundle#coef}/{@link ModifierBundle#bonus} 读取；
 * stock（identity）下系数为 1.0、加成为 0.0。</p>
 *
 * <p>只移植 stock 卡需要的纯函数；Rust 的 AppliedModifier 溯源列表不移植。Java 侧统一 double（Rust 为 f32）。</p>
 */
public final class WeaponTables {

    private WeaponTables() {
    }

    /**
     * 卡面武器类型：{@code me5c906db} enum_weapon 中炮弹路径用到的成员（weapon_tables.rs:31-98）。
     * avia/torpedo/laser 等非火炮成员统一归为 {@link #Other}。
     */
    public enum StatWeaponType {
        /** WEAPON_MAIN_AP（me5c906db STORE_NAME@1738）。 */
        MainAp,
        /** WEAPON_MAIN_HE（me5c906db STORE_NAME@1750）。 */
        MainHe,
        /** WEAPON_MAIN_CS（me5c906db STORE_NAME@2110）。 */
        MainCs,
        /** WEAPON_ATBA_AP（me5c906db STORE_NAME@1762）。 */
        AtbaAp,
        /** WEAPON_ATBA_HE（me5c906db STORE_NAME@1774）。 */
        AtbaHe,
        /** WEAPON_ATBA_CS（me5c906db STORE_NAME@2122）。 */
        AtbaCs,
        /** 非主炮/ATBA 的卡面武器（炸弹、鱼雷、激光……）。 */
        Other;

        /** WEAPONS_MAIN = (MAIN_AP, MAIN_HE, MAIN_CS)（me5c906db BUILD_TUPLE@2758）。 */
        public boolean isMain() {
            return this == MainAp || this == MainHe || this == MainCs;
        }

        /** WEAPONS_ATBA = (ATBA_AP, ATBA_HE, ATBA_CS)（me5c906db BUILD_TUPLE@2773）。 */
        public boolean isAtba() {
            return this == AtbaAp || this == AtbaHe || this == AtbaCs;
        }

        /**
         * WEAPONS_HECS = (MAIN_HE, MAIN_CS)（me5c906db BUILD_TUPLE@3214）。
         * 注意只有主炮：ATBA 的 HE/CS 不计入（getArtilleryDamageCoeff 不读 WEAPONS_ATBA_HECS）。
         */
        public boolean isHecs() {
            return this == MainHe || this == MainCs;
        }

        /**
         * WEAPONS_CSAP = (ATBA_CS, ATBA_AP, MAIN_AP, MAIN_CS)（me5c906db BUILD_TUPLE@3244）。
         * createAmmoTTX 里 citadelDamageMultiplierCSAP 的闸门（FactoryArtillery.py:163）；HE 不在其中。
         */
        public boolean isCsap() {
            return this == AtbaCs || this == AtbaAp || this == MainAp || this == MainCs;
        }

        /**
         * artilleryToAtbaStatWeaponTable（me5c906db BUILD_MAP@5092）：主炮 AP/HE/CS 映射到 ATBA 对应成员；
         * 不在表里的类型原样返回（FactoryArtillery.py:160-161 的 in 判断）。weapon_tables.rs:90-97。
         */
        public StatWeaponType toAtba() {
            return switch (this) {
                case MainAp -> AtbaAp;
                case MainHe -> AtbaHe;
                case MainCs -> AtbaCs;
                default -> this;
            };
        }
    }

    /** calculateBurnChance 按 projectile 家族分支的种类（ammoParams.typeinfo.species；ModifiersApply.py:41-52）。 */
    public enum BurnSpecies {
        Artillery,
        Rocket,
        /** ProjectileTypes.PLANE_BOMBS：炸弹与跳弹。 */
        PlaneBomb,
        /** 鱼雷、深弹等：只走公共尾部。 */
        Other
    }

    /**
     * getAmmoToStatWeaponTable(ammo)（me5c906db BUILD_MAP@4844）：ammoToStatWeaponTable.get(ammo, default)。
     * 只有 "AP"/"HE"/"CS" 映射到主炮成员，其它（含 null）一律 {@link StatWeaponType#Other}。
     * weapon_tables.rs:100-112。
     */
    public static StatWeaponType ammoToStatWeaponTable(String ammo) {
        if (ammo == null) return StatWeaponType.Other;
        return switch (ammo) {
            case "AP" -> StatWeaponType.MainAp;
            case "HE" -> StatWeaponType.MainHe;
            case "CS" -> StatWeaponType.MainCs;
            default -> StatWeaponType.Other;
        };
    }

    /**
     * getAlphaDamageCoeff(ammoParams, modifier) 的炮弹路径（ModifiersApply.py:430-474；weapon_tables.rs:114-144）。
     *
     * <p>只取 weaponType 分支（458-466）：allAlphaMultiplier × 主炮 GMAlphaFactor，或 ATBA GSAlphaFactor
     * （alt 模式再乘 GSMAlphaFactor）。火箭/炸弹/深弹的 species 分支不适用于 Artillery 炮弹。</p>
     *
     * @param isAltMode weaponMode &amp; WeaponModeFlags.ALT_MODE（ModifiersApply.py:465）；stock 炮弹恒为 false
     */
    public static double alphaDamageCoeff(StatWeaponType weapon, ModifierBundle modifiers, boolean isAltMode) {
        double coeff = modifiers.coef("allAlphaMultiplier");
        if (weapon.isMain()) {
            coeff *= modifiers.coef("GMAlphaFactor");
        } else if (weapon.isAtba()) {
            coeff *= modifiers.coef("GSAlphaFactor");
            if (isAltMode) {
                coeff *= modifiers.coef("GSMAlphaFactor");
            }
        }
        return coeff;
    }

    /**
     * getArtilleryDamageCoeff(caliber, statWeaponType, modifier, onFire=False)（ModifiersApply.py:355-392；
     * weapon_tables.rs:146-209）。
     *
     * <p>caliber 为米（preprocessedAmmo.caliber，FactoryArtillery.py:164）。onFire 在 TTX 路径恒为 false，
     * 故 HEDamageCoeffIfOnFire 分支不移植。AP 在 caliber &gt;= heavyCruiserDiameterM 时追加
     * GMHeavyCruiserCaliberDamageCoeff（ModifiersApply.py:26 的 caliber_fits_heavy_cruiser）。</p>
     *
     * @param caliberM              炮弹口径（米）
     * @param heavyCruiserDiameterM 重巡 AP 门槛：{@code Constants.HEAVY_CRUISER_SHELL_DIAMETER_M}（0.19 m）
     */
    public static double artilleryDamageCoeff(double caliberM, StatWeaponType weapon, ModifierBundle modifiers,
                                              double heavyCruiserDiameterM) {
        if (weapon.isMain()) {
            double y = modifiers.coef("GMDamageCoeff");
            switch (weapon) {
                case MainAp -> {
                    y *= modifiers.coef("GMAPDamageCoeff");
                    if (caliberM >= heavyCruiserDiameterM) {
                        y *= modifiers.coef("GMHeavyCruiserCaliberDamageCoeff");
                    }
                }
                case MainCs -> y *= modifiers.coef("GMCSDamageCoeff");
                default -> {
                    // MainHe：只有 onFire 分支会追加系数，TTX 路径不取（ModifiersApply.py:370/388）。
                }
            }
            if (weapon.isHecs()) {
                y *= modifiers.coef("GMHECSDamageCoeff");
            }
            return y;
        }
        if (weapon.isAtba()) {
            double y = modifiers.coef("GSDamageCoeff");
            switch (weapon) {
                case AtbaCs -> y *= modifiers.coef("GSCSDamageCoeff");
                case AtbaAp -> y *= modifiers.coef("GSAPDamageCoeff");
                default -> {
                    // AtbaHe：只有 onFire 分支会追加系数，TTX 路径不取。
                }
            }
            return y;
        }
        return 1.0;
    }

    /**
     * isSmallProjectile(species, bulletDiametr, SMALL_PROJECTILE_MAX_DIAMETER)（Modifiers/__init__.py:5-12；
     * weapon_tables.rs:236-250）。PlaneBomb 永远不算小口径；其它种类按 {@code bulletDiametr <= maxDiameterM}
     * 判断，无 bulletDiametr（null）时落到 return True → 小口径。
     */
    public static boolean isSmallProjectile(BurnSpecies species, Double bulletDiametrM, double maxDiameterM) {
        return species != BurnSpecies.PlaneBomb
                && (bulletDiametrM == null || bulletDiametrM <= maxDiameterM);
    }

    /**
     * calculateBurnChance(ammoOwnerLevel, ammoParams, modifier, initialBurnProb)（ModifiersApply.py:39-66；
     * weapon_tables.rs:252-323）。返回调用方 max(0) 之前的 pre-clamp 值（客户端在末尾 max(result, 0)）。
     *
     * <p>Artillery：等级 &gt; MAX_SMALL_CATEGORY_LEVEL(7) 用 burnChanceFactorHighLevel，否则
     * burnChanceFactorLowLevel；再乘 burnChanceGMGSMultiplier、加 artilleryBurnChanceBonus。
     * Rocket 加 rocketBurnChanceBonus，PlaneBomb 加 bombBurnChanceBonus，Other 只走公共尾部。
     * 公共尾部：乘 burnChanceMultiplier、加 burnChanceBonus，再按 isSmall 加
     * burnChanceFactorSmall / burnChanceFactorBig。</p>
     *
     * @param level           ship tier（ammoOwnerLevel）
     * @param initialBurnProb 0..1 的 burnProb（AP 的 "N/A" 哨兵 -0.5 会得到负值，由调用方夹到 0）
     * @param isSmall         {@link #isSmallProjectile} 的判定结果
     */
    public static double calculateBurnChance(BurnSpecies species, int level, double initialBurnProb,
                                             ModifierBundle modifiers, boolean isSmall) {
        double prob = initialBurnProb;
        switch (species) {
            case Artillery -> {
                if (level > Constants.MAX_SMALL_CATEGORY_LEVEL) {
                    prob *= modifiers.coef("burnChanceFactorHighLevel");
                } else {
                    prob *= modifiers.coef("burnChanceFactorLowLevel");
                }
                prob *= modifiers.coef("burnChanceGMGSMultiplier");
                prob += modifiers.bonus("artilleryBurnChanceBonus");
            }
            case Rocket -> prob += modifiers.bonus("rocketBurnChanceBonus");
            case PlaneBomb -> prob += modifiers.bonus("bombBurnChanceBonus");
            case Other -> {
                // 只走公共尾部。
            }
        }
        prob *= modifiers.coef("burnChanceMultiplier");
        prob += modifiers.bonus("burnChanceBonus");
        if (isSmall) {
            prob += modifiers.bonus("burnChanceFactorSmall");
        } else {
            prob += modifiers.bonus("burnChanceFactorBig");
        }
        return prob;
    }
}
