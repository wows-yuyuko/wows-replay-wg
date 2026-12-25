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
 *
 * <p>以上都是白板（stock）配置。换型号后的数值在 {@code variants}，弹药的弹道 / 鱼雷参数在 {@code ammo}
 * （键 = Projectile 内部名，本船所有型号会用到的弹药都在里面）。</p>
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
        PrioritySector prioritySector,
        Variants variants,
        Map<String, Ammo> ammo) {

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
                            Double ammoSwitchTime, MainGun gun, List<Shell> shells,
                            Double sigma, DispersionCurve dispersionCurve, List<GunGroup> mounts) {
    }

    /** 散布曲线原始参数（BigWorld 单位）：射程 / 散布加成变化后按它重算椭圆，公式见 05 文档 §3.8。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DispersionCurve(Double minRadius, Double idealRadius, Double idealDistance,
                                  Double radiusOnZero, Double radiusOnDelim, Double radiusOnMax, Double delim) {
    }

    /**
     * 一组参数完全相同的主炮座。混装炮塔（如双联 + 三联）会有多组；
     * {@link MainGun} 只描述第一座，算总管数要用这里。{@code maxElevation} 是仰角上限（度）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GunGroup(Integer count, Integer numBarrels, Double caliber, Double reloadTime,
                           Double rotationSpeed, Double rotationTime, Double maxElevation,
                           List<String> ammo) {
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
    public record Secondaries(Double range, List<SecondaryMount> mounts, Double sigma) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SecondaryMount(Double caliber, String label, Double reloadTime, Double rotationSpeed,
                                 Double rotationTime, Integer numBarrels, Integer numMounts,
                                 Double dispersion, Double dispersionVertical, Shell shell,
                                 List<String> hardpoints, DispersionCurve dispersionCurve) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Torpedoes(Double reloadTime, List<Launcher> launchers, List<Torpedo> torpedoes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** 一座发射管（不合并）；{@code ammo} 是它能装的鱼雷内部名。 */
    public record Launcher(Double rotationSpeed, Double rotationTime, Integer numBarrels,
                           Double reloadTime, List<String> ammo) {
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

    /**
     * 消耗品卡（05 文档 §3.1）：{@code charges}=-1 表示无限。
     *
     * <p>{@code group}=ship / squadron（决定吃哪一组通用加成）；{@code slot} 是所在栏位；{@code variant} 是该船用的变体名。
     * 系数类字段（{@code speedBoost} / {@code artilleryRangeCoeff} / {@code reloadCoeff} / {@code aaDamageCoeff} /
     * {@code aaFlakCoeff}）是 GameParams 原值；半径：{@code detectionRadius} / {@code torpedoDetectionRadius} 米，
     * {@code smokeRadius} / {@code callFightersRadius} 公里。{@code modifiers} 是生效期间附加的加成
     * （名字与 meta/modifier-meta.json 同一套）。呼叫飞机的消耗品（战斗机、支援机组等）的完整参数看
     * {@code airSupport}：卡面字段 {@code callFighters*} 沿用客户端口径，对 {@code fighter} 类型是空的。</p>
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Consumable(String key, String name, String type, Double reloadTime, Double workTime,
                             Double preparationTime, Integer charges, Double maxCapacity,
                             Double minWorkTime, Double capacityRegen, Double detectionRadius,
                             Double regenerationHpSpeed, Double smokeRadius, Double smokeLifetime,
                             Double fightersCount, Double callFightersRadius,
                             Double callFightersTimeDelay, Double callFightersTimeFromHeaven,
                             Double planeRegenerationRate,
                             String group, Integer slot, String variant,
                             Double torpedoDetectionRadius, Double speedBoost, Double artilleryRangeCoeff,
                             Double reloadCoeff, Double torpedoReloadTime,
                             Double aaDamageCoeff, Double aaFlakCoeff, AirSupport airSupport,
                             Map<String, Double> modifiers) {
    }

    /** 消耗品叫来的飞机：架数、巡逻半径 km、接敌前延迟 s、到场时间 s（GameParams 原值，不含加成）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AirSupport(Double planes, Double radius, Double attackDelay, Double arrivalTime) {
    }

    // ── modules ─────────────────────────────────────────────────────────

    /** 槽位名：hull / engine / artillery / torpedoes / fireControl；选项只下发 key/name/cost。
     * {@code baseline} 是白板项，{@code top} 是研发链最末一项（详情页默认选它）。各型号的数值见 {@link Variants}。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Modules(List<Slot> slots) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Slot(String slot, String baseline, String top, List<Option> options) {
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
    public record Hull(Integer tonnage, Double length, Double width, Double height,
                       Double deckHeight, Double draft, Double enginePower) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** 炮座 / 发射管自身血量。{@code group}=artillery / secondary / torpedoes / aa；同组同口径同血量合并计数。 */
    public record ModuleHp(String group, Double caliber, Double hp, Double reloadTime, Integer count) {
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
                        HangarRestore hangarRestore, Ordnance ordnance,
                        String titleKey, Double health, Double minSpeed, Double maxSpeed,
                        Double boostTime, Double boostReload, Double visibility,
                        Double preparationTime, Double aimingTime, Double attackInterval,
                        Integer maxOnDeck, Integer startOnDeck,
                        Double damageTakenCoeff, Double attackerDamageTakenCoeff,
                        List<Consumable> consumables) {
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
                            Double maxDist, Double minDist, Double maxFlightDist, Double timeBetweenShots,
                            Double timeFromHeaven, Double flyAwayTime, Double climbAngle) {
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

    // ── variants（各型号数值）────────────────────────────────────────────

    /**
     * 换型号后的数值。页面按选中的型号查表，不用自己套公式。
     *
     * <ul>
     *   <li>船体决定的一切在 {@link HullVariant}；航速还看引擎，所以在它的 {@code mobility} 里按引擎列出；</li>
     *   <li>主炮看（装在该船体上的组件, 射控），鱼雷看装在该船体上的组件；数值相同的船体合并到 {@code hulls}。
     *       某个型号没有列出当前船体 = 这两项不能一起装。</li>
     * </ul>
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Variants(List<HullVariant> hulls, List<ArtilleryVariant> artillery,
                           List<TorpedoesVariant> torpedoes) {
    }

    /**
     * 一个船体型号。{@code visibility} 不含主炮射程隐蔽（= max(seaDetection, 当前主炮射程)）；
     * {@code submarineVisibility} 是被潜艇在各深度发现的距离（km，键 = 潜艇深度状态）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HullVariant(String key, Durability durability, List<MobilityVariant> mobility,
                              UnderwaterMobility underwaterMobility, Armor armor, Battery battery,
                              Secondaries secondaries, Visibility visibility,
                              Map<String, Double> submarineVisibility, Survivability survivability,
                              List<AntiAir> antiAir, List<AirStrike> airStrikes, DepthCharges depthCharges,
                              Hull hull, List<ModuleHp> moduleHp) {
    }

    /** {@code engine} 为空 = 这艘船没有引擎选项。{@code reverseSpeed} 是经验式，不是 GameParams 字段（05 §3.8）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MobilityVariant(String engine, Double speed, Double reverseSpeed, Double turningRadius,
                                  Double rudderTime) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ArtilleryVariant(String key, String fireControl, List<String> hulls, Artillery card,
                                   List<ModuleHp> moduleHp) {
    }

    /** {@code singleShot} = 可单发发射。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TorpedoesVariant(String key, List<String> hulls, Boolean singleShot, Torpedoes card,
                                   List<ModuleHp> moduleHp) {
    }

    /** 船体分段血量与起火 / 进水：{@code fire} / {@code flood} 每一项是一个起火点 / 进水点。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Survivability(List<Section> sections, List<DamageNode> fire, List<DamageNode> flood) {
    }

    /**
     * 船体分段。{@code key}=citadel / casemate / bow / stern / superstructure / auxiliaryRooms / hull；
     * {@code regenRatio} 是可回复比例（0..1）；{@code hp} 超过全船血量时等于没有上限，省略。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Section(String key, Double hp, Double regenRatio) {
    }

    /** {@code coeff}：起火点为起火系数、进水点为进水系数；{@code damagePerSec} 是每秒扣最大血量的百分比。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DamageNode(Double coeff, Double damagePerSec, Double duration) {
    }

    /** 防空。{@code artillery} 为空 = 该船体装哪种主炮都一样；否则只对列出的主炮成立（高平两用炮）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AntiAir(List<String> artillery, List<AntiAirBand> bands, List<Flak> flak,
                          PrioritySector prioritySector) {
    }

    /** {@code band}=short / medium / long。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AntiAirBand(String band, List<AntiAirAura> auras, List<AntiAirMount> mounts) {
    }

    /** {@code damage} 是每个伤害周期的伤害，{@code dps} 是客户端取整后的秒伤；距离 km，{@code hitChance} 0..1。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AntiAirAura(Double damage, Double dps, Double hitChance, Double minRange, Double maxRange) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AntiAirMount(String name, String titleKey, Double caliber, Integer numBarrels, Integer count) {
    }

    /** 黑云：{@code bursts} 是每轮朵数，{@code damage} 是单朵伤害。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Flak(String band, Integer bursts, Double damage, Double hitChance, Double minRange,
                       Double maxRange) {
    }

    // ── ammo（弹道 / 鱼雷参数）────────────────────────────────────────────

    /**
     * 一种弹药的原始参数（不含加成）。{@code species}=Artillery / Torpedo / Bomb / Rocket / DepthCharge / Mine …；
     * {@code speed}：炮弹是初速 m/s，鱼雷是节；{@code timeFactor} 只在不是 1 时给出（弹道按初速算，飞行时间
     * 要除以它；卡面显示的初速 = {@code speed × timeFactor}）；{@code caliber} mm；{@code mass} kg；{@code range} km；
     * {@code armingDistance} m；角度为度；{@code burnChance} / {@code floodChance} 是 0..1 原始概率（不夹取）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ammo(String titleKey, String species, String ammoType, Double alphaDamage, Double damage,
                       Double caliber, Double speed, Double timeFactor, Double mass, Double airDrag, Double krupp,
                       Double penetration, Double fuseTime, Double armingThreshold,
                       Double ricochetAngle, Double alwaysRicochetAngle,
                       @JsonProperty("isCapped") Boolean isCapped, Double capNormalizeMaxAngle,
                       Double burnChance, Double floodChance, Double range, Double visibility,
                       Double armingTime, Double armingDistance,
                       @JsonProperty("isDeepWater") Boolean isDeepWater, Integer torpedoType,
                       List<DamagePoint> damageByDistance) {
    }

    /** 伤害随航程变化：{@code distance} 是引信解除后又航行的距离（m），{@code coeff} 是伤害倍率。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DamagePoint(Double distance, Double coeff) {
    }
}
