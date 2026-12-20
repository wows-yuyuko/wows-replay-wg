package com.shinoaki.wowsreplay.shipdata.ttx;

/**
 * 碰撞材质名表与装甲类型分类（移植 wows-toolkit {@code ttx/armor_materials.rs}，源自客户端
 * {@code py_collisionMaterialName} 表与 {@code ArmorConstants.getArmorType}）。
 * 由脚本从参考实现原文生成，勿手改；更新参考实现时重跑生成。
 */
public final class ArmorMaterials {

    private ArmorMaterials() {
    }

    private static final String UNKNOWN_MATERIAL_NAME = "unknown";

    /** 材质 ID（0..254）→ 碰撞材质名。 */
    private static final String[] COLLISION_MATERIAL_NAMES = {
            "common", "zero", "Dual_SSC_Bow_Side", "Dual_SSC_St_Side", "Dual_Cas_OCit_Belt", "Dual_OCit_St_Trans", "Dual_OCit_Bow_Trans", "Dual_Cit_Bow_Side",
            "Dual_Cit_Bow_Belt", "Dual_Cit_Bow_ArtSide", "Dual_Cit_St_Side", "Dual_Cit_St_Belt", "Bottom", "Dual_Cit_St_ArtSide", "Dual_Cas_Bow_Belt", "Dual_Cas_St_Belt",
            "Dual_Cas_SSC_Belt", "Dual_SSC_Bow_ConstrSide", "Dual_SSC_St_ConstrSide", "Cas_Inclin", "SSC_Inclin", "Dual_Cas_SSC_Inclin", "Dual_Cas_Bow_Inclin", "Dual_Cas_St_Inclin",
            "Dual_SSC_Bow_Inclin", "Dual_SSC_St_Inclin", "Dual_Cit_Bow_Bulge", "Dual_Cit_St_Bulge", "Dual_Cas_SS_Belt", "Dual_Cit_Cas_ArtDeck", "Dual_Cit_Cas_ArtSide", "Dual_OCit_OCit_Side",
            "TurretSide", "TurretTop", "TurretFront", "TurretAft", "FunnelSide", "ArtBottom", "ArtSide", "ArtTop",
            "AuTurretAft", "AuTurretBarbette", "AuTurretDown", "AuTurretFwd", "AuTurretSide", "AuTurretTop", "Bow_Belt", "Bow_Bottom",
            "Bow_ConstrSide", "Bow_Deck", "Bow_Inclin", "Bow_Trans", "BridgeBottom", "BridgeSide", "BridgeTop", "Cas_AftTrans",
            "Cas_Belt", "Cas_Deck", "Cas_FwdTrans", "Cit_AftTrans", "Cit_Barbette", "Cit_Belt", "Cit_Bottom", "Cit_Bulge",
            "Cit_Deck", "Cit_FwdTrans", "Cit_Inclin", "Cit_Side", "Dual_Cit_Cas_Bulge", "ConstrSide", "Dual_Cit_Cas_Belt", "Bow_Fdck",
            "St_Fdck", "KdpBottom", "KdpSide", "KdpTop", "OCit_AftTrans", "OCit_Belt", "OCit_Deck", "OCit_FwdTrans",
            "RudderAft", "RudderFwd", "RudderSide", "RudderTop", "SSC_AftTrans", "SSCasemate", "SSC_ConstrSide", "SSC_Deck",
            "SSC_FwdTrans", "SS_Side", "SS_Top", "St_Belt", "St_Bottom", "St_ConstrSide", "St_Deck", "St_Inclin",
            "St_Trans", "TurretBarbette", "TurretBarbette2", "TurretDown", "TurretFwd", "Bulge", "Trans", "Deck",
            "Belt", "Dual_Cit_SSC_Bulge", "Inclin", "SS_BridgeTop", "SS_BridgeSide", "SS_BridgeBottom", "Cas_Bottom", "SideCit",
            "DeckCit", "TransCit", "InclinCit", "SideCas", "DeckCas", "TransCas", "InclinCas", "SideSSC",
            "DeckSSC", "TransSSC", "InclinSSC", "SideBow", "DeckBow", "TransBow", "InclinBow", "SideStern",
            "DeckStern", "TransStern", "InclinStern", "SideSS", "DeckSS", "TransSS", "Tur1GkBar", "Tur2GkBar",
            "Tur3GkBar", "Tur4GkBar", "Tur5GkBar", "Tur6GkBar", "Tur7GkBar", "Tur8GkBar", "Tur9GkBar", "Tur10GkBar",
            "Tur11GkBar", "Tur12GkBar", "Tur13GkBar", "Tur14GkBar", "Tur15GkBar", "Tur16GkBar", "Tur17GkBar", "Tur18GkBar",
            "Tur19GkBar", "Tur20GkBar", "Dual_Cas_Bow_Trans", "Dual_Cas_Bow_Deck", "Dual_Cas_St_Trans", "Dual_Cas_St_Deck", "Dual_Cas_SSC_Deck", "Dual_Cas_SSC_Trans",
            "Dual_Cas_SS_Deck", "Dual_Cas_SS_Trans", "Dual_SSC_Bow_Trans", "Dual_SSC_Bow_Deck", "Dual_SSC_St_Trans", "Dual_SSC_St_Deck", "Dual_SSC_SS_Deck", "Dual_SSC_SS_Trans",
            "Dual_Bow_SS_Deck", "Dual_Bow_SS_Trans", "Dual_St_SS_Deck", "Dual_St_SS_Trans", "Dual_Cit_Bow_Bottom", "Dual_Cit_St_Bottom", "Tur1GkDown", "Tur2GkDown",
            "Tur3GkDown", "Tur4GkDown", "Tur5GkDown", "Tur6GkDown", "Tur7GkDown", "Tur8GkDown", "Tur9GkDown", "Tur10GkDown",
            "Tur11GkDown", "Tur12GkDown", "Tur13GkDown", "Tur14GkDown", "Tur15GkDown", "Tur16GkDown", "Tur17GkDown", "Tur18GkDown",
            "Tur19GkDown", "Tur20GkDown", "Dual_Cit_Cit_Deck", "Dual_Cit_Cit_Inclin", "Dual_Cit_Cit_Trans", "Dual_Cit_Cit_Side", "Dual_Cas_Cas_Belt", "Dual_Cas_Cas_Deck",
            "Dual_SSC_SSC_ConstrSide", "Dual_SSC_SSC_Deck", "Dual_Bow_Bow_Deck", "Dual_Bow_Bow_ConstrSide", "Dual_St_St_Deck", "Dual_St_St_ConstrSide", "Dual_SS_SS_Top", "Dual_SS_SS_Side",
            "Dual_Cit_Bow_ArtDeck", "Dual_Cit_St_ArtDeck", "Dual_Cas_Bow_Side", "Dual_Cas_St_Side", "Dual_Cit_Cas_Side", "Dual_Cit_SSC_Side", "Tur1GkTop", "Tur2GkTop",
            "Tur3GkTop", "Tur4GkTop", "Tur5GkTop", "Tur6GkTop", "Tur7GkTop", "Tur8GkTop", "Tur9GkTop", "Tur10GkTop",
            "Tur11GkTop", "Tur12GkTop", "Tur13GkTop", "Tur14GkTop", "Tur15GkTop", "Tur16GkTop", "Tur17GkTop", "Tur18GkTop",
            "Tur19GkTop", "Tur20GkTop", "Cas_Hang", "Cas_Fdck", "SSC_Fdck", "SSC_Hang", "SS_SGBarbette", "SS_SGDown",
            "SGBarbetteSS", "SGDownSS", "Dual_Cit_Cas_Deck", "Dual_Cit_Cas_Inclin", "Dual_Cit_Cas_Trans", "Dual_Cit_SSC_Deck", "Dual_Cit_SSC_Inclin", "Dual_Cit_SSC_Trans",
            "Dual_Cit_Bow_Trans", "Dual_Cit_Bow_Inclin", "Dual_Cit_Bow_Deck", "Dual_Cit_St_Trans", "Dual_Cit_St_Inclin", "Dual_Cit_St_Deck", "Dual_Cit_SS_Deck",
    };

    /** 各装甲类型的前缀组（顺序对应 ArmorConstants.armorTypes）；空组为 Dual/潜艇伪类型。 */
    private static final String[][] ARMOR_TYPE_PREFIXES = {
            {
                    "AuTurret", "Turret", "Tur", "SGBarbetteSS", "SGDownSS", "SS_SGBarbette",
                    "SS_SGDown",
            },
            {
                    "Cit", "SideCit", "DeckCit", "TransCit", "InclinCit",
            },
            {},
            {},
            {
                    "Cas", "SideCas", "DeckCas", "TransCas", "InclinCas",
            },
            {
                    "SSC", "SideSSC", "DeckSSC", "TransSSC", "InclinSSC",
            },
            {
                    "SS", "SideSS", "DeckSS", "TransSS", "InclinSS",
            },
            {
                    "Bulge", "Belt", "Bottom", "OCit",
            },
            {},
            {
                    "Bow", "SideBow", "DeckBow", "TransBow", "InclinBow", "St",
                    "SideStern", "DeckStern", "TransStern", "InclinStern",
            },
            {},
    };

    public static String collisionMaterialName(int id) {
        if (id >= 0 && id < COLLISION_MATERIAL_NAMES.length) return COLLISION_MATERIAL_NAMES[id];
        return UNKNOWN_MATERIAL_NAME;
    }

    /**
     * 该材质名是否归入某个装甲类型（{@code ArmorConstants.getArmorType} 的布尔化简）。
     * 非 Dual 名按前缀 startswith；Dual_* 名取第 2/3 个 _ 分段与前缀全等。
     */
    public static boolean armorTypeClassifies(String name) {
        if (name == null) return false;
        boolean isDual = name.startsWith("Dual");
        String[] dualTokens = new String[0];
        if (isDual) {
            String[] parts = name.split("_");
            int from = 1;
            int to = Math.min(parts.length, from + 2);
            if (to > from) dualTokens = java.util.Arrays.copyOfRange(parts, from, to);
        }
        for (String[] prefixes : ARMOR_TYPE_PREFIXES) {
            for (String prefix : prefixes) {
                if (name.startsWith(prefix)) return true;
                if (isDual) {
                    for (String t : dualTokens) {
                        if (t.equals(prefix)) return true;
                    }
                }
            }
        }
        return false;
    }
}
