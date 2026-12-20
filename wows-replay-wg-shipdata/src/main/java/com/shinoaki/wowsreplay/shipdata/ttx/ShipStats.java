package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;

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

    /** 该卡可 JSON 序列化的其余信息（P2 只算 stock 卡；consumables 归 P5）。 */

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
                            Double ammoSwitchTime, MainGun gun, List<Shell> shells) {
        public Artillery {
            shells = shells == null ? List.of() : List.copyOf(shells);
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

    public record Secondaries(Double range, List<SecondaryMount> mounts) {
        public Secondaries {
            mounts = mounts == null ? List.of() : List.copyOf(mounts);
        }
    }

    public record SecondaryMount(Double caliber, String label, Double reloadTime, Double rotationSpeed,
                                 Double rotationTime, Integer numBarrels, Integer numMounts,
                                 Double dispersion, Double dispersionVertical, Shell shell,
                                 List<String> hardpoints) {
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

    public record Launcher(Double rotationSpeed, Double rotationTime, Integer numBarrels) {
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
                        artillery.shells().stream().map(ShipStats::toVoShell).toList()),
                secondaries == null ? null : new ShipVo.Secondaries(
                        secondaries.range(),
                        secondaries.mounts().stream().map(m -> new ShipVo.SecondaryMount(
                                m.caliber(), m.label(), m.reloadTime(), m.rotationSpeed(), m.rotationTime(),
                                m.numBarrels(), m.numMounts(), m.dispersion(), m.dispersionVertical(),
                                toVoShell(m.shell()), m.hardpoints())).toList()),
                torpedoes == null ? null : new ShipVo.Torpedoes(
                        torpedoes.reloadTime(),
                        torpedoes.launchers().stream().map(l -> new ShipVo.Launcher(
                                l.rotationSpeed(), l.rotationTime(), l.numBarrels())).toList(),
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

    private static ShipVo.Shell toVoShell(Shell s) {
        return new ShipVo.Shell(s.name(), s.ammo(), s.damage(), s.caliber(), s.speed(), s.penetration(),
                s.burnChance(), s.floodChance(), s.maxAmmo(), s.disabledUnderwater());
    }
}