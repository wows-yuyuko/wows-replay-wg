package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * 内部公式 ID（05 文档 §3.4 的公式台账）。只在 Java 引擎与单测内使用，不随产物下发。
 */
public enum FormulaId {
    ARTILLERY_RELOAD("artilleryReload"),
    ARTILLERY_RANGE("artilleryRange"),
    ARTILLERY_DISPERSION("artilleryDispersion"),
    ARTILLERY_SIGMA("artillerySigma"),
    SALVO_DAMAGE("salvoDamage"),
    DPM("dpm"),
    SPEED("speed"),
    TURNING_RADIUS("turningRadius"),
    RUDDER_TIME("rudderTime"),
    SEA_DETECTION("seaDetection"),
    AIR_DETECTION("airDetection"),
    TORPEDO_RELOAD("torpedoReload"),
    TORPEDO_SPEED("torpedoSpeed"),
    TORPEDO_DAMAGE("torpedoDamage"),
    AA_DAMAGE("aaDamage"),
    AA_RANGE("aaRange"),
    FIRE_CHANCE("fireChance"),
    FLOOD_CHANCE("floodChance"),
    MAX_HP("maxHp"),
    // ── P2 落地时补登记的公式 ──
    ARMOR_EXTREMES("armorExtremes"),
    AMMO_SWITCH_TIME("ammoSwitchTime"),
    GUN_ROTATION("gunRotation"),
    SHELL_DAMAGE("shellDamage"),
    SHELL_PENETRATION("shellPenetration"),
    SHELL_BURN_CHANCE("shellBurnChance"),
    TORPEDO_RANGE("torpedoRange"),
    TORPEDO_VISIBILITY("torpedoVisibility"),
    TORPEDO_DISTANCE_OF_MAX_DAMAGE("torpedoDistanceOfMaxDamage"),
    TORPEDO_TUBES("torpedoTubes"),
    TORPEDO_LAUNCHER_ROTATION("torpedoLauncherRotation"),
    SECONDARY_DISPERSION("secondaryDispersion"),
    UNDERWATER_MOBILITY("underwaterMobility"),
    BATTERY("battery");

    private final String id;

    FormulaId(String id) {
        this.id = id;
    }

    /** 台账里的公式 ID 字符串。 */
    public String id() {
        return id;
    }
}
