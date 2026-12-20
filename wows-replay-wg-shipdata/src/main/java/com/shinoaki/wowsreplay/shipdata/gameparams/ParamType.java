package com.shinoaki.wowsreplay.shipdata.gameparams;

/**
 * 实体类型（{@code typeinfo.type} → 管线关心的归类；其余归 {@link #OTHER} 并计数审计）。
 */
public enum ParamType {
    SHIP("Ship"),
    UNIT("Unit"),
    GUN("Gun"),
    PROJECTILE("Projectile"),
    AIRCRAFT("Aircraft"),
    ABILITY("Ability"),
    MODERNIZATION("Modernization"),
    CREW("Crew"),
    EXTERIOR("Exterior"),
    OTHER(null);

    private final String typeInfoName;

    ParamType(String typeInfoName) {
        this.typeInfoName = typeInfoName;
    }

    /** 映射的 typeinfo.type 原文（OTHER 为 null）。 */
    public String typeInfoName() {
        return typeInfoName;
    }

    /** 未识别/未归类 → {@link #OTHER}。 */
    public static ParamType fromTypeInfo(String type) {
        if (type == null) return OTHER;
        return switch (type) {
            case "Ship" -> SHIP;
            case "Unit" -> UNIT;
            case "Gun" -> GUN;
            case "Projectile" -> PROJECTILE;
            case "Aircraft" -> AIRCRAFT;
            case "Ability" -> ABILITY;
            case "Modernization" -> MODERNIZATION;
            case "Crew" -> CREW;
            case "Exterior" -> EXTERIOR;
            default -> OTHER;
        };
    }
}
