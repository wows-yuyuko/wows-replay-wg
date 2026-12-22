package com.shinoaki.wowsreplay.shipdata.ttx;

import java.util.List;

/**
 * 公式台账（05 文档 §3.4）：每条公式登记的语义、依赖 modifier 名与参考实现位置。
 *
 * <p>P2 已把出处行号补全（Rust 文件:行 / 客户端脚本:行）；P5 把 AA_* 两条也接上了
 * （{@code AntiAirDefense}）。19 条 P0 公式 + 14 条 P2 新增公式 + 2 条 P5 AA 公式均有 Java 落地。
 * 对拍样本见 {@code GoldenSamplesTest} / {@code DerivedCoreTest}。</p>
 */
public final class FormulaLedger {

    private FormulaLedger() {
    }

    public record Entry(FormulaId id, String summary, List<String> modifiers, String reference) {
    }

    public static final List<Entry> ENTRIES = List.of(
            new Entry(FormulaId.ARTILLERY_RELOAD, "装填补正：shotDelay × GMShotDelay",
                    List.of("GMShotDelay"), "factories.rs:1040-1054 / FactoryArtillery.py:32"),
            new Entry(FormulaId.ARTILLERY_RANGE, "射程：(maxDist ÷ 1000) × fc.maxDistCoef × GMMaxDist，受 GMMaxDistAbsoluteCap 限制",
                    List.of("GMMaxDist", "GMMaxDistAbsoluteCap"), "factories.rs:964-988 / FactoryArtillery.py:34,42,234"),
            new Entry(FormulaId.ARTILLERY_DISPERSION, "最大射程散布：dispersion_horizontal × 30；vertical = h × clampedCoeff",
                    List.of("GMIdealRadius"), "constants.rs:119-182 / factories.rs:1087-1128 / md938aab1.py:209-228"),
            new Entry(FormulaId.ARTILLERY_SIGMA, "sigmaCount × fc.sigmaCountCoef × GMSigmaCount",
                    List.of("GMSigmaCount"), "orchestration.rs:100-113"),
            new Entry(FormulaId.SALVO_DAMAGE, "单轮齐射 = 可瞄准炮座 Σ 管数 × 首个匹配弹种 damage；按弹种分组",
                    List.of(), "derived.rs:1288-1314（mount_salvo 1412-1417）"),
            new Entry(FormulaId.DPM, "每分钟伤害 = 齐射 × (60 ÷ reload)；reload<=0 不出行",
                    List.of(), "derived.rs:910-929 / 1288-1314 / wows-core units.rs:609-613"),
            new Entry(FormulaId.SPEED, "航速：maxSpeed × clamp(hull.speedCoef + engine.speedCoef,0,1) × speedCoef × speedCoefBattery",
                    List.of("speedCoef", "speedCoefBattery"), "factories.rs:161-232 / FactoryMobility.py:8"),
            new Entry(FormulaId.TURNING_RADIUS, "转向半径：hull.turningRadius 直接透传（无 modifier）",
                    List.of(), "factories.rs:161-232 / FactoryMobility.py:9"),
            new Entry(FormulaId.RUDDER_TIME, "转舵时间：hull.rudderTime × 2 ÷ 2.61 × SGRudderTime",
                    List.of("SGRudderTime"), "factories.rs:215-229 / PreprocessedHull.py:25 / m63fc2621.py:45"),
            new Entry(FormulaId.SEA_DETECTION, "水面隐蔽：visibilityFactor × visibilityDistCoeff × (大炮? GMBigGunVisibilityCoeff)；开火=sea+visibilityCoefFire；烟=visibilityCoefGKInSmoke",
                    List.of("visibilityDistCoeff", "GMBigGunVisibilityCoeff"), "factories.rs:1471-1604 / FactoryVisibility.pyc"),
            new Entry(FormulaId.AIR_DETECTION, "空中隐蔽：visibilityFactorByPlane × 同一 coeff；开火=air+visibilityCoefFireByPlane；潜望镜=visibilityFactorByPeriscope × visibilityForSubmarineCoeff",
                    List.of("visibilityDistCoeff", "GMBigGunVisibilityCoeff", "visibilityForSubmarineCoeff"), "factories.rs:1471-1604"),
            new Entry(FormulaId.TORPEDO_RELOAD, "鱼雷装填：非零 (shotDelay × GTShotDelay) 的最小值（平局取先出现）",
                    List.of("GTShotDelay"), "factories.rs:601-706 / FactoryTorpedoes.py:27-49"),
            new Entry(FormulaId.TORPEDO_SPEED, "鱼雷速度：speed × torpedoSpeedMultiplier × (ammoType==torpedo? normalTorpedoSpeedMultiplier:1) + torpedoSpeedBonus",
                    List.of("torpedoSpeedMultiplier", "normalTorpedoSpeedMultiplier", "torpedoSpeedBonus"), "factories.rs:478-497 / ModifiersApply.py:491-499"),
            new Entry(FormulaId.TORPEDO_DAMAGE, "鱼雷伤害：(alphaDamage ÷ 3 + damage) × torpedoDamageCoeff × controllableWeaponDamageCoeff",
                    List.of("torpedoDamageCoeff", "controllableWeaponDamageCoeff"), "factories.rs:459-476 / ModifiersApply.py:477-488"),
            new Entry(FormulaId.AA_DAMAGE,
                    "防空连续伤害：aura.areaDps(=round(areaDamage/areaDamagePeriod)) × AAAuraDamage × AAAuraDamageAbsolute（后者不在 MODIFIER_SETTINGS，stock=1）；flak 每发 bubbleDamage×7×AABubbleDamage（仅 far）；AAExtraBubbles 加到主 flak aura；AaRating = Σ aura.expectedDps×过境秒 + flak",
                    List.of("AAAuraDamage", "AABubbleDamage", "AAExtraBubbles"),
                    "wowsunpack ttx/anti_air.rs:420-535 / wows-ship-stats anti_air.rs / AntiAirDefense.java"),
            new Entry(FormulaId.AA_RANGE, "防空射程：每段 aura.maxDistance ÷ 1000（BigWorld→km）取最远 aura；flak 取最近 minDistance / 最短 maxDistance",
                    List.of(), "wowsunpack ttx/anti_air.rs:298-305, 346-354 / AntiAirDefense.java"),
            new Entry(FormulaId.FIRE_CHANCE, "起火率：HE/AP burnProb 经 calculateBurnChance（等级 High/Low 分支）→ max(0)×100",
                    List.of("burnChanceFactorHighLevel", "burnChanceFactorLowLevel", "burnChanceGMGSMultiplier", "artilleryBurnChanceBonus", "burnChanceMultiplier", "burnChanceBonus", "burnChanceFactorSmall", "burnChanceFactorBig"), "weapon_tables.rs:274-323 / factories.rs:885-923 / ModifiersApply.py:39-66"),
            new Entry(FormulaId.FLOOD_CHANCE, "进水率：HE uwCritical × 100",
                    List.of(), "factories.rs:925-935 / FactoryArtillery.py:172"),
            new Entry(FormulaId.MAX_HP, "血量：ceil(((health + healthPerLevel×level) × healthHullCoeff) ÷ 50) × 50；雷防 = floodProb×uwCoeffMultiplier×100+uwCoeffBonus",
                    List.of("healthPerLevel", "healthHullCoeff", "uwCoeffMultiplier", "uwCoeffBonus"), "factories.rs:94-143 / ModifiersApply.py:142-143 / PreprocessedHull.py:12"),
            new Entry(FormulaId.ARMOR_EXTREMES, "装甲极值：hull + 主炮硬点 armor，materialId=(key&0xFF)→collisionMaterialName→armorTypeClassifies，thickness>0，缺省 6/6",
                    List.of(), "factories.rs:350-435 / PreprocessedArmor.py:7-15 / ArmorConstants.py"),
            new Entry(FormulaId.AMMO_SWITCH_TIME, "弹种切换：shotDelay × ammoSwitchCoeff × GMShotDelay × switchAmmoReloadCoef",
                    List.of("GMShotDelay", "switchAmmoReloadCoef"), "factories.rs:1130-1142 / Components/Artillery.py:311"),
            new Entry(FormulaId.GUN_ROTATION, "炮塔转速：rotationSpeed[0] × GMRotationSpeed + GMRotationSpeedBonus；rotationTime=180/转速",
                    List.of("GMRotationSpeed", "GMRotationSpeedBonus"), "factories.rs:1144-1164 / FactoryArtillery.py:74-75"),
            new Entry(FormulaId.SHELL_DAMAGE, "炮弹伤害：alphaDamage × alphaDamageCoeff × controllableWeaponDamageCoeff × artilleryDamageCoeff × CSAP 系数",
                    List.of("allAlphaMultiplier", "GMAlphaFactor", "GSAlphaFactor", "GSMAlphaFactor", "GMHECSDamageCoeff", "GMDamageCoeff", "GMAPDamageCoeff", "GMCSDamageCoeff", "GMHeavyCruiserCaliberDamageCoeff", "GSDamageCoeff", "GSAPDamageCoeff", "GSCSDamageCoeff", "controllableWeaponDamageCoeff", "citadelDamageMultiplierCSAP"), "factories.rs:820-848 / weapon_tables.rs:124-209 / FactoryArtillery.py:164"),
            new Entry(FormulaId.SHELL_PENETRATION, "HE 穿深=floor(alphaPiercingHE×penetrationCoeffHE×GM/GS coeff)；CS=floor(alphaPiercingCS)；AP 无闭式→null",
                    List.of("penetrationCoeffHE", "GMPenetrationCoeffHE", "GSPenetrationCoeffHE"), "factories.rs:850-883 / FactoryArtillery.py:175-185"),
            new Entry(FormulaId.SHELL_BURN_CHANCE, "副炮/主炮 shell burnChance 的武器类型门（MainHe/MainAp/AtbaHe/AtbaAp）与 isSmallProjectile 阈值 0.16m",
                    List.of("rocketBurnChanceBonus", "bombBurnChanceBonus"), "weapon_tables.rs:244-323 / factories.rs:885-923"),
            new Entry(FormulaId.TORPEDO_RANGE, "鱼雷射程：maxDist × 30 ÷ 1000 × torpedoRangeCoefficient（BigWorld→km）",
                    List.of("torpedoRangeCoefficient"), "factories.rs:500-509 / FactoryTorpedoes.py:93"),
            new Entry(FormulaId.TORPEDO_VISIBILITY, "鱼雷可见性：visibilityFactor × torpedoVisibilityFactor",
                    List.of("torpedoVisibilityFactor"), "factories.rs:512-520 / FactoryTorpedoes.py:92"),
            new Entry(FormulaId.TORPEDO_DISTANCE_OF_MAX_DAMAGE, "最大伤害距离：(armingRun + 最大系数点距离) × 30 ÷ 1000；armingRun=maneuverDist>0 ? maneuverDist : speed×BW_KNOTS_TO_MPS×armingTime",
                    List.of(), "factories.rs:522-567 / FactoryTorpedoes.py:131-147"),
            new Entry(FormulaId.TORPEDO_TUBES, "鱼雷管数 = Σ launcher.numBarrels（>0 才出行）",
                    List.of(), "derived.rs:970-980"),
            new Entry(FormulaId.TORPEDO_LAUNCHER_ROTATION, "鱼雷发射管转速：rotationSpeed[0] × GTRotationSpeed + GTRotationSpeedBonus；rotationTime=180/转速",
                    List.of("GTRotationSpeed", "GTRotationSpeedBonus"), "factories.rs:628-656 / FactoryTorpedoes.py:74-80"),
            new Entry(FormulaId.SECONDARY_DISPERSION, "副炮散布：在副炮射程上 dispersion_horizontal × 30；vertical=h×clampedCoeff×30；GSIdealRadius 系数",
                    List.of("GSMaxDist", "GSIdealRadius", "GSShotDelay", "GSRotationSpeed", "GSRotationSpeedBonus"), "factories.rs:1265-1439 / constants.rs:164-182"),
            new Entry(FormulaId.UNDERWATER_MOBILITY, "水下机动：periscopeSpeed=maxSpeed×PERISCOPE coef×speedCoef×speedCoefBattery；speed=max(DEEP_WATER,INVUL)×speedCoef×speedCoefUW；rudder=buoyancyRudderTime×2/2.61×coeff",
                    List.of("speedCoef", "speedCoefBattery", "speedCoefUW", "buoyancyRudderTimeCoeff"), "factories.rs:284-345 / PreprocessedHull.py:24-26"),
            new Entry(FormulaId.BATTERY, "潜艇电池：capacity×batteryCapacityCoeff；regenRate×batteryRegenCoeff（capacity==0→null）",
                    List.of("batteryCapacityCoeff", "batteryRegenCoeff"), "factories.rs:241-264 / FactoryBattery.py:10-11")
    );
}