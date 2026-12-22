package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * 单船 VO：{@code out/ships/<shipId>.json}（05 文档 §3.1）。
 *
 * <p>{@code blueprint} 是 stock 选择下的 {@code ttx.ShipStats}（已归一单位）；
 * {@code stats.stock} 是扁平值（对拍/机器读）；{@code view} 是展示模板；{@code extras} 只放 GameParams 可得的旁路字段。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ShipVo(
        int schema,
        long id,
        String index,
        String name,
        int tier,
        String group,
        String type,
        String species,
        String nation,
        @JsonProperty("isPaperShip") Boolean isPaperShip,
        Cost cost,
        List<NextShip> nextShips,
        Blueprint blueprint,
        Modules modules,
        Stats stats,
        View view,
        Extras extras,
        Aircraft aircraft,
        SpecialAbilities specialAbilities,
        PrioritySector prioritySector) {

    public static final int SCHEMA = 1;

    /** {@code nextShips[].requires} 只用 xp/cr（gold 为 null → 省略）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NextShip(String name, String index, Cost requires) {
    }

    // ── blueprint（ttx.ShipStats）────────────────────────────────────────

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Blueprint(
            Durability durability,
            Mobility mobility,
            UnderwaterMobility underwaterMobility,
            Armor armor,
            Battery battery,
            Artillery artillery,
            Secondaries secondaries,
            Torpedoes torpedoes,
            FireControl fireControl,
            Visibility visibility,
            List<Consumable> consumables) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Durability(Double health, Double torpedoProtection) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Mobility(Double speed, Double turningRadius, Double rudderTime) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UnderwaterMobility(Double periscopeSpeed, Double speed, Double rudderTime, Double buoyancySpeed) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Armor(Double min, Double max) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Battery(Double capacity, Double regeneration) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Artillery(Double reloadTime, Double range, Double dispersion, Double dispersionVertical,
                            Double ammoSwitchTime, MainGun gun, List<Shell> shells) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MainGun(Double caliber, Integer numBarrels, Integer numGuns,
                          Double rotationSpeed, Double rotationTime) {
    }

    /** {@code ammo}=HE/AP/CS；{@code maxAmmo}=-1 表示无限；{@code name} 是 Projectile 内部名（非文本）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Shell(String name, String ammo, Double damage, Double caliber, Double speed,
                        Double penetration, Double burnChance, Double floodChance,
                        Integer maxAmmo, Boolean disabledUnderwater) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Secondaries(Double range, List<SecondaryMount> mounts) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SecondaryMount(Double caliber, String label, Double reloadTime, Double rotationSpeed,
                                 Double rotationTime, Integer numBarrels, Integer numMounts,
                                 Double dispersion, Double dispersionVertical, Shell shell,
                                 List<String> hardpoints) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Torpedoes(Double reloadTime, List<Launcher> launchers, List<Torpedo> torpedoes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Launcher(Double rotationSpeed, Double rotationTime, Integer numBarrels) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Torpedo(String name, Double damage, Double speed, Double range, Double visibility,
                          Double distanceOfMaxDamage,
                          @JsonProperty("isDamageIncreasing") Boolean isDamageIncreasing,
                          Boolean disabledUnderwater) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FireControl(Double maxDist) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Visibility(Double seaDetection, Double seaDetectionOnFire, Double airDetection,
                             Double airDetectionOnFire, Double detectionInSmoke,
                             Double mainGunRangeDetection, Double secondaryRangeDetection,
                             Double periscopeDepthDetection) {
    }

    /** 消耗品卡（05 文档 §3.1）：{@code charges}=-1 表示无限；{@code name} 带 {@code @} 前缀。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Consumable(String key, String name, String type, Double reloadTime, Double workTime,
                             Double preparationTime, Integer charges, Double maxCapacity,
                             Double minWorkTime, Double capacityRegen, Double detectionRadius,
                             Double regenerationHpSpeed, Double smokeRadius, Double smokeLifetime,
                             Double fightersCount, Double callFightersRadius,
                             Double callFightersTimeDelay, Double callFightersTimeFromHeaven,
                             Double planeRegenerationRate) {
    }

    // ── modules ─────────────────────────────────────────────────────────

    /** 槽位名：hull / engine / artillery / torpedoes / fireControl；选项只下发 key/name/cost。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Modules(List<Slot> slots) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Slot(String slot, String baseline, List<Option> options) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Option(String key, String name, Cost cost) {
    }

    // ── stats（机器可读：stock 卡 + 派生）────────────────────────────────

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stats(Stock stock) {
    }

    /** {@code rows} 按 {@code TtxStat.ALL} 顺序；{@code derived} 按 {@code DerivedStat.ALL} 顺序。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stock(List<StatRow> rows, List<DerivedRow> derived) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StatRow(String stat, String qualifier, Number value) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DerivedRow(String stat, String qualifier, Number value, String unit, String consumable) {
    }

    // ── extras ──────────────────────────────────────────────────────────

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Extras(Hull hull, List<ModuleHp> moduleHp) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Hull(Integer tonnage, Double length, Double width, Double height) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ModuleHp(String group, Double caliber, Double hp) {
    }

    // ── aircraft / air strike / depth charge（P5 收尾）──────────────────────

    /** 机组 / 空袭 / 深弹明细；三者都没有 → 整个 aircraft 为 null（省略）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Aircraft(List<Squadron> squadrons, List<AirStrike> airStrikes, DepthCharges depthCharges) {
    }

    /**
     * 一个机队槽的 upgrade（含 stock 与研发模块）。
     * {@code slot}：fighter / diveBomber / torpedoBomber / skipBomber（GameParams ucType 的槽位）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Squadron(String slot, String upgrade, boolean stock, List<Plane> planes) {
    }

    /** 一架飞机（Aircraft param）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Plane(String name, String role, List<String> subtypes, Integer squadronSize,
                        Integer attackFlightSize, Integer attackCount, Integer projectilesPerAttack,
                        Double attackCooldown, Double speedWithOrdnance, Double angleOfDive,
                        HangarRestore hangarRestore, Ordnance ordnance) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HangarRestore(Integer planes, Double time) {
    }

    /** 机载弹药（bombName 指向的 Projectile）。{@code kind}=planeAmmoType（bomb/skip/rocket/torpedo/depthcharge/mine）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ordnance(String name, String kind, String species, String ammoType, Double alphaDamage,
                           Double damage, Double burnProb, Double floodChance, Double hePenetration,
                           Double bulletDiameter, Double bulletMass, Double bulletSpeed, Double speed,
                           Double maxDist, Double fallingTimeCoef) {
    }

    /** 空袭：hull 的 airSupport 组件（ammoList=飞机；chargesNum / reloadTime / maxDist / minDist）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AirStrike(List<String> planes, List<Plane> aircraft, Integer charges, Double reloadTime,
                            Double maxDist, Double minDist) {
    }

    /** 船体深弹：hull 的 depthCharges 组件。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DepthCharges(Integer maxPacks, Double reloadTime, Integer numShots,
                               List<DepthChargeLauncher> launchers) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DepthChargeLauncher(String hardpoint, Integer numBombs, List<String> ammo) {
    }

    // ── special abilities（P5 收尾）──────────────────────────────────────

    /** Combat Instructions（RageMode）与主炮备选射击模式（SwitchableModeArtilleryModule）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SpecialAbilities(CombatInstructions combatInstructions, AlternativeFireMode alternativeFireMode) {
    }

    /**
     * 战斗指令（hull 的 specials 组件的 RageMode）。
     * {@code name}=rageModeName；{@code titleKey}=IDS_DOCK_RAGE_MODE_TITLE_<NAME>；{@code automatic}=isAutoUsage。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CombatInstructions(String name, String titleKey, String hull, boolean automatic,
                                     Double duration, Double preparation, Decay decay,
                                     Map<String, Object> modifiers, List<Trigger> triggers) {

        @JsonInclude(JsonInclude.Include.NON_NULL)
        public record Decay(Double delay, Double loss, Double period) {
        }

        /**
         * 一个 GameLogicTrigger（填充进度条的事件）。
         * {@code event}=activator type（RibbonActivator / PotentialDamageActivator / TimerActivator /
         * ConsumableUseActivator / AdjustmentShotActivator / VisibilityChangedActivator / 其它）；
         * 类型相关字段在 {@code details}。
         */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public record Trigger(String event, String progressName, Double gain, Integer requiredCount,
                              Integer maxActivations, Boolean startsEnabled, Map<String, Object> details) {
        }
    }

    /** 主炮备选射击模式（artillery 组件的 SwitchableModeArtilleryModule）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AlternativeFireMode(String component, Integer shotsCount, Double burstReloadTime,
                                      Double fullReloadTime, Map<String, Object> modifiers,
                                      List<AlternativeAmmo> secondaryAmmo) {
    }

    /**
     * 替代射击模式下装填的弹药；{@code limit} = 每场备弹（-1 无限，null 未知）。
     * {@code shell} 是这发替代弹的完整卡面参数（与 {@link Shell} 同形：伤害 / 口径 / 初速 / 穿深 / 起火率…）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AlternativeAmmo(String name, Long limit, Shell shell) {
    }

    // ── priority sector（P5 收尾）────────────────────────────────────────

    /**
     * 防空优先扇区（玩家按 AA sector 键选的扇区；wows-query {@code PrioritySectorStats} 同名口径）。
     * 只在有 {@code prioritySectorPhases} 的 AA 组件上产出；无 → 省略。
     *
     * @param instantDamage 激活瞬间伤害（squadron 血量百分比：startDamage × coef + bonus/100，≥0）
     * @param strength      扇区内峰值伤害倍率（各 phase strengthTo 的 max × coef + bonus/100）
     * @param duration      各 phase 时长之和 × phaseDuration 系数
     * @param cooldown      prioritySectorCooldown × cooldown 系数（可空）
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PrioritySector(Double instantDamage, Double strength, Double duration, Double cooldown) {
    }
}
