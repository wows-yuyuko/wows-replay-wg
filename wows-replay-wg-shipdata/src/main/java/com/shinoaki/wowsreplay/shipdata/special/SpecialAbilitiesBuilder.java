package com.shinoaki.wowsreplay.shipdata.special;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Projectile;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ShellStatsFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 特殊能力（P5 收尾）：Combat Instructions（hull 的 specials 组件 {@code RageMode}）与主炮备选射击模式
 * （artillery 组件 {@code SwitchableModeArtilleryModule}）。
 *
 * <p>只出结构化数据，不做 wows-query 那种查询层描述文本（文案由 preview / 前端按字段名拼）。
 * 解析对齐 wowsunpack {@code ttx/special_abilities.rs} 与 provider.rs:1054-1219。</p>
 */
public final class SpecialAbilitiesBuilder {

    private SpecialAbilitiesBuilder() {
    }

    public static ShipVo.SpecialAbilities build(Ship ship, GameParamsIndex index) {
        ShipVo.CombatInstructions ci = combatInstructions(ship);
        ShipVo.AlternativeFireMode alt = alternativeFire(ship, index);
        if (ci == null && alt == null) return null;
        return new ShipVo.SpecialAbilities(ci, alt);
    }

    // ── Combat Instructions ────────────────────────────────────────────────

    public static ShipVo.CombatInstructions combatInstructions(Ship ship) {
        UpgradeSlot hullSlot = ship.upgradeInfo().slot("hull");
        String hullKey = null;
        List<String> comps = List.of();
        if (hullSlot != null && hullSlot.baselineOption() != null) {
            hullKey = hullSlot.baselineOption().key();
            comps = hullSlot.baselineOption().componentNames("specials");
        }
        // Rust：只认选中的 hull 自己的 specials 组件（read_first_string），别的 hull 的不算。
        if (comps.isEmpty()) return null;
        Map<String, Object> f = componentFields(ship, comps.get(0));
        if (f == null) return null;
        Map<String, Object> rage = Fields.asMap(f.get("RageMode"));
        return rage == null ? null : parseRageMode(rage, hullKey);
    }

    private static ShipVo.CombatInstructions parseRageMode(Map<String, Object> sec, String hullKey) {
        String name = str(sec.get("rageModeName"));
        String titleKey = name == null ? null : "IDS_DOCK_RAGE_MODE_TITLE_" + name.toUpperCase(Locale.ROOT);
        boolean automatic = Boolean.TRUE.equals(sec.get("isAutoUsage"));
        Double duration = num(sec.get("boostDuration"));
        Double prep = num(sec.get("boostPreparation"));
        if (prep != null && prep <= 0.0) prep = null;

        Double delay = num(sec.get("decrementDelay"));
        Double loss = num(sec.get("decrementCount"));
        Double period = num(sec.get("decrementPeriod"));
        ShipVo.CombatInstructions.Decay decay = null;
        if (delay != null && loss != null && period != null && loss > 0.0) {
            decay = new ShipVo.CombatInstructions.Decay(delay, loss, period);
        }

        Map<String, Object> modifiers = modifiers(sec.get("modifiers"));
        List<ShipVo.CombatInstructions.Trigger> triggers = triggers(sec);
        return new ShipVo.CombatInstructions(name, titleKey, hullKey, automatic, duration, prep, decay,
                modifiers, triggers);
    }

    private static List<ShipVo.CombatInstructions.Trigger> triggers(Map<String, Object> sec) {
        var names = new ArrayList<String>();
        for (String k : sec.keySet()) if (k.startsWith("GameLogicTrigger")) names.add(k);
        Collections.sort(names);

        var out = new ArrayList<ShipVo.CombatInstructions.Trigger>();
        for (String tn : names) {
            Map<String, Object> t = Fields.asMap(sec.get(tn));
            if (t == null) continue;
            Map<String, Object> action = firstChild(t, "action");
            if (action == null) continue;
            if (!"RageModeProgressAction".equals(str(action.get("type")))) continue;
            Map<String, Object> activator = firstChild(t, "activator");
            if (activator == null) continue;
            String event = str(activator.get("type"));
            if (event == null) continue;
            Double gain = num(action.get("progress"));
            if (gain == null) continue;

            String progressName = str(action.get("progressName"));
            if ("default".equals(progressName)) progressName = null;

            Double rc = num(activator.get("requiredCount"));
            int requiredCount = rc == null ? 1 : (int) Math.round(rc);
            Double ma = num(activator.get("maxActivations"));
            Integer maxActivations = ma != null && ma >= 0 ? (int) Math.round(ma) : null;
            Boolean startsEnabled = t.get("startEnabled") instanceof Boolean b ? b : Boolean.TRUE;

            Map<String, Object> details = details(event, activator);
            out.add(new ShipVo.CombatInstructions.Trigger(event, progressName, gain, requiredCount,
                    maxActivations, startsEnabled, details));
        }
        return List.copyOf(out);
    }

    private static Map<String, Object> details(String event, Map<String, Object> activator) {
        var d = new LinkedHashMap<String, Object>();
        switch (event) {
            case "RibbonActivator" -> {
                d.put("ribbons", longs(activator.get("ribbons")));
                d.put("subRibbons", longs(activator.get("subRibbons")));
            }
            case "PotentialDamageActivator" -> d.put("per", num(activator.get("potentialDamageShift")));
            case "TimerActivator" -> {
                d.put("period", num(activator.get("duration")));
                d.put("repeating", Boolean.TRUE.equals(activator.get("isRepeating")));
            }
            case "ConsumableUseActivator" -> d.put("consumables", strings(activator.get("trackedConsumables")));
            case "AdjustmentShotActivator" -> d.put("radius", num(activator.get("radius")));
            case "VisibilityChangedActivator" -> d.put("visible", activator.get("isVisible") instanceof Boolean b && b);
            default -> {
                // 未识别 activator：原样带标量字段
                for (var e : activator.entrySet()) {
                    Object v = e.getValue();
                    if (v instanceof Number || v instanceof String || v instanceof Boolean) d.put(e.getKey(), v);
                }
            }
        }
        return d;
    }

    private static Map<String, Object> firstChild(Map<String, Object> t, String prefix) {
        var names = new ArrayList<String>();
        for (String k : t.keySet()) {
            if (k.toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(k);
        }
        Collections.sort(names);
        for (String n : names) {
            Map<String, Object> m = Fields.asMap(t.get(n));
            if (m != null) return m;
        }
        return null;
    }

    // ── alternative fire mode ─────────────────────────────────────────────

    public static ShipVo.AlternativeFireMode alternativeFire(Ship ship, GameParamsIndex index) {
        UpgradeSlot slot = ship.upgradeInfo().slot("artillery");
        if (slot == null || slot.baselineOption() == null) return null;
        // 与 derived 侧同样的 component_on_hull 解析（hull 实际挂的 artillery 组件）。
        Selection sel = Selection.stock(ship);
        String cn = com.shinoaki.wowsreplay.shipdata.ttx.ComponentResolution
                .componentOnHull(ship, sel, sel.artillery(), "artillery");
        if (cn == null) return null;
        Map<String, Object> f = componentFields(ship, cn);
        if (f == null) return null;
        Map<String, Object> sec = Fields.asMap(f.get("SwitchableModeArtilleryModule"));
        if (sec == null) return null;

        Integer shots = intOf(sec.get("shotsCount"));
        Double burst = num(sec.get("burstReloadTime"));
        Double full = num(sec.get("fullReloadTime"));
        if (shots == null || burst == null || full == null) return null;

        Map<String, Object> pool = Fields.asMap(sec.get("secondaryAmmoPool"));
        var ammo = new ArrayList<ShipVo.AlternativeAmmo>();
        for (String an : strings(sec.get("secondaryAmmoList"))) {
            Long limit = null;
            if (pool != null && pool.get(an) instanceof Number n) {
                double d = n.doubleValue();
                limit = d == -1.0 ? -1L : (long) Math.round(d); // -1 = 无限
            }
            ammo.add(new ShipVo.AlternativeAmmo(an, limit, altShell(an, index, ship.tier())));
        }
        return new ShipVo.AlternativeFireMode(cn, shots, burst, full, modifiers(sec.get("modifiers")),
                List.copyOf(ammo));
    }

    /**
     * 替代弹的卡面参数：与 blueprint.artillery.shells 同一套 shellStats（stock → identity modifiers）。
     * 例：Victoria 的 AP 12000 → 9000 / HE 5100 → 3825。
     */
    private static ShipVo.Shell altShell(String name, GameParamsIndex index, int level) {
        if (index == null) return null;
        Param p = index.byName(name);
        if (p == null) return null;
        Projectile proj = Projectile.of(p);
        if (proj == null) return null;
        return ShipStats.toVoShell(ShellStatsFactory.shellStats(name, proj, level, false, ModifierBundle.identity()));
    }

    // ── helpers ───────────────────────────────────────────────────────────

    /** 把 modifier 表转成 JSON 友好 map（number / string / bool / list / nested map）。 */
    static Map<String, Object> modifiers(Object modifiers) {
        Map<String, Object> m = Fields.asMap(modifiers);
        if (m == null || m.isEmpty()) return Map.of();
        var out = new LinkedHashMap<String, Object>();
        for (var e : m.entrySet()) {
            if ("excludedConsumables".equals(e.getKey())) continue;
            out.put(e.getKey(), plain(e.getValue()));
        }
        return out;
    }

    static Object plain(Object v) {
        if (v == null || v instanceof Number || v instanceof String || v instanceof Boolean) return v;
        Map<String, Object> m = Fields.asMap(v);
        if (m != null) {
            var out = new LinkedHashMap<String, Object>();
            for (var e : m.entrySet()) out.put(e.getKey(), plain(e.getValue()));
            return out;
        }
        List<Object> l = Fields.asList(v);
        if (l != null) {
            var out = new ArrayList<Object>(l.size());
            for (Object o : l) out.add(plain(o));
            return out;
        }
        return String.valueOf(v);
    }

    private static List<Long> longs(Object v) {
        List<Object> l = Fields.asList(v);
        var out = new ArrayList<Long>();
        if (l != null) for (Object o : l) if (o instanceof Number n) out.add(n.longValue());
        return out;
    }

    private static List<String> strings(Object v) {
        List<Object> l = Fields.asList(v);
        var out = new ArrayList<String>();
        if (l != null) for (Object o : l) if (o instanceof String s && !s.isEmpty()) out.add(s);
        return out;
    }

    private static Map<String, Object> componentFields(Ship ship, String name) {
        Map<String, Object> f = Fields.asMap(ship.fields().get(name));
        if (f != null) return f;
        ComponentUnit cu = ship.components().get(name);
        return cu == null ? null : cu.fields();
    }

    private static String str(Object v) {
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    private static Integer intOf(Object v) {
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 0 && d == Math.floor(d)) return (int) Math.round(d);
        }
        return null;
    }
}
