package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.emit.SkillGridTable;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 舰长技能网格（05 §5.4 / 04 §3.4）：现代（≥0.10）各舰种 4 行网格布局的内置常量表。
 *
 * <p>布局不来自 GameParams：数据由 wows-toolkit 的 {@code scripts/skill_grids.json} 原样转存
 * （MIT，见同目录 {@code skill-grids.LICENSE.txt}；上游 commit {@code d01fe23f}，2026-12-18），
 * 全量 5 个 minBuild 版本（10.0.0 → 15.2.0，min_build 3343484 → 12116141）都在
 * {@code build/skill-grids.json} 里。15.10（build 13533378）命中最新 15.2.0 布局。</p>
 *
 * <p>输出按 05 §5.4：{@code SkillGridTable.grids} 的 key 是 {@code Ship.species()} 的字符串
 * （AirCarrier / Auxiliary / Battleship / Cruiser / Destroyer / Submarine，与源 JSON 的
 * AIRCARRIER … SUBMARINE 一一对应，顺序固定）。{@code rows} 按 tier 0..3 分行、行内按 column 升序；
 * 当前布局铺满每个格位（非潜艇 4 行 × 6 列，潜艇 4 行 × 5 列）。若某格位缺失则从行里省略（不填 null
 * 占位，前端按 {@code Cell.column} 定位），行号仍 = tier。</p>
 *
 * <p>源 JSON 的 group 是大写（ATTACK / DEFENCE / SUPPORT / ACUMEN），加载时按 05 §5.4 的枚举词表
 * 归一为 {@code Attack / Defence / Support / Acumen}（wows-toolkit 的 {@code SkillGroup} 同义）。</p>
 *
 * <p>与 modifier 折叠无关（04 §3.4）：这张表只给格位；技能名 / 点数 / 描述 / 修饰符在 equipment.json。</p>
 */
public final class SkillGrid {

    /** classpath 资源：wows-toolkit skill_grids.json 原样转存（5 个 minBuild 版本）。 */
    public static final String RESOURCE =
            "/com/shinoaki/wowsreplay/shipdata/build/skill-grids.json";

    /** 六舰种（= {@code Ship.species()} 字符串）及输出顺序。 */
    public static final List<String> SPECIES = List.of(
            "AirCarrier", "Auxiliary", "Battleship", "Cruiser", "Destroyer", "Submarine");

    private static final Map<String, String> SOURCE_KEY_BY_SPECIES = sourceKeys();

    /** 05 §5.4 的 group 词表（源 JSON 为大写）。 */
    private static final Map<String, String> GROUP_BY_SOURCE = Map.of(
            "ATTACK", "Attack",
            "DEFENCE", "Defence",
            "SUPPORT", "Support",
            "ACUMEN", "Acumen");

    private static volatile List<Layout> layouts;
    private static volatile Map<String, Map<String, Integer>> tiersBySpecies;

    private SkillGrid() {
    }

    /**
     * 一个 minBuild 阈值对应的现代技能网格布局（源 JSON 的一项）。
     *
     * @param version  源 JSON 的 version（如 15.2.0；注意 build 才有阈值顺序）
     * @param minBuild 源 JSON 的 min_build（该布局从该 build 起生效）
     * @param table    输出契约 {@link SkillGridTable}（6 个 species）
     */
    public record Layout(String version, long minBuild, SkillGridTable table) {
    }

    /** 全量 5 个布局，按 minBuild 升序（只读；缓存）。 */
    public static List<Layout> layouts() {
        List<Layout> loaded = layouts;
        if (loaded == null) {
            synchronized (SkillGrid.class) {
                loaded = layouts;
                if (loaded == null) {
                    loaded = loadLayouts();
                    layouts = loaded;
                }
            }
        }
        return loaded;
    }

    /** 最新布局（15.2.0 / min_build 12116141）；15.10 即用它。 */
    public static Layout latest() {
        return layouts().getLast();
    }

    /** 最新布局的 {@code skill-grid.json} 表（05 §5.4）：15.10 的默认入口。 */
    public static SkillGridTable table() {
        return latest().table();
    }

    /** 命中 build 的布局：最大的 {@code minBuild <= build}；早于最旧布局或未知 → null。 */
    public static Layout layoutFor(long build) {
        Layout chosen = null;
        for (Layout layout : layouts()) {
            if (layout.minBuild() <= build) chosen = layout;
            else break;
        }
        return chosen;
    }

    /**
     * 按 build 选布局（与 15.10 同规则：最大 minBuild ≤ build）。没有适用布局 → schema 1 的空表
     * （{@code grids} 为空；旧版 <0.10 的 GameParams 自带 tier/column，P3 不处理）。
     */
    public static SkillGridTable table(long build) {
        Layout layout = layoutFor(build);
        return layout == null ? new SkillGridTable(SkillGridTable.SCHEMA, Map.of()) : layout.table();
    }

    /**
     * 最新布局的 species → (skill key → tier 0..3)。
     *
     * <p>为什么不是全局 skill → tier：同一个技能可出现在多个舰种网格且行号可以不同
     * （15.2.0：82 个 key 中 26 个跨舰种、10 个 tier 冲突，如 GmTurn 在 Cruiser 是 0 行、Battleship 是 1 行）。
     * 所以按 species 分开给；P4 填 {@code EquipmentTable.Skill.tier} 时应按这份表（语义见 04 §4.2 待定）。</p>
     */
    public static Map<String, Map<String, Integer>> skillTierBySpecies() {
        var cached = tiersBySpecies;
        if (cached == null) {
            synchronized (SkillGrid.class) {
                cached = tiersBySpecies;
                if (cached == null) {
                    var out = new LinkedHashMap<String, Map<String, Integer>>();
                    for (var e : table().grids().entrySet()) {
                        var bySkill = new TreeMap<String, Integer>();
                        for (var row : e.getValue().rows()) {
                            for (var cell : row) bySkill.putIfAbsent(cell.key(), cell.tier());
                        }
                        out.put(e.getKey(), Collections.unmodifiableMap(bySkill));
                    }
                    cached = Collections.unmodifiableMap(out);
                    tiersBySpecies = cached;
                }
            }
        }
        return cached;
    }

    /** 某舰种的 skill → tier（最新布局，按 key 排序）；未知 / null species → 空 map。 */
    public static Map<String, Integer> skillTierBySpecies(String species) {
        if (species == null) return Map.of();
        Map<String, Integer> bySkill = skillTierBySpecies().get(species);
        return bySkill == null ? Map.of() : bySkill;
    }

    /** 某舰种网格里某技能的行号（0..3）；无此技能 / 未知舰种 → null。 */
    public static Integer tierOf(String species, String skillKey) {
        if (skillKey == null) return null;
        return skillTierBySpecies(species).get(skillKey);
    }

    // ── 加载 ────────────────────────────────────────────────────────────────

    private static List<Layout> loadLayouts() {
        JsonNode root;
        try (var in = SkillGrid.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("missing resource: " + RESOURCE);
            root = JsonMapper.readTree(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("read " + RESOURCE, e);
        }
        if (root == null || !root.isArray() || root.size() == 0) {
            throw new IllegalStateException(RESOURCE + ": expected a non-empty array");
        }
        var out = new ArrayList<Layout>(root.size());
        for (JsonNode entry : root) {
            String version = requiredText(entry, "version", RESOURCE);
            JsonNode minBuildNode = entry.get("min_build");
            if (minBuildNode == null || !minBuildNode.isIntegralNumber()) {
                throw new IllegalStateException(RESOURCE + ": bad min_build for " + version);
            }
            long minBuild = minBuildNode.asLong();
            JsonNode grid = entry.get("grid");
            if (grid == null || !grid.isObject()) {
                throw new IllegalStateException(RESOURCE + ": missing grid for " + version);
            }
            for (var p : grid.properties()) {
                if (!SOURCE_KEY_BY_SPECIES.containsValue(p.getKey())) {
                    throw new IllegalStateException(RESOURCE + ": unknown species key '" + p.getKey() + "' in " + version);
                }
            }
            var grids = new LinkedHashMap<String, SkillGridTable.Grid>();
            for (String species : SPECIES) {
                JsonNode cells = grid.get(SOURCE_KEY_BY_SPECIES.get(species));
                if (cells == null) continue;
                if (!cells.isArray()) {
                    throw new IllegalStateException(RESOURCE + ": " + species + " grid is not an array in " + version);
                }
                grids.put(species, toGrid(species, version, cells));
            }
            var table = new SkillGridTable(SkillGridTable.SCHEMA, Collections.unmodifiableMap(grids));
            out.add(new Layout(version, minBuild, table));
        }
        out.sort(Comparator.comparingLong(Layout::minBuild));
        for (int i = 1; i < out.size(); i++) {
            if (out.get(i - 1).minBuild() == out.get(i).minBuild()) {
                throw new IllegalStateException(RESOURCE + ": duplicate min_build " + out.get(i).minBuild());
            }
        }
        return List.copyOf(out);
    }

    private static SkillGridTable.Grid toGrid(String species, String version, JsonNode cellsNode) {
        var cells = new ArrayList<RawCell>(cellsNode.size());
        for (JsonNode c : cellsNode) {
            String where = version + " " + species;
            String key = requiredText(c, "skill", where);
            int tier = requiredInt(c, "tier", where);
            int column = requiredInt(c, "column", where);
            if (tier < 0 || column < 1) {
                throw new IllegalStateException(RESOURCE + ": " + where + " bad position tier=" + tier + " column=" + column);
            }
            String rawGroup = requiredText(c, "group", where);
            String group = GROUP_BY_SOURCE.get(rawGroup.trim().toUpperCase(Locale.ROOT));
            if (group == null) {
                throw new IllegalStateException(RESOURCE + ": " + where + " unknown group '" + rawGroup + "'");
            }
            cells.add(new RawCell(tier, column, key, group));
        }
        cells.sort(Comparator.comparingInt(RawCell::tier).thenComparingInt(RawCell::column));
        for (int i = 1; i < cells.size(); i++) {
            RawCell a = cells.get(i - 1), b = cells.get(i);
            if (a.tier() == b.tier() && a.column() == b.column()) {
                throw new IllegalStateException(RESOURCE + ": " + version + " " + species
                        + " duplicate cell tier=" + a.tier() + " column=" + a.column());
            }
        }
        int rowCount = cells.isEmpty() ? 0 : cells.getLast().tier() + 1;
        var rows = new ArrayList<List<SkillGridTable.Cell>>(rowCount);
        int i = 0;
        for (int tier = 0; tier < rowCount; tier++) {
            var row = new ArrayList<SkillGridTable.Cell>();
            while (i < cells.size() && cells.get(i).tier() == tier) {
                RawCell c = cells.get(i++);
                row.add(new SkillGridTable.Cell(c.key(), c.tier(), c.column(), c.group()));
            }
            rows.add(List.copyOf(row));
        }
        return new SkillGridTable.Grid(List.copyOf(rows));
    }

    private static String requiredText(JsonNode node, String field, String where) {
        JsonNode v = node.get(field);
        if (v == null || !v.isString() || v.stringValue().isBlank()) {
            throw new IllegalStateException(RESOURCE + ": " + where + " missing string field '" + field + "'");
        }
        return v.stringValue();
    }

    private static int requiredInt(JsonNode node, String field, String where) {
        JsonNode v = node.get(field);
        if (v == null || !v.isIntegralNumber()) {
            throw new IllegalStateException(RESOURCE + ": " + where + " missing integer field '" + field + "'");
        }
        return v.asInt();
    }

    private static Map<String, String> sourceKeys() {
        var out = new LinkedHashMap<String, String>();
        for (String species : SPECIES) out.put(species, species.toUpperCase(Locale.ROOT));
        return Collections.unmodifiableMap(out);
    }

    /** 加载期中间体：一个源 cell。 */
    private record RawCell(int tier, int column, String key, String group) {
    }
}
