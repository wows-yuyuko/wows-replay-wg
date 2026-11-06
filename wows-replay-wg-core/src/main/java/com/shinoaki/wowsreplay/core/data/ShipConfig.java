package com.shinoaki.wowsreplay.core.data;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.shinoaki.wowsreplay.core.model.Version;
import lombok.extern.slf4j.Slf4j;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 玩家船只装载配置解析（wowsunpack::data::ship_config::ShipConfig）。
 *
 * <p>Vehicle 实体的 {@code shipConfig} 属性是二进制 blob（little-endian，全部 u32）。
 * 布局来自 WG 客户端 {@code ShipConfigFullConverter}（{@code _makeBaseCompactDescription}
 * + {@code EXTRA_DESCRIPTORS[0]}），解析出 ship_params_id / modernization / abilities(消耗品) /
 * exteriors / units 等原始 id，以及 applied_external / supply_state / color_schemes / exp
 * （仅解析不输出，见字段注释）。</p>
 *
 * <p>{@code commander_skills} / {@code commander_skills_id} <b>不是 blob 字段</b>——它们来自
 * 同一 Vehicle EntityCreate 的 {@code crewModifiersCompactParams} 属性（舰长参数），由装配层
 * {@code BattleReportBuilder} 在 {@link #parse} 之后通过 {@link #withCommander} 附加，
 * 保留原始值（skill-type id 数组 / paramsId 原值），不做名称解析。</p>
 *
 * <p>blob 布局（little-endian；{@code element_count} = 总 u32 数 − 3）：</p>
 * <pre>
 *   version(u32) ship_params_id(u32) element_count(u32)
 *   unit_count(u32) units[unit_count]
 *   applied_external(u32)（外部配置 id，EMPTY_EXTERNAL_CONFIG_ID=0；v13.2+ 才有）
 *   modernization（≤15.9）: count + ids
 *   modernization（≥15.10）: slot_count + { selected_id, option_count, option_ids[option_count] } × slot_count
 *   exteriors: count + ids
 *   supply_state(u32)（实测 0/2）
 *   color_schemes: count + (外观物品 id, 配色方案 id) 对
 *   [≥15.10] 1 个 u32（实测恒 0，用途未知）
 *   abilities: count + ids
 *   ensigns: count + ids
 *   ecoboosts: count + ids
 *   naval_flag(u32)
 *   is_owned(u32) exp(u32) last_boarded_crew(u32)
 *   [可选尾部段 tail: 8×u32 = 7 槽 id + count]（仅部分船只，客户端「容忍但不读」，
 *    疑似 battle cards / visual customization；见 {@link #tail}）
 * </pre>
 */
@Slf4j
public record ShipConfig(
    /** GameParams 舰船模板 ID（wowsinfo.ships 索引；同型号船共享，非战斗内 meta id）。 */
    @JsonProperty("ship_params_id") long shipParamsId,
    /** 升级品槽（ModernizationSlots）物品 GameParams id。 */
    @JsonProperty("modernization") List<Long> modernization,
    /** 消耗品槽（AbilitySlots）物品 GameParams id（= vehicle.consumables）。 */
    @JsonProperty("abilities") List<Long> abilities,
    /** 单位/模块槽（UNIT_TYPE_NAMES，固定 14：船体/引擎/火控/武器/飞机等）GameParams id。 */
    @JsonProperty("units") List<Long> units,
    /** 外观槽（ExteriorSlots：信号旗/涂装/皮肤/旗帜等）物品 GameParams id。 */
    @JsonProperty("exteriors") List<Long> exteriors,
    /** 舰旗槽（EnsignSlots）物品 GameParams id。 */
    @JsonProperty("ensigns") List<Long> ensigns,
    /** 经济加成槽（EcoboostSlots）物品 GameParams id。 */
    @JsonProperty("ecoboosts") List<Long> ecoboosts,
    /** 海军旗（NationFlags 索引）。 */
    @JsonProperty("naval_flag") Long navalFlag,
    /** 上次上船的舰长/船员 GameParams id（Commander 参数模板 ID）。 */
    @JsonProperty("last_boarded_crew") Long lastBoardedCrew,
    /** 舰长已学技能（crewModifiersCompactParams.learnedSkills 的 6 舰种 skill-type id 数组，原始值）。
     *  非 shipConfig blob 字段——由装配层在 parse 后经 {@link #withCommander} 附加（同一 EntityCreate）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("commander_skills") CommanderSkills commanderSkills,
    /** 舰长 id（crewModifiersCompactParams.paramsId 原值，u32 不转换，保真）。
     *  非 shipConfig blob 字段——由装配层在 parse 后经 {@link #withCommander} 附加（同一 EntityCreate）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("commander_skills_id") Long commanderSkillsId,
    /** 尾部前向兼容段（8×u32 = 7 个槽位 id + count）。仅部分船只出现（element_count 计入）；
     *  客户端 {@code updateShipConfigFromFullCompactDescription} 读完 base+尾后直接返回、不读此段。
     *  疑似 battle cards / visual customization；无此段时为 null（不输出）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("tail") ShipConfigTail tail,
    /** 外部配置 id（units 之后；EMPTY_EXTERNAL_CONFIG_ID=0）。仅供解析，不输出。 */
    @JsonIgnore Long appliedExternal,
    /** 补给状态（用途未知，通常 0）。仅供解析，不输出。 */
    @JsonIgnore Long supplyState,
    /** 外观槽位配色方案：(外观/涂装物品 GameParams id, 配色方案 id) 映射表。仅供解析，不输出。 */
    @JsonIgnore List<ColorScheme> colorSchemes,
    /** 精英经验/舰船经验值（isOwned 与 last_boarded_crew 之间；漏读此字段）。仅供解析，不输出。 */
    @JsonIgnore Long exp
) {
    /** 外观→配色映射：记录「哪个外观/涂装物品用了哪个配色方案」（第一值为物品 GameParams id，非槽位序号）。 */
    public record ColorScheme(long itemId, long scheme) {}

    /** 尾部前向兼容段：7 个槽位 id（多数为 0，有 battle card / visual customization 时非零）+ 末尾 count。 */
    public record ShipConfigTail(@JsonProperty("slots") List<Long> slots, @JsonProperty("count") Long count) {}

    /** 消耗品（ShipConfig::abilities）。 */
    public List<Long> consumables() { return abilities; }

    /** 附加舰长信息（来自同一 Vehicle EntityCreate 的 crewModifiersCompactParams），返回新实例。
     *  仅在 shipConfig blob 解析成功且船员参数存在时由装配层调用；缺失时保持 null。 */
    public ShipConfig withCommander(CommanderSkills commanderSkills, Long commanderSkillsId) {
        return new ShipConfig(shipParamsId, modernization, abilities, units, exteriors,
            ensigns, ecoboosts, navalFlag, lastBoardedCrew, commanderSkills, commanderSkillsId,
            tail, appliedExternal, supplyState, colorSchemes, exp);
    }

    /**
     * 从二进制 blob 解析；早期版本截断的 blob 在字节耗尽处停止（take_section）。
     */
    public static ShipConfig parse(byte[] blob, Version version) {
        if (blob == null) return null;
        var buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);

        readU32(buf, 0L); // blob version
        long shipParamsId = readU32(buf, 0L);
        long elementCount = readU32(buf, 0L);

        long unitCount = readU32(buf, 0L);
        var units = readIds(buf, unitCount);

        Long appliedExternal = null;
        if (version != null && version.isAtLeast(new Version(13, 2, 0, 0))) {
            appliedExternal = readU32Opt(buf); // 外部配置 id（EMPTY_EXTERNAL_CONFIG_ID=0），v13.2+ 才有
        }

        // 15.10 起 ModernizationSlots 从「扁平 id 列表」改成「按槽位分组」：
        //   slotCount, { [selectedId, optionCount, optionIds...] } × slotCount
        // 15.10 的 UNIT_TYPE_NAMES 也同时从 14 个变成 15 个，故 unknown version 时用 unitCount 兜底判定。
        boolean grouped = usesGroupedSections(version, unitCount);
        var modernization = grouped ? readGroupedModernization(buf) : readSection(buf);
        var exteriors = readSection(buf);
        Long supplyState = readU32Opt(buf);

        var colorSchemes = readColorSchemes(buf);
        // 15.10 在 color_schemes 之后、abilities 之前新增 1 个 u32（100 个实测样本恒为 0，用途未知）。
        if (grouped) readU32Opt(buf);

        var abilities = readSection(buf);
        var ensigns = readSection(buf);
        var ecoboosts = readSection(buf);

        Long navalFlag = readU32Opt(buf);
        Long isOwned = readU32Opt(buf);
        Long exp = readU32Opt(buf);
        Long lastBoardedCrew = readU32Opt(buf);
        if (isOwned == null) lastBoardedCrew = null; // 全格式尾缺失

        // 尾部前向兼容段（正好 8 个 u32）：7 槽 + count（客户端不读，仅部分船只出现）
        ShipConfigTail tail = readTail(buf);

        // element_count 校验（= 总 u32 − 3）；不一致说明布局漂移/截断，仅 WARN。
        warnIfElementCountMismatch(blob, elementCount, shipParamsId);

        // 末尾检测：解析完仍有剩余字节 → 疑似 WG 新增未识别字段/布局变化，打 WARN 提示核对。
        if (buf.remaining() > 0) {
            log.warn("shipConfig blob 解析后仍有 {} 字节未识别（疑似新增字段或布局变化，ship_params_id={}, blob={}B）",
                buf.remaining(), shipParamsId, blob.length);
        }

        return new ShipConfig(shipParamsId, modernization, abilities, units, exteriors,
            ensigns, ecoboosts, navalFlag, lastBoardedCrew, null, null,
            tail, appliedExternal, supplyState, colorSchemes, exp);
    }

    /**
     * 15.10 起是否使用「按槽位分组」的 modernization 段（同时 color_schemes 后多 1 个 u32）。
     *
     * <p>版本未知时用 unit_count 兜底：15.10 的 UNIT_TYPE_NAMES 从 14 增至 15，
     * 两者是同一批格式改动。实测 15.6/15.7 为 14 + 旧布局，15.10（WG/PT 两个 build）为 15 + 新布局。</p>
     */
    private static boolean usesGroupedSections(Version version, long unitCount) {
        if (version != null) return version.isAtLeast(new Version(15, 10, 0, 0));
        return unitCount >= 15;
    }

    /**
     * 15.10 的 ModernizationSlots 段：{@code slotCount} + 每槽 {@code [selectedId][optionCount][optionIds...]}。
     *
     * <p>只输出「已装备」的 selectedId（0 = 该槽空着，如人机整船无升级品），后面的 optionIds
     * 是玩家拥有的可选升级品，战报不需要，跳过。槽位数按剩余字节夹紧，脏 blob 不会无限读。</p>
     */
    private static List<Long> readGroupedModernization(ByteBuffer buf) {
        var selected = new ArrayList<Long>();
        long slotCount = readU32(buf, 0L);
        // 每槽至少 8 字节（selectedId + optionCount）；超出剩余字节的部分直接忽略。
        long maxSlots = Math.min(slotCount, buf.remaining() / 8);
        for (long i = 0; i < maxSlots && buf.remaining() >= 8; i++) {
            long selectedId = readU32(buf, 0L);
            long optionCount = readU32(buf, 0L);
            readIds(buf, optionCount); // 拥有列表，跳过
            if (selectedId != 0) selected.add(selectedId);
        }
        return selected;
    }

    /**
     * 配色方案段：{@code count} + {@code count} 个 (物品 id, 配色方案 id) 对。
     *
     * <p>必须按剩余字节夹紧：旧实现直接用 count 循环，遇到错位 blob（count 被读成 40 亿）时
     * {@code readU32} 在 EOF 返回 0 且不前进，循环永远不结束 → ArrayList 无限增长 → OOM。</p>
     */
    private static List<ColorScheme> readColorSchemes(ByteBuffer buf) {
        long count = readU32(buf, 0L);
        long max = Math.min(count, buf.remaining() / 8);
        var out = new ArrayList<ColorScheme>((int) Math.min(max, 1024));
        for (long i = 0; i < max && buf.remaining() >= 8; i++) {
            out.add(new ColorScheme(readU32(buf, 0L), readU32(buf, 0L)));
        }
        return out;
    }

    /** 尾部前向兼容段：仅当剩余字节正好 8 个 u32 时解析为 7 槽 + count，否则返回 null（交由上层 WARN）。 */
    private static ShipConfigTail readTail(ByteBuffer buf) {
        if (buf.remaining() != 32) return null;
        var slots = new ArrayList<Long>(7);
        for (int i = 0; i < 7; i++) slots.add(readU32(buf, 0L));
        Long count = readU32Opt(buf);
        return new ShipConfigTail(slots, count);
    }

    /** element_count 应等于总 u32 数 − 3；不一致时 WARN（仅诊断，不中断解析）。 */
    private static void warnIfElementCountMismatch(byte[] blob, long elementCount, long shipParamsId) {
        if (blob.length % 4 != 0) return;
        long expected = blob.length / 4 - 3;
        if (elementCount != expected) {
            log.warn("shipConfig element_count 校验失败：header={} 但实际 {} 个 u32（期望 {}，ship_params_id={}, blob={}B）",
                elementCount, blob.length / 4, expected, shipParamsId, blob.length);
        }
    }

    /**
     * 逆向诊断用的完整字节级分解（与 {@link #parse} 同一布局逻辑，额外记录每个 u32 的偏移/数值与
     * 解析剩余字节）。输出给外部逆向项目对照游戏脚本（ship_params_id → XML 配置）还原 blob 结构。
     *
     * <p>返回字段：header/各槽段具名值 + {@code consumed_bytes}/{@code unparsed_size}/
     * {@code unparsed_hex}（当前解析器未识别的尾部字节）+ {@code u32s} 原始 4 字节序列
     * （{@code off}/{@code hex}/{@code val}，逆推布局用）。</p>
     */
    public static Map<String, Object> hexDump(byte[] blob, Version version) {
        var m = new LinkedHashMap<String, Object>();
        if (blob == null) {
            m.put("size", 0);
            return m;
        }
        m.put("size", blob.length);
        m.put("hex", HexFormat.of().formatHex(blob));

        var buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);

        m.put("header_version", readU32(buf, 0L));
        m.put("ship_params_id", readU32(buf, 0L));
        m.put("element_count", readU32(buf, 0L));

        long unitCount = readU32(buf, 0L);
        m.put("unit_count", unitCount);
        m.put("units", readIds(buf, unitCount));

        if (version != null && version.isAtLeast(new Version(13, 2, 0, 0))) {
            m.put("applied_external", readU32(buf, 0L));
        }

        boolean grouped = usesGroupedSections(version, unitCount);
        if (grouped) {
            long slotCount = readU32(buf, 0L);
            m.put("modernization_slot_count", slotCount);
            long maxSlots = Math.min(slotCount, buf.remaining() / 8);
            var slots = new ArrayList<Map<String, Object>>();
            for (long i = 0; i < maxSlots && buf.remaining() >= 8; i++) {
                long selected = readU32(buf, 0L);
                long optionCount = readU32(buf, 0L);
                var e = new LinkedHashMap<String, Object>();
                e.put("selected", selected);
                e.put("options", readIds(buf, optionCount));
                slots.add(e);
            }
            m.put("modernization_slots", slots);
            m.put("modernization", slots.stream().map(x -> x.get("selected"))
                .filter(v -> !Long.valueOf(0L).equals(v)).toList());
        } else {
            m.put("modernization", readSection(buf));
        }
        m.put("exteriors", readSection(buf));
        m.put("supply_state", readU32(buf, 0L));

        long colorSchemeCount = readU32(buf, 0L);
        m.put("color_scheme_count", colorSchemeCount);
        var colorSchemes = new ArrayList<List<Long>>();
        long maxColorSchemes = Math.min(colorSchemeCount, buf.remaining() / 8);
        for (long i = 0; i < maxColorSchemes && buf.remaining() >= 8; i++) {
            colorSchemes.add(List.of(readU32(buf, 0L), readU32(buf, 0L)));
        }
        m.put("color_schemes", colorSchemes);

        // 15.10 新增的 1 个 u32（样本恒 0）
        if (grouped) m.put("post_color_scheme_field", readU32(buf, 0L));

        m.put("abilities", readSection(buf));
        m.put("ensigns", readSection(buf));
        m.put("ecoboosts", readSection(buf));

        m.put("naval_flag", readU32(buf, 0L));
        m.put("is_owned", readU32(buf, 0L));
        m.put("exp", readU32(buf, 0L));
        m.put("last_boarded_crew", readU32(buf, 0L));

        // 尾部前向兼容段（正好 8 个 u32 时结构化输出）
        ShipConfigTail tail = readTail(buf);
        if (tail != null) {
            var t = new LinkedHashMap<String, Object>();
            t.put("slots", tail.slots());
            t.put("count", tail.count());
            m.put("tail", t);
        }

        int consumed = blob.length - buf.remaining();
        m.put("element_count_expected", blob.length % 4 == 0 ? blob.length / 4 - 3 : null);
        m.put("consumed_bytes", consumed);
        m.put("unparsed_size", buf.remaining());
        m.put("unparsed_hex", buf.remaining() > 0
            ? HexFormat.of().formatHex(blob, consumed, blob.length) : "");

        var u32s = new ArrayList<Map<String, Object>>();
        var raw = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        while (raw.remaining() >= 4) {
            int off = raw.position();
            long v = raw.getInt() & 0xFFFFFFFFL;
            var e = new LinkedHashMap<String, Object>();
            e.put("off", off);
            e.put("hex", String.format("%08x", v));
            e.put("val", v);
            u32s.add(e);
        }
        m.put("u32s", u32s);
        return m;
    }

    /** 读 count(u32) + count 个 id(u32)；字节不足时返回已读部分。 */
    private static List<Long> readSection(ByteBuffer buf) {
        if (buf.remaining() < 4) return new ArrayList<>();
        long count = buf.getInt() & 0xFFFFFFFFL;
        return readIds(buf, count);
    }

    private static List<Long> readIds(ByteBuffer buf, long count) {
        var out = new ArrayList<Long>();
        for (long i = 0; i < count; i++) {
            if (buf.remaining() < 4) break;
            out.add(buf.getInt() & 0xFFFFFFFFL);
        }
        return out;
    }

    private static long readU32(ByteBuffer buf, long fallback) {
        return buf.remaining() >= 4 ? (buf.getInt() & 0xFFFFFFFFL) : fallback;
    }

    private static Long readU32Opt(ByteBuffer buf) {
        return buf.remaining() >= 4 ? (buf.getInt() & 0xFFFFFFFFL) : null;
    }
}
