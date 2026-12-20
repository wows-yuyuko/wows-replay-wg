package com.shinoaki.wowsreplay.shipdata.model;

import java.util.Locale;

/** 02 文档 §5 的 IDS key 规则（产物文本字段统一带 {@code @} 前缀）。 */
public final class IdsKeys {

    private IdsKeys() {
    }

    public static String ship(String index) {
        return "@IDS_" + index;
    }

    public static String unit(String name) {
        return "@IDS_" + upper(name);
    }

    public static String modernizationName(String name) {
        return "@IDS_TITLE_" + upper(name);
    }

    public static String modernizationDesc(String name) {
        return "@IDS_DESC_" + upper(name);
    }

    public static String consumableName(String name) {
        return "@IDS_DOCK_CONSUME_TITLE_" + upper(name);
    }

    public static String consumableDesc(String name) {
        return "@IDS_DOCK_CONSUME_DESCRIPTION_" + upper(name);
    }

    public static String skillName(String name) {
        return "@IDS_SKILL_" + upperSnake(name);
    }

    /** 旧版（&lt;0.10）技能键拼写（前端 fallback）。 */
    public static String skillNameAlt(String name) {
        return "@IDS_SKILL_" + upper(name);
    }

    public static String skillDesc(String name) {
        return "@IDS_SKILL_DESC_" + upperSnake(name);
    }

    public static String skillDescAlt(String name) {
        return "@IDS_SKILL_DESC_" + upper(name);
    }

    public static String commander(String person) {
        return "@IDS_" + upper(person);
    }

    public static String talent(String key) {
        return "@IDS_TALENT_" + upper(key);
    }

    public static String exteriorName(String name) {
        return "@IDS_" + upper(name);
    }

    public static String exteriorDesc(String name) {
        return "@IDS_" + upper(name) + "_DESCRIPTION";
    }

    /** CamelCase → UPPER_SNAKE：HeFireProbability → HE_FIRE_PROBABILITY（对齐 convert_case UpperSnake 的常见情形）。 */
    public static String upperSnake(String name) {
        var sb = new StringBuilder(name.length() + 8);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '-' || c == ' ') {
                appendUnderscore(sb);
                continue;
            }
            if (Character.isUpperCase(c) && i > 0) {
                char p = name.charAt(i - 1);
                if (p != '_' && p != '-' && p != ' ') {
                    boolean prevLowerOrDigit = Character.isLowerCase(p) || Character.isDigit(p);
                    boolean nextLower = i + 1 < name.length() && Character.isLowerCase(name.charAt(i + 1));
                    if (prevLowerOrDigit || nextLower) appendUnderscore(sb);
                }
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    private static void appendUnderscore(StringBuilder sb) {
        if (!sb.isEmpty() && sb.charAt(sb.length() - 1) != '_') sb.append('_');
    }

    private static String upper(String s) {
        return s.toUpperCase(Locale.ROOT);
    }
}
