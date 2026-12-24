package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedUnit;
import com.shinoaki.wowsreplay.shipdata.emit.CommandersTable;
import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.Manifest;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.emit.SkillGridTable;
import com.shinoaki.wowsreplay.shipdata.emit.TechTreeTable;
import com.shinoaki.wowsreplay.shipdata.emit.View;
import com.shinoaki.wowsreplay.shipdata.ttx.TtxStat;
import com.shinoaki.wowsreplay.shipdata.view.ViewFormat;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 产物契约自检（05 文档 §7；P4）：在写 manifest 之前跑，失败 → {@code Kind.COMPILE}。
 *
 * <p>检查内存中的 {@link ShipVo} / {@link MetaBundle} / {@link Manifest}：{@code @} 文本规则、
 * view 合规、枚举闭合、数值有限、引用完整、计数一致。</p>
 */
public final class ContractCheck {

    private ContractCheck() {
    }

    /** 契约自检失败。 */
    public static final class Violation extends Exception {
        public Violation(String message) {
            super(message);
        }
    }

    private static void fail(String message) throws Violation {
        throw new Violation(message);
    }

    private static void require(boolean condition, String message) throws Violation {
        if (!condition) fail(message);
    }

    /** 文本字段：原始 IDS key（非空字符串，不带 {@code @} 前缀）。 */
    private static void text(Object value, String path) throws Violation {
        require(value instanceof String s && !s.isBlank(), path + " 必须是非空文本: " + value);
        if (value instanceof String s) {
            require(!s.startsWith("@"), path + " 文本字段是原始 IDS key，不带 @ 前缀: " + s);
        }
    }

    /** 非文本字段：不得以 @ 开头。 */
    private static void plain(Object value, String path) throws Violation {
        if (value instanceof String s) require(!s.startsWith("@"), path + " 不得以 @ 开头: " + s);
    }

    private static boolean finite(Number n) {
        if (n == null) return false;
        double d = n.doubleValue();
        return !Double.isNaN(d) && !Double.isInfinite(d);
    }

    /**
     * @param ships 打算写出的 ShipVo（全量 = 所有船，局部 = 选中船）
     * @param meta  meta 表
     * @param manifest 候选 manifest
     * @param partial 是否局部产物
     */
    public static void check(List<ShipVo> ships, MetaBundle meta, Manifest manifest, boolean partial)
            throws Violation {
        require(manifest != null && manifest.schema() == Manifest.SCHEMA, "manifest.schema 必须是 1");
        require(manifest.counts() != null, "manifest.counts 缺失");
        require(manifest.counts().shipFiles() == ships.size(),
                "counts.shipFiles=" + manifest.counts().shipFiles() + " 与 ShipVo 数 " + ships.size() + " 不一致");
        require(manifest.warnings() == null || manifest.warnings().size() <= 50, "manifest.warnings 最多 50 条");

        for (ShipVo vo : ships) checkShip(vo);

        checkMeta(meta, ships, manifest, partial);
    }

    /** 单船 VO 的契约自检（@ 文本规则 / view 合规 / 枚举闭合 / 数值有限）。 */
    public static void checkShip(ShipVo vo) throws Violation {
        Set<String> ttx = new HashSet<>();
        for (TtxStat t : TtxStat.values()) ttx.add(t.name());
        Set<String> derived = new HashSet<>();
        for (DerivedStat d : DerivedStat.values()) derived.add(d.name());
        Set<String> units = new HashSet<>();
        for (DerivedUnit u : DerivedUnit.values()) units.add(u.wire());
        Set<String> formats = new HashSet<>();
        for (ViewFormat f : ViewFormat.values()) formats.add(f.wire());

        require(vo.schema() == ShipVo.SCHEMA, "ship " + vo.id() + ": schema != 1");
        text(vo.name(), "ship " + vo.id() + ".name");
        plain(vo.index(), "ship " + vo.id() + ".index");
        plain(vo.species(), "ship " + vo.id() + ".species");
        plain(vo.nation(), "ship " + vo.id() + ".nation");
        plain(vo.group(), "ship " + vo.id() + ".group");
        if (vo.nextShips() != null) {
            for (var n : vo.nextShips()) {
                text(n.name(), "ship " + vo.id() + ".nextShips.name");
                plain(n.index(), "ship " + vo.id() + ".nextShips.index");
            }
        }
        if (vo.modules() != null && vo.modules().slots() != null) {
            for (var slot : vo.modules().slots()) {
                plain(slot.slot(), "ship " + vo.id() + ".modules.slot");
                for (var o : slot.options()) {
                    plain(o.key(), "ship " + vo.id() + ".modules.option.key");
                    text(o.name(), "ship " + vo.id() + ".modules.option.name");
                }
            }
        }
        checkStats(vo, ttx, derived, units);
        checkView(vo, formats);
        checkDetails(vo);
    }

    /**
     * P5 收尾新字段（{@code aircraft} / {@code specialAbilities} / {@code prioritySector}）：
     * 数值有限、新数据里的字符串不得带 {@code @}（这些是 param 名 / 枚举 / key，不是文本），
     * 结构非空。
     */
    private static void checkDetails(ShipVo vo) throws Violation {
        String base = "ship " + vo.id();
        ShipVo.Aircraft a = vo.aircraft();
        if (a != null) {
            checkDetailTree(JsonMapper.toTree(a), base + ".aircraft");
            require(a.squadrons() != null && a.airStrikes() != null,
                    base + ".aircraft: squadrons/airStrikes 不能为 null");
            for (var sq : a.squadrons()) {
                require(sq.slot() != null && !sq.slot().isEmpty(), base + ".aircraft.squadron.slot 空");
                require(sq.upgrade() != null && !sq.upgrade().isEmpty(), base + ".aircraft.squadron.upgrade 空");
                for (var pl : sq.planes()) {
                    require(pl.name() != null && !pl.name().isEmpty(), base + ".aircraft.plane.name 空");
                }
            }
            for (var st : a.airStrikes()) {
                require(st.planes() != null && st.aircraft() != null, base + ".aircraft.airStrike 列表 null");
                require(st.planes().size() == st.aircraft().size(),
                        base + ".aircraft.airStrike: planes 与 aircraft 数量不一致");
            }
        }
        ShipVo.SpecialAbilities sa = vo.specialAbilities();
        if (sa != null) {
            checkDetailTree(JsonMapper.toTree(sa), base + ".specialAbilities");
            require(sa.combatInstructions() != null || sa.alternativeFireMode() != null,
                    base + ".specialAbilities 全空");
            if (sa.combatInstructions() != null) {
                var ci = sa.combatInstructions();
                require(ci.name() != null && !ci.name().isEmpty(), base + ".combatInstructions.name 空");
                require(ci.titleKey() != null && ci.titleKey().startsWith("IDS_DOCK_RAGE_MODE_TITLE_"),
                        base + ".combatInstructions.titleKey 未按 IDS_DOCK_RAGE_MODE_TITLE_ 规则: " + ci.titleKey());
            }
            if (sa.alternativeFireMode() != null) {
                var alt = sa.alternativeFireMode();
                require(alt.shotsCount() != null && alt.shotsCount() > 0, base + ".alternativeFireMode.shotsCount 非法");
                require(alt.component() != null && !alt.component().isEmpty(),
                        base + ".alternativeFireMode.component 空");
            }
        }
        ShipVo.PrioritySector ps = vo.prioritySector();
        if (ps != null) {
            checkDetailTree(JsonMapper.toTree(ps), base + ".prioritySector");
            require(ps.instantDamage() != null && ps.strength() != null && ps.duration() != null,
                    base + ".prioritySector 缺 instantDamage/strength/duration");
            require(ps.instantDamage() >= 0.0, base + ".prioritySector.instantDamage 不能为负: " + ps.instantDamage());
            require(ps.duration() >= 0.0, base + ".prioritySector.duration 不能为负: " + ps.duration());
        }
    }

    private static void checkDetailTree(JsonNode node, String path) throws Violation {
        if (node == null || node.isNull()) return;
        if (node.isNumber()) {
            require(finite(node.asDouble()), path + " 数值非有限: " + node);
        } else if (node.isString()) {
            require(!node.asText().startsWith("@"), path + " 新数据字段不得以 @ 开头: " + node.asText());
        } else if (node.isObject()) {
            for (var e : node.properties()) checkDetailTree(e.getValue(), path + "." + e.getKey());
        } else if (node.isArray()) {
            int i = 0;
            for (JsonNode child : node) checkDetailTree(child, path + "[" + i++ + "]");
        }
    }

    private static void checkStats(ShipVo vo, Set<String> ttx, Set<String> derived, Set<String> units)
            throws Violation {
        if (vo.stats() == null || vo.stats().stock() == null) return;
        var stock = vo.stats().stock();
        if (stock.rows() != null) {
            Set<String> seen = new HashSet<>();
            for (var r : stock.rows()) {
                require(ttx.contains(r.stat()), "ship " + vo.id() + " rows.stat 不在 TtxStat: " + r.stat());
                require(finite(r.value()), "ship " + vo.id() + " rows.value 非有限: " + r.value());
                require(seen.add(r.stat() + "|" + r.qualifier()),
                        "ship " + vo.id() + " rows 重复: " + r.stat() + "/" + r.qualifier());
            }
        }
        if (stock.derived() != null) {
            Set<String> seen = new HashSet<>();
            for (var r : stock.derived()) {
                require(derived.contains(r.stat()), "ship " + vo.id() + " derived.stat 不在 DerivedStat: " + r.stat());
                require(r.unit() != null && units.contains(r.unit()),
                        "ship " + vo.id() + " derived.unit 非法: " + r.unit());
                require(finite(r.value()), "ship " + vo.id() + " derived.value 非有限: " + r.value());
                require(seen.add(r.stat() + "|" + r.qualifier() + "|" + r.unit() + "|" + r.consumable()),
                        "ship " + vo.id() + " derived 重复: " + r.stat());
            }
        }
    }

    private static void checkView(ShipVo vo, Set<String> formats) throws Violation {
        View view = vo.view();
        if (view == null) return;
        if (view.sections() == null) return;
        Set<String> sectionKeys = new HashSet<>();
        for (var s : view.sections()) {
            require(s.key() != null && !s.key().isEmpty(), "ship " + vo.id() + " view.section.key 空");
            require(sectionKeys.add(s.key()), "ship " + vo.id() + " view.section.key 重复: " + s.key());
            plain(s.key(), "ship " + vo.id() + " view.section.key");
            Set<String> blockKeys = new HashSet<>();
            if (s.blocks() == null) continue;
            for (var b : s.blocks()) {
                require(b.key() != null && blockKeys.add(b.key()),
                        "ship " + vo.id() + " view.block.key 重复: " + b.key());
                require(b.titleKey() != null && !b.titleKey().isEmpty(), "ship " + vo.id() + " view.block.titleKey 空");
                plain(b.titleKey(), "ship " + vo.id() + " view.block.titleKey");
                Set<String> rowKeys = new HashSet<>();
                for (var r : b.rows()) {
                    require(r.key() != null && !r.key().isEmpty(), "ship " + vo.id() + " view.row.key 空");
                    require(rowKeys.add(r.key()), "ship " + vo.id() + " view.row.key 重复: " + r.key());
                    require(r.labelKey() != null && !r.labelKey().isEmpty(), "ship " + vo.id() + " view.row.labelKey 空: " + r.key());
                    plain(r.labelKey(), "ship " + vo.id() + " view.row.labelKey");
                    require(r.format() != null && formats.contains(r.format()),
                            "ship " + vo.id() + " view.row.format 非法: " + r.format());
                    require(r.value() != null, "ship " + vo.id() + " view.row.value null: " + r.key());
                    if (ViewFormat.BOOL.wire().equals(r.format())) {
                        require(r.value() instanceof Boolean, "ship " + vo.id() + " bool row 值不是 Boolean: " + r.key());
                    } else if (ViewFormat.RAW.wire().equals(r.format())) {
                        require(r.value() instanceof String, "ship " + vo.id() + " raw row 值不是 String: " + r.key());
                    } else {
                        require(r.value() instanceof Number n && finite(n),
                                "ship " + vo.id() + " view.row.value 非有限数值: " + r.key() + " = " + r.value());
                    }
                    plain(r.unit(), "ship " + vo.id() + " view.row.unit");
                }
            }
        }
    }

    private static void checkMeta(MetaBundle meta, List<ShipVo> ships, Manifest manifest, boolean partial)
            throws Violation {
        if (meta == null) fail("meta 缺失");
        Set<String> skillKeys = new HashSet<>();
        if (meta.equipment() != null && meta.equipment().skills() != null) {
            for (EquipmentTable.Skill sk : meta.equipment().skills()) {
                require(skillKeys.add(sk.key()), "equipment.skills key 重复: " + sk.key());
                text(sk.name(), "equipment.skill.name");
                text(sk.description(), "equipment.skill.description");
                if (sk.nameAlt() != null) text(sk.nameAlt(), "equipment.skill.nameAlt");
            }
            for (var m : meta.equipment().modernizations()) {
                text(m.name(), "equipment.modernization.name");
                text(m.description(), "equipment.modernization.description");
            }
        }
        if (meta.signals() != null) for (var s : meta.signals().signals()) {
            text(s.name(), "signals.name");
            text(s.description(), "signals.description");
        }
        if (meta.talents() != null) for (var t : meta.talents().talents()) {
            text(t.name(), "talents.name");
            text(t.description(), "talents.description");
        }
        if (meta.commanders() != null) for (var c : meta.commanders().commanders()) {
            text(c.name(), "commanders.name");
        }
        if (meta.skillGrid() != null && meta.skillGrid().grids() != null) {
            for (var e : meta.skillGrid().grids().entrySet()) {
                if (e.getValue().rows() == null) continue;
                for (var row : e.getValue().rows()) for (SkillGridTable.Cell c : row) {
                    if (c.key() != null && !skillKeys.isEmpty()) {
                        require(skillKeys.contains(c.key()), "skill-grid cell key 不在 equipment.skills: " + c.key());
                    }
                }
            }
        }
        Set<Long> shipIds = new HashSet<>();
        for (ShipVo vo : ships) shipIds.add(vo.id());
        Set<Long> indexed = new HashSet<>();
        if (meta.techTree() != null) for (TechTreeTable.Nation n : meta.techTree().nations()) {
            for (TechTreeTable.Ship s : n.ships()) {
                require(indexed.add(s.id()), "tech-tree ship id 重复: " + s.id());
                text(s.name(), "tech-tree.name");
            }
        }
        // tech-tree.next 引用完整性（先收集全量 id，再查）
        if (meta.techTree() != null) {
            for (TechTreeTable.Nation n : meta.techTree().nations()) {
                for (TechTreeTable.Ship s : n.ships()) {
                    if (s.next() != null) for (long nx : s.next()) {
                        require(indexed.contains(nx), "tech-tree.next 不在索引: " + nx);
                    }
                }
            }
        }
        if (!partial) {
            for (Long id : shipIds) require(indexed.contains(id), "ship 不在 tech-tree/ships-index: " + id);
        }
        require(manifest.meta() != null, "manifest.meta 缺失");
        var mm = manifest.meta();
        require(mm.shipsIndex() != null && mm.equipment() != null && mm.signals() != null && mm.talents() != null
                        && mm.commanders() != null && mm.skillGrid() != null && mm.modifierMeta() != null && mm.techTree() != null,
                "manifest.meta 必须列全 8 张表");
        require(manifest.counts().metaTables() == 8, "manifest.counts.metaTables != 8");
        if (meta.unknownModifiers() != null) {
            var rep = manifest.report();
            require(rep != null && rep.unknownModifiers() != null
                            && rep.unknownModifiers().equals(meta.unknownModifiers()),
                    "manifest.report.unknownModifiers 与 MetaBundle 不一致");
        }
    }
}