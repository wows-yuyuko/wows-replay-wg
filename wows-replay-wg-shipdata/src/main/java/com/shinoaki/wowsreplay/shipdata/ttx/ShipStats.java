package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 港内卡面（TTX）全量结构（移植 wows-toolkit {@code ttx/model.rs} 的 {@code ShipStats}）。
 *
 * <p>字段与 {@link ShipVo.Blueprint} 一一对应、同单位；null = 该分段/字段不可计算（不编造默认值）。
 * 所有值已经是卡面单位：km / m / mm / kn / s / hp / 百分比（0–100）/ deg/s。</p>
 */
public record ShipStats(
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
        List<ShipVo.Consumable> consumables) {

    /** 该卡可 JSON 序列化的其余信息（consumables 见 P5）。 */

    public record Durability(Double health, Double torpedoProtection) {
    }

    public record Mobility(Double speed, Double turningRadius, Double rudderTime) {
    }

    public record UnderwaterMobility(Double periscopeSpeed, Double speed, Double rudderTime, Double buoyancySpeed) {
    }

    public record Armor(Double min, Double max) {
    }

    public record Battery(Double capacity, Double regeneration) {
    }

    public record Artillery(Double reloadTime, Double range, Double dispersion, Double dispersionVertical,
                            Double ammoSwitchTime, MainGun gun, List<Shell> shells,
                            Double sigma, Constants.DispersionCurve dispersionCurve, List<GunGroup> mounts) {
        public Artillery {
            shells = shells == null ? List.of() : List.copyOf(shells);
            mounts = mounts == null ? List.of() : List.copyOf(mounts);
        }
    }

    /** 参数完全相同的一组主炮座（混装炮塔会有多组）。 */
    public record GunGroup(Integer count, Integer numBarrels, Double caliber, Double reloadTime,
                           Double rotationSpeed, Double rotationTime, Double maxElevation, List<String> ammo) {
        public GunGroup {
            ammo = ammo == null ? List.of() : List.copyOf(ammo);
        }
    }

    public record MainGun(Double caliber, Integer numBarrels, Integer numGuns,
                          Double rotationSpeed, Double rotationTime) {
    }

    /** ammo = HE/AP/CS；maxAmmo = -1 表示无限；name 是 Projectile 内部名（无 @）。 */
    public record Shell(String name, String ammo, Double damage, Double caliber, Double speed,
                        Double penetration, Double burnChance, Double floodChance,
                        Integer maxAmmo, Boolean disabledUnderwater) {
    }

    public record Secondaries(Double range, List<SecondaryMount> mounts, Double sigma) {
        public Secondaries {
            mounts = mounts == null ? List.of() : List.copyOf(mounts);
        }
    }

    public record SecondaryMount(Double caliber, String label, Double reloadTime, Double rotationSpeed,
                                 Double rotationTime, Integer numBarrels, Integer numMounts,
                                 Double dispersion, Double dispersionVertical, Shell shell,
                                 List<String> hardpoints, Constants.DispersionCurve dispersionCurve) {
        public SecondaryMount {
            hardpoints = hardpoints == null ? List.of() : List.copyOf(hardpoints);
        }
    }

    public record Torpedoes(Double reloadTime, List<Launcher> launchers, List<Torpedo> torpedoes) {
        public Torpedoes {
            launchers = launchers == null ? List.of() : List.copyOf(launchers);
            torpedoes = torpedoes == null ? List.of() : List.copyOf(torpedoes);
        }
    }

    public record Launcher(Double rotationSpeed, Double rotationTime, Integer numBarrels,
                           Double reloadTime, List<String> ammo) {
        public Launcher {
            ammo = ammo == null ? List.of() : List.copyOf(ammo);
        }
    }

    public record Torpedo(String name, Double damage, Double speed, Double range, Double visibility,
                          Double distanceOfMaxDamage, Boolean isDamageIncreasing, Boolean disabledUnderwater) {
    }

    public record FireControl(Double maxDist) {
    }

    public record Visibility(Double seaDetection, Double seaDetectionOnFire, Double airDetection,
                             Double airDetectionOnFire, Double detectionInSmoke,
                             Double mainGunRangeDetection, Double secondaryRangeDetection,
                             Double periscopeDepthDetection) {
    }

    /** stock 卡可直接映射到产物 {@link ShipVo.Blueprint}（P4 输出层用）。 */
    public ShipVo.Blueprint toBlueprint() {
        return new ShipVo.Blueprint(
                durability == null ? null : new ShipVo.Durability(durability.health(), durability.torpedoProtection()),
                mobility == null ? null : new ShipVo.Mobility(mobility.speed(), mobility.turningRadius(), mobility.rudderTime()),
                underwaterMobility == null ? null : new ShipVo.UnderwaterMobility(
                        underwaterMobility.periscopeSpeed(), underwaterMobility.speed(),
                        underwaterMobility.rudderTime(), underwaterMobility.buoyancySpeed()),
                armor == null ? null : new ShipVo.Armor(armor.min(), armor.max()),
                battery == null ? null : new ShipVo.Battery(battery.capacity(), battery.regeneration()),
                artillery == null ? null : new ShipVo.Artillery(
                        artillery.reloadTime(), artillery.range(), artillery.dispersion(), artillery.dispersionVertical(),
                        artillery.ammoSwitchTime(),
                        artillery.gun() == null ? null : new ShipVo.MainGun(
                                artillery.gun().caliber(), artillery.gun().numBarrels(), artillery.gun().numGuns(),
                                artillery.gun().rotationSpeed(), artillery.gun().rotationTime()),
                        artillery.shells().stream().map(ShipStats::toVoShell).toList(),
                        artillery.sigma(), toVoCurve(artillery.dispersionCurve()),
                        artillery.mounts().stream().map(g -> new ShipVo.GunGroup(
                                g.count(), g.numBarrels(), g.caliber(), g.reloadTime(), g.rotationSpeed(),
                                g.rotationTime(), g.maxElevation(), g.ammo())).toList()),
                secondaries == null ? null : new ShipVo.Secondaries(
                        secondaries.range(),
                        secondaries.mounts().stream().map(m -> new ShipVo.SecondaryMount(
                                m.caliber(), m.label(), m.reloadTime(), m.rotationSpeed(), m.rotationTime(),
                                m.numBarrels(), m.numMounts(), m.dispersion(), m.dispersionVertical(),
                                toVoShell(m.shell()), m.hardpoints(), toVoCurve(m.dispersionCurve()))).toList(),
                        secondaries.sigma()),
                torpedoes == null ? null : new ShipVo.Torpedoes(
                        torpedoes.reloadTime(),
                        torpedoes.launchers().stream().map(l -> new ShipVo.Launcher(
                                l.rotationSpeed(), l.rotationTime(), l.numBarrels(), l.reloadTime(), l.ammo())).toList(),
                        torpedoes.torpedoes().stream().map(t -> new ShipVo.Torpedo(
                                t.name(), t.damage(), t.speed(), t.range(), t.visibility(), t.distanceOfMaxDamage(),
                                t.isDamageIncreasing(), t.disabledUnderwater())).toList()),
                fireControl == null ? null : new ShipVo.FireControl(fireControl.maxDist()),
                visibility == null ? null : new ShipVo.Visibility(
                        visibility.seaDetection(), visibility.seaDetectionOnFire(),
                        visibility.airDetection(), visibility.airDetectionOnFire(),
                        visibility.detectionInSmoke(), visibility.mainGunRangeDetection(),
                        visibility.secondaryRangeDetection(), visibility.periscopeDepthDetection()),
                consumables);
    }

    private static ShipVo.DispersionCurve toVoCurve(Constants.DispersionCurve c) {
        return c == null ? null : new ShipVo.DispersionCurve(c.minRadius(), c.idealRadius(), c.idealDistance(),
                c.radiusOnZero(), c.radiusOnDelim(), c.radiusOnMax(), c.delim());
    }

    /**
     * 卡面单值展平（05 文档 §3.3）：按 {@link TtxStat} 声明顺序输出所有非空值，
     * 同一 stat 的多行带 qualifier（弹种 → {@code shell.ammo}，缺失时用弹名；副炮 → mount label；
     * 鱼雷 → 鱼雷名；鱼雷发射器 → 数组下标字符串）。
     *
     * <p>搬运自 Rust {@code wowsunpack::ttx::model::ShipStats::rows} 的语义，但 Java 契约
     * {@link ShipVo.StatRow#value()} 是 {@code Number}：布尔值输出 1/0（整型），
     * 布尔语义仍在 {@link com.shinoaki.wowsreplay.shipdata.emit.ShipVo.Blueprint} 里有原字段。</p>
     *
     * <p>consumables 为空时不出 consumable 行。顺序按枚举声明稳定排序。</p>
     */
    public List<ShipVo.StatRow> rows() {
        var rows = new ArrayList<ShipVo.StatRow>();
        if (durability != null) {
            add(rows, TtxStat.Health, durability.health());
            add(rows, TtxStat.TorpedoProtection, durability.torpedoProtection());
        }
        if (mobility != null) {
            add(rows, TtxStat.Speed, mobility.speed());
            add(rows, TtxStat.TurningRadius, mobility.turningRadius());
            add(rows, TtxStat.RudderTime, mobility.rudderTime());
        }
        if (underwaterMobility != null) {
            add(rows, TtxStat.PeriscopeSpeed, underwaterMobility.periscopeSpeed());
            add(rows, TtxStat.SubmergedSpeed, underwaterMobility.speed());
            add(rows, TtxStat.DivingPlaneShiftTime, underwaterMobility.rudderTime());
            add(rows, TtxStat.DiveSpeed, underwaterMobility.buoyancySpeed());
        }
        if (armor != null) {
            add(rows, TtxStat.ArmorMin, armor.min());
            add(rows, TtxStat.ArmorMax, armor.max());
        }
        if (battery != null) {
            add(rows, TtxStat.BatteryCapacity, battery.capacity());
            add(rows, TtxStat.BatteryRegeneration, battery.regeneration());
        }
        if (artillery != null) {
            add(rows, TtxStat.ArtilleryReloadTime, artillery.reloadTime());
            add(rows, TtxStat.ArtilleryRange, artillery.range());
            add(rows, TtxStat.ArtilleryDispersion, artillery.dispersion());
            add(rows, TtxStat.ArtilleryDispersionVertical, artillery.dispersionVertical());
            add(rows, TtxStat.ArtilleryAmmoSwitchTime, artillery.ammoSwitchTime());
            var gun = artillery.gun();
            if (gun != null) {
                add(rows, TtxStat.GunCaliber, gun.caliber());
                add(rows, TtxStat.GunNumBarrels, gun.numBarrels());
                add(rows, TtxStat.GunNumGuns, gun.numGuns());
                add(rows, TtxStat.GunRotationSpeed, gun.rotationSpeed());
                add(rows, TtxStat.GunRotationTime, gun.rotationTime());
            }
            for (var shell : artillery.shells()) {
                String q = shell.ammo() != null ? shell.ammo() : shell.name();
                add(rows, TtxStat.ShellDamage, q, shell.damage());
                add(rows, TtxStat.ShellCaliber, q, shell.caliber());
                add(rows, TtxStat.ShellSpeed, q, shell.speed());
                add(rows, TtxStat.ShellPenetration, q, shell.penetration());
                add(rows, TtxStat.ShellBurnChance, q, shell.burnChance());
                add(rows, TtxStat.ShellFloodChance, q, shell.floodChance());
                add(rows, TtxStat.ShellMaxAmmo, q, shell.maxAmmo());
                addBool(rows, TtxStat.ShellDisabledUnderwater, q, shell.disabledUnderwater());
            }
        }
        if (secondaries != null) {
            add(rows, TtxStat.SecondaryRange, secondaries.range());
            for (var m : secondaries.mounts()) {
                String q = m.label();
                add(rows, TtxStat.SecondaryReloadTime, q, m.reloadTime());
                add(rows, TtxStat.SecondaryDispersion, q, m.dispersion());
                add(rows, TtxStat.SecondaryDispersionVertical, q, m.dispersionVertical());
                add(rows, TtxStat.SecondaryGunCaliber, q, m.caliber());
                add(rows, TtxStat.SecondaryGunNumBarrels, q, m.numBarrels());
                add(rows, TtxStat.SecondaryGunNumGuns, q, m.numMounts());
                add(rows, TtxStat.SecondaryGunRotationSpeed, q, m.rotationSpeed());
                add(rows, TtxStat.SecondaryGunRotationTime, q, m.rotationTime());
                var shell = m.shell();
                if (shell != null) {
                    add(rows, TtxStat.SecondaryShellDamage, q, shell.damage());
                    add(rows, TtxStat.SecondaryShellCaliber, q, shell.caliber());
                    add(rows, TtxStat.SecondaryShellSpeed, q, shell.speed());
                    add(rows, TtxStat.SecondaryShellPenetration, q, shell.penetration());
                    add(rows, TtxStat.SecondaryShellBurnChance, q, shell.burnChance());
                    add(rows, TtxStat.SecondaryShellFloodChance, q, shell.floodChance());
                    add(rows, TtxStat.SecondaryShellMaxAmmo, q, shell.maxAmmo());
                }
            }
        }
        if (torpedoes != null) {
            add(rows, TtxStat.TorpedoReloadTime, torpedoes.reloadTime());
            for (int i = 0; i < torpedoes.launchers().size(); i++) {
                var l = torpedoes.launchers().get(i);
                String q = Integer.toString(i);
                add(rows, TtxStat.LauncherRotationSpeed, q, l.rotationSpeed());
                add(rows, TtxStat.LauncherRotationTime, q, l.rotationTime());
                add(rows, TtxStat.LauncherNumBarrels, q, l.numBarrels());
            }
            for (var t : torpedoes.torpedoes()) {
                String q = t.name();
                add(rows, TtxStat.TorpedoDamage, q, t.damage());
                add(rows, TtxStat.TorpedoSpeed, q, t.speed());
                add(rows, TtxStat.TorpedoRange, q, t.range());
                add(rows, TtxStat.TorpedoVisibility, q, t.visibility());
                add(rows, TtxStat.TorpedoDistanceOfMaxDamage, q, t.distanceOfMaxDamage());
                addBool(rows, TtxStat.TorpedoIsDamageIncreasing, q, t.isDamageIncreasing());
                addBool(rows, TtxStat.TorpedoDisabledUnderwater, q, t.disabledUnderwater());
            }
        }
        if (fireControl != null) {
            add(rows, TtxStat.FireControlMaxDist, fireControl.maxDist());
        }
        if (visibility != null) {
            add(rows, TtxStat.SeaDetection, visibility.seaDetection());
            add(rows, TtxStat.SeaDetectionOnFire, visibility.seaDetectionOnFire());
            add(rows, TtxStat.AirDetection, visibility.airDetection());
            add(rows, TtxStat.AirDetectionOnFire, visibility.airDetectionOnFire());
            add(rows, TtxStat.DetectionInSmoke, visibility.detectionInSmoke());
            add(rows, TtxStat.MainGunRangeDetection, visibility.mainGunRangeDetection());
            add(rows, TtxStat.SecondaryRangeDetection, visibility.secondaryRangeDetection());
            add(rows, TtxStat.PeriscopeDepthDetection, visibility.periscopeDepthDetection());
        }
        if (consumables != null) {
            for (ShipVo.Consumable c : consumables) {
                String q = c.type();
                add(rows, TtxStat.ConsumableReloadTime, q, c.reloadTime());
                add(rows, TtxStat.ConsumableWorkTime, q, c.workTime());
                add(rows, TtxStat.ConsumableCharges, q, c.charges());
                add(rows, TtxStat.ConsumablePreparationTime, q, c.preparationTime());
                add(rows, TtxStat.ConsumableMaxCapacity, q, c.maxCapacity());
                add(rows, TtxStat.ConsumableDetectionRadius, q, c.detectionRadius());
                add(rows, TtxStat.ConsumableRegenerationHpSpeed, q, c.regenerationHpSpeed());
                add(rows, TtxStat.ConsumableSmokeRadius, q, c.smokeRadius());
                add(rows, TtxStat.ConsumableSmokeLifetime, q, c.smokeLifetime());
                add(rows, TtxStat.ConsumableFightersCount, q, c.fightersCount());
                add(rows, TtxStat.ConsumableCallFightersRadius, q, c.callFightersRadius());
                add(rows, TtxStat.ConsumableCallFightersTimeDelay, q, c.callFightersTimeDelay());
                add(rows, TtxStat.ConsumableCallFightersTimeFromHeaven, q, c.callFightersTimeFromHeaven());
                add(rows, TtxStat.ConsumablePlaneRegenerationRate, q, c.planeRegenerationRate());
            }
        }
        rows.sort(Comparator.comparingInt(r -> TtxStat.valueOf(r.stat()).ordinal()));
        return List.copyOf(rows);
    }

    private static void add(List<ShipVo.StatRow> rows, TtxStat stat, Number value) {
        if (value != null) rows.add(new ShipVo.StatRow(stat.name(), null, value));
    }

    private static void add(List<ShipVo.StatRow> rows, TtxStat stat, String qualifier, Number value) {
        if (value != null) rows.add(new ShipVo.StatRow(stat.name(), qualifier, value));
    }

    private static void addBool(List<ShipVo.StatRow> rows, TtxStat stat, String qualifier, Boolean value) {
        if (value != null) rows.add(new ShipVo.StatRow(stat.name(), qualifier, value ? 1 : 0));
    }

    public static ShipVo.Shell toVoShell(Shell s) {
        return new ShipVo.Shell(s.name(), s.ammo(), s.damage(), s.caliber(), s.speed(), s.penetration(),
                s.burnChance(), s.floodChance(), s.maxAmmo(), s.disabledUnderwater());
    }
}