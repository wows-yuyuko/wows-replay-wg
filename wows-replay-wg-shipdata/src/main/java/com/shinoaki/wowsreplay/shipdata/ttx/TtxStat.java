package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * 卡面单值的枚举名（对应 wows-toolkit {@code ttx/labels.rs} 的 {@code TtxStat}）。
 *
 * <p>顺序即 {@code stats.stock.rows[]} 的输出顺序；常量名与产物 {@code stat} 字段一致。</p>
 */
public enum TtxStat {
    // Durability
    Health,
    TorpedoProtection,
    // Mobility
    Speed,
    TurningRadius,
    RudderTime,
    // Underwater mobility
    PeriscopeSpeed,
    SubmergedSpeed,
    DivingPlaneShiftTime,
    DiveSpeed,
    // Armor
    ArmorMin,
    ArmorMax,
    // Battery
    BatteryCapacity,
    BatteryRegeneration,
    // Artillery (main battery)
    ArtilleryReloadTime,
    ArtilleryRange,
    ArtilleryDispersion,
    ArtilleryDispersionVertical,
    ArtilleryAmmoSwitchTime,
    // Main gun mount
    GunCaliber,
    GunNumBarrels,
    GunNumGuns,
    GunRotationSpeed,
    GunRotationTime,
    // Shell
    ShellDamage,
    ShellCaliber,
    ShellSpeed,
    ShellPenetration,
    ShellBurnChance,
    ShellFloodChance,
    ShellMaxAmmo,
    ShellDisabledUnderwater,
    // Secondaries (ATBA)
    SecondaryRange,
    SecondaryReloadTime,
    SecondaryDispersion,
    SecondaryDispersionVertical,
    SecondaryGunCaliber,
    SecondaryGunNumBarrels,
    SecondaryGunNumGuns,
    SecondaryGunRotationSpeed,
    SecondaryGunRotationTime,
    SecondaryShellDamage,
    SecondaryShellCaliber,
    SecondaryShellSpeed,
    SecondaryShellPenetration,
    SecondaryShellBurnChance,
    SecondaryShellFloodChance,
    SecondaryShellMaxAmmo,
    // Torpedoes
    TorpedoReloadTime,
    LauncherRotationSpeed,
    LauncherRotationTime,
    LauncherNumBarrels,
    TorpedoDamage,
    TorpedoSpeed,
    TorpedoRange,
    TorpedoVisibility,
    TorpedoDistanceOfMaxDamage,
    TorpedoIsDamageIncreasing,
    TorpedoDisabledUnderwater,
    // Fire control
    FireControlMaxDist,
    // Consumables
    ConsumableReloadTime,
    ConsumableWorkTime,
    ConsumableCharges,
    ConsumablePreparationTime,
    ConsumableMaxCapacity,
    ConsumableDetectionRadius,
    ConsumableRegenerationHpSpeed,
    ConsumableSmokeRadius,
    ConsumableSmokeLifetime,
    ConsumableFightersCount,
    ConsumableCallFightersRadius,
    ConsumableCallFightersTimeDelay,
    ConsumableCallFightersTimeFromHeaven,
    ConsumablePlaneRegenerationRate,
    // Visibility
    SeaDetection,
    SeaDetectionOnFire,
    AirDetection,
    AirDetectionOnFire,
    DetectionInSmoke,
    MainGunRangeDetection,
    SecondaryRangeDetection,
    PeriscopeDepthDetection
}
