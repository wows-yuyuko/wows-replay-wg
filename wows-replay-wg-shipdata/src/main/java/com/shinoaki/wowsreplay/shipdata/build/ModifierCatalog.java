package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierMetaTable;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * modifier 目录：name → {@link ModifierMeta}（折叠 op / 恒等值 / 展示字段）。
 *
 * <p>数据来源：客户端 MODIFIER_SETTINGS 快照（build 11791718，wows-toolkit 的
 * modifier_settings_data.rs 转写为 resources/com/shinoaki/wowsreplay/shipdata/build/modifier-settings.json）
 * + 少量显式缺口 / caps 清单（04 文档 §2.2）。分类只认表 + 缺口清单，不按名字猜。</p>
 */
public final class ModifierCatalog {

    /** 快照对应的客户端 build（wows-toolkit modifier_settings_data.rs 头部注释）。 */
    public static final String SETTINGS_BUILD = "11791718";

    private static final String RESOURCE =
            "/com/shinoaki/wowsreplay/shipdata/build/modifier-settings.json";

    /**
     * 客户端 MODIFIER_SETTINGS 缺、但 apply 站点证明是乘法的名字（04 §2.2）。
     * 出处：ModifiersApply.py:44/48/57、FactoryDurability.py:8、FactoryArtillery.py:74、FactoryTorpedoes.py:78 等。
     */
    private static final List<String> MUL_GAPS = List.of(
            "reloadFactor", "uwCoeffMultiplier", "burnChanceFactorHighLevel", "burnChanceGMGSMultiplier",
            "burnChanceMultiplier", "penetrationCoeffHE", "engineForwardForsagePower",
            "engineBackwardForsagePower", "hydrophoneWaveSpeedCoeff", "planeEmptyReturnSpeed");

    /** 客户端 MODIFIER_SETTINGS 缺、但 apply 站点证明是加法的名字（04 §2.2）。 */
    private static final List<String> ADD_GAPS = List.of(
            "yawSpeedBonus", "buffsStartPool", "healthRegenPercent");

    /**
     * 15.10 / 15.11 新增、上面的快照还没有的名字。分类依据是游戏自己的数据：增益实体（PCOM / PXOM）会列出
     * 每个加成的默认值，默认 1.0 = 乘法、0.0 = 加法。快照更新到含这些名字的 build 后，这里自动让位。
     */
    private static final List<String> MUL_15_10 = List.of(
            "GLShieldFactor", "GMShieldFactor", "GSShieldFactor", "allyShieldRegenerationReloadCoeff",
            "auxTorpBoosterReloadCoeff", "missileReloadCoeff", "shieldMaxHpCoeff", "shieldRegenCoeff",
            "shieldRegenerationDelayCoeff", "shieldRegenerationReloadCoeff");
    private static final List<String> ADD_15_10 = List.of("missileBurnChanceBonus");

    /**
     * 开关（默认 False，舰长技能里写 True）：表示「有没有这个提示」，不是数值，不参与折叠，
     * 也不进 modifier-meta；只登记为已知，免得和真正的新加成混在 unknownModifiers 里。
     */
    private static final Set<String> SWITCHES = Set.of(
            "artilleryAlertEnabled", "fireResistanceEnabled", "nearEnemyIntuitionEnabled", "nearRLSEnabled",
            "priorityTargetEnabled", "softCriticalEnabled");

    /** 客户端 ABSOLUTE caps（04 §2.2）：min，默认 9999999.0（m65e88a3f.py:1989）。 */
    private static final Map<String, Double> CAPS = Map.of("GMMaxDistAbsoluteCap", 9_999_999.0);

    /** Java 以乘法读、但 MODIFIER_SETTINGS 和缺口清单都没有的名字（04 §1.3）。 */
    private static final Map<String, Double> JAVA_MUL = Map.of("GMSigmaCount", 1.0);

    private static volatile ModifierCatalog standard;

    private final Map<String, ModifierMeta> metas;

    private ModifierCatalog(Map<String, ModifierMeta> metas) {
        this.metas = Collections.unmodifiableMap(new LinkedHashMap<>(metas));
    }

    /** 标准目录（懒加载资源；线程安全）。 */
    public static ModifierCatalog standard() {
        ModifierCatalog c = standard;
        if (c == null) {
            synchronized (ModifierCatalog.class) {
                c = standard;
                if (c == null) {
                    c = loadStandard();
                    standard = c;
                }
            }
        }
        return c;
    }

    /** 仅供测试 / 特殊用途：直接给一份 name → meta。 */
    public static ModifierCatalog of(Map<String, ModifierMeta> metas) {
        return new ModifierCatalog(metas);
    }

    private static ModifierCatalog loadStandard() {
        byte[] raw;
        try (var in = ModifierCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("missing resource: " + RESOURCE);
            raw = in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("read " + RESOURCE, e);
        }
        JsonNode root = JsonMapper.readTree(raw);
        JsonNode entries = root.get("entries");
        if (entries == null || !entries.isObject()) throw new IllegalStateException("bad settings json");

        Map<String, ModifierMeta> metas = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : entries.properties()) {
            String name = e.getKey();
            JsonNode v = e.getValue();
            double base = v.get("base").asDouble();
            ModifierOp op;
            if (base == 1.0) op = ModifierOp.MUL;
            else if (base == 0.0) op = ModifierOp.ADD;
            else continue; // 5 条展示型 / 非 0 1 的 base_value 不参与折叠分类（04 §2.2）
            String measure = measureWire(v.get("measure").asText());
            Integer digits = v.has("digits") ? v.get("digits").asInt() : null;
            Boolean positive = v.has("positive") ? v.get("positive").asBoolean() : null;
            metas.put(name, new ModifierMeta(op, base, measure, digits, positive, null));
        }

        for (String name : MUL_GAPS) {
            metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.MUL, 1.0));
        }
        for (String name : ADD_GAPS) {
            metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.ADD, 0.0));
        }
        for (String name : MUL_15_10) {
            metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.MUL, 1.0));
        }
        for (String name : ADD_15_10) {
            metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.ADD, 0.0));
        }
        CAPS.forEach((name, base) -> metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.MIN, base)));
        JAVA_MUL.forEach((name, base) -> metas.putIfAbsent(name, ModifierMeta.of(ModifierOp.MUL, base)));

        return new ModifierCatalog(metas);
    }

    /** 客户端 Measure 枚举名 → 05 §5.5 的 measure 词表。 */
    private static String measureWire(String measure) {
        return switch (measure) {
            case "Meter" -> "meter";
            case "Second" -> "second";
            case "Kilometer" -> "kilometer";
            case "KnotsShort" -> "knotsShort";
            case "Percent" -> "percent";
            case "DegreeSecond" -> "degreeSecond";
            case "UnitsSecond" -> "unitsSecond";
            case "ShipIcons" -> "shipIcons";
            case "None" -> "none";
            default -> measure;
        };
    }

    /** 未登记 / 不可分类 → null。 */
    public ModifierMeta meta(String name) {
        return name == null ? null : metas.get(name);
    }

    /** 登记过（可折叠的加成，或纯开关）。开关没有 {@link #meta}。 */
    public boolean known(String name) {
        return name != null && (metas.containsKey(name) || SWITCHES.contains(name));
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(metas.keySet()));
    }

    public int size() {
        return metas.size();
    }

    /** 未登记名字：去重、排序（04 §2.3：不抛错、不静默）。 */
    public List<String> unknown(Collection<String> names) {
        if (names == null) return List.of();
        Set<String> out = new TreeSet<>();
        for (String n : names) {
            if (n != null && !known(n)) out.add(n);
        }
        return List.copyOf(out);
    }

    /**
     * 生成 {@code modifier-meta.json}（05 §5.5）：只收传入的 names（排序、去重），未登记 → 跳过。
     * 调用方（P4）传「选项 modifiers 并集 ∪ 公式读取名」；见 04 §3.2 的覆盖闭合要求。
     */
    public ModifierMetaTable toTable(Collection<String> names) {
        Map<String, ModifierMetaTable.Meta> out = new LinkedHashMap<>();
        if (names != null) {
            for (String n : new TreeSet<>(new LinkedHashSet<>(names))) {
                ModifierMeta m = metas.get(n);
                if (m != null) out.put(n, m.toEmit());
            }
        }
        return new ModifierMetaTable(ModifierMetaTable.SCHEMA, out);
    }

    /** 缺省：只输出「已登记的选项 modifier ∪ 公式读到的名字」；本方法给全量 known 名字（测试/审计用）。 */
    public ModifierMetaTable toTableAll() {
        return toTable(new ArrayList<>(metas.keySet()));
    }
}
