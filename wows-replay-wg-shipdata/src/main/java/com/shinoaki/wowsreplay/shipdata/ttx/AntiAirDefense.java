package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.model.ComponentUnit;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeOption;
import com.shinoaki.wowsreplay.shipdata.model.UpgradeSlot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 防空（P5）：从 hul/airDefense、atba、artillery 组件的 {@code AuraNear/Medium/Far} 字典解析
 * aura / flak，按 {@link ModifierBundle} 折叠后得到各距离段 DPS、射程、炮塔数、flak 与 AA rating。
 *
 * <p>对齐 Rust {@code wowsunpack::game_params::ttx::anti_air}（{@code anti_air.rs}）与
 * {@code wows-ship-stats/src/anti_air.rs}。Defensive AA Fire（barrage）暂不参与 stock 派生
 * （{@code barrage = null} 路径）。priority sector 解析保留但不输出到 derived。</p>
 */
public final class AntiAirDefense {

    private AntiAirDefense() {
    }

    // ── constants ──────────────────────────────────────────────────────────
    private static final double BW_KNOTS_TO_BALLISTIC_MPS =
            (1.852 / 3.6) * (1.0 / 15.0) * 2.61 * 30.0; // constants.rs:87,93
    private static final double PLANE_SPEED_KN = 150.0;
    private static final double FLAK_HIT_FACTOR = 0.1;
    private static final double BUBBLE_UPDATE_INTERVAL = 2.0186;
    private static final double TICKS_PER_SECOND = 7.0;

    public enum Band {
        Short("near", "short"), Medium("medium", "medium"), Long("far", "long");
        private final String gameString;
        private final String key;

        Band(String gameString, String key) {
            this.gameString = gameString;
            this.key = key;
        }

        public String key() {
            return key;
        }

        static Band fromGameString(String s) {
            for (Band b : values()) if (b.gameString.equals(s)) return b;
            return null;
        }
    }

    public record Mount(String hardpoint, String gun, Double caliber, Integer barrels) {
    }

    public record FlakFields(double damagePerTick, int inner, int outer, double radius, double innerZone,
                             double halfOuterZone, double duration) {
    }

    /** 一个 aura（组件里的一个字典，如 {@code AuraNear} / {@code AuraFar_Bubbles}）。 */
    public record Aura(String name, Band band, double areaDamage, double areaDamagePeriod, double areaDps,
                       double hitChance, double minDistance, double maxDistance, boolean enableBarrage,
                       FlakFields flak, List<Mount> mounts) {
    }

    public record Phase(double duration, double startDamage, double strengthFrom, double strengthTo) {
    }

    public record Component(List<Aura> auras, Double prioritySectorCooldown, List<Phase> phases) {
    }

    // ── computed ──────────────────────────────────────────────────────────

    /** {@code damage} = 每个伤害周期的伤害；{@code dps} = 秒伤（客户端取整后再乘加成）。 */
    public record AuraDamage(double damage, double dps, double hitChance, double minRangeKm, double maxRangeKm) {
        public double expectedDps() {
            return dps * hitChance;
        }
    }

    public record MountGroup(String gun, Double caliber, Integer barrels, int count) {
    }

    public record BandDefense(Band band, List<AuraDamage> auras, List<MountGroup> mounts) {
        public double dps() {
            double s = 0;
            for (AuraDamage a : auras) s += a.dps();
            return s;
        }

        public double rangeKm() {
            double m = 0;
            for (AuraDamage a : auras) m = Math.max(m, a.maxRangeKm());
            return m;
        }

        public int mountCount() {
            int n = 0;
            for (MountGroup g : mounts) n += g.count();
            return n;
        }
    }

    public record FlakAura(Band band, int bursts, int inner, int outer, double damage, double hitChance,
                           double minRangeKm, double maxRangeKm, double radius, double innerZone,
                           double halfOuterZone) {
    }

    public record FlakDefense(List<FlakAura> auras) {
        public int bursts() {
            int n = 0;
            for (FlakAura a : auras) n += a.bursts();
            return n;
        }

        public double damage() {
            if (auras.isEmpty()) return 0;
            double s = 0;
            for (FlakAura a : auras) s += a.damage();
            return s / auras.size();
        }
    }

    public record Defense(List<BandDefense> bands, FlakDefense flak) {
        /** band = null → null。 */
        public BandDefense band(Band b) {
            for (BandDefense d : bands) if (d.band() == b) return d;
            return null;
        }
    }

    // ── public entry ─────────────────────────────────────────────────────

    /**
     * 选定模块下的防空；没有任何 aura → null（不出 AA 行）。
     *
     * @param barrage Defensive AA Fire；stock 派生传 null
     */
    public static Defense defense(Ship ship, Selection selection, ModifierBundle modifiers, DefensiveAaFire barrage) {
        ModifierBundle mods = modifiers == null ? ModifierBundle.identity() : modifiers;
        List<Component> components = components(ship, selection);
        var auras = new ArrayList<Aura>();
        for (Component c : components) auras.addAll(c.auras());
        if (auras.isEmpty()) return null;

        double auraDamage = mods.coef("AAAuraDamage") * mods.coef("AAAuraDamageAbsolute");
        var bands = new ArrayList<BandDefense>();
        for (Band band : Band.values()) {
            var ofBand = new ArrayList<Aura>();
            for (Aura a : auras) if (a.band() == band && a.areaDps() > 0.0) ofBand.add(a);
            if (ofBand.isEmpty()) continue;
            var damages = new ArrayList<AuraDamage>();
            for (Aura a : ofBand) {
                double damage = a.areaDamage() * auraDamage;
                double dps = a.areaDps() * auraDamage;
                if (barrage != null && a.enableBarrage()) {
                    double boost = barrage.areaDamageMultiplier() * mods.coef("airDefenseBarrageAreaDamageCoef");
                    damage *= boost;
                    dps *= boost;
                }
                damages.add(new AuraDamage(damage, dps, a.hitChance(),
                        a.minDistance() / 1000.0, a.maxDistance() / 1000.0));
            }
            bands.add(new BandDefense(band, List.copyOf(damages), mountGroups(ofBand)));
        }
        return new Defense(List.copyOf(bands), flak(auras, mods, barrage));
    }

    /** Defensive AA Fire 两个系数（{@code areaDamageMultiplier} / {@code bubbleDamageMultiplier}）。 */
    public record DefensiveAaFire(double areaDamageMultiplier, double bubbleDamageMultiplier) {
    }

    // ── priority sector（P5 收尾）─────────────────────────────────────────

    /** 组合后的 priority sector（Rust {@code PrioritySector} / wows-query PrioritySectorStats）。 */
    public record PrioritySectorValue(double instantDamage, double strength, double duration, Double cooldown) {
    }

    /**
     * Rust {@code priority_sector(component, modifiers)}：components 里第一个带 phases 的组件。
     * 公式：instantDamage = max(0, startDamage * coef(startCoeff) + bonus(startBonus)/100)；
     * strength = max(strengthTo) * coef(strengthCoeff) + bonus(strengthBonus)/100；
     * duration = Σ phase.duration * coef(durationCoeff)；cooldown = cooldown * coef(cooldownMult)。
     */
    public static PrioritySectorValue prioritySector(Ship ship, Selection selection, ModifierBundle mods) {
        List<Component> all = components(ship, selection);
        // Rust anti_air()：没有任何 aura → None（连 priority sector 一起没有）。
        boolean anyAura = false;
        for (Component c : all) if (c.auras() != null && !c.auras().isEmpty()) { anyAura = true; break; }
        if (!anyAura) return null;
        for (Component c : all) {
            if (c.phases() == null || c.phases().isEmpty()) continue;
            Phase first = c.phases().get(0);
            double peak = Double.NEGATIVE_INFINITY;
            double sum = 0.0;
            for (Phase p : c.phases()) {
                peak = Math.max(peak, p.strengthTo());
                sum += p.duration();
            }
            double instant = Math.max(0.0, first.startDamage()
                    * mods.coef("prioritySectorStartPhaseStrengthCoefficient")
                    + mods.bonus("prioritySectorStartPhaseStrengthBonus") / 100.0);
            double strength = peak * mods.coef("prioritySectorStrengthCoefficient")
                    + mods.bonus("prioritySectorStrengthBonus") / 100.0;
            double duration = sum * mods.coef("prioritySectorPhaseDurationCoefficient");
            Double cooldown = c.prioritySectorCooldown() == null ? null
                    : c.prioritySectorCooldown() * mods.coef("prioritySectorCooldownMultiplier");
            return new PrioritySectorValue(instant, strength, duration, cooldown);
        }
        return null;
    }

    // ── components / parsing ─────────────────────────────────────────────

    /** hull 的 airDefense + atba + artillery（与 Rust anti_air_components 同：去重、保序）。 */
    private static List<Component> components(Ship ship, Selection selection) {
        if (selection == null || selection.hull() == null) return List.of();
        UpgradeOption hullOpt = option(ship, "hull", selection.hull());
        if (hullOpt == null) return List.of();
        // Rust anti_air_components：hull.component_name(AirDefense) / hull.component_name(Atba)
        // 只取 hull 的默认组件（列表第一个），artillery 用 component_on_hull 解析。
        var names = new ArrayList<String>();
        addAll(names, firstOnly(hullOpt.componentNames("airDefense")));
        addAll(names, firstOnly(hullOpt.componentNames("atba")));
        String art = ComponentResolution.componentOnHull(ship, selection.hull(), selection.artillery(), "artillery");
        if (art != null) names.add(art);

        var out = new ArrayList<Component>();
        var seen = new java.util.HashSet<String>();
        for (String name : names) {
            if (!seen.add(name)) continue;
            ComponentUnit cu = ship.components().get(name);
            if (cu == null) continue;
            Component c = parseComponent(cu.fields());
            if (c != null) out.add(c);
        }
        return out;
    }

    private static UpgradeOption option(Ship ship, String slotName, String key) {
        UpgradeSlot slot = ship.upgradeInfo().slot(slotName);
        if (slot == null) return null;
        for (UpgradeOption o : slot.options()) if (o.key().equals(key)) return o;
        return null;
    }

    private static List<String> firstOnly(List<String> names) {
        return names == null || names.isEmpty() ? List.of() : List.of(names.get(0));
    }

    private static void addAll(List<String> out, List<String> names) {
        if (names != null) for (String s : names) if (s != null && !s.isBlank()) out.add(s);
    }

    /** 解析一个组件的 auras（只认 type=near/medium/far、targetType=0 的字典，按 name 排序）。 */
    static Component parseComponent(Map<String, Object> fields) {
        if (fields == null) return null;
        var auras = new ArrayList<Aura>();
        for (var e : fields.entrySet()) {
            Map<String, Object> aura = Fields.asMap(e.getValue());
            if (aura == null) continue;
            Band band = aura.get("type") instanceof String ts ? Band.fromGameString(ts) : null;
            if (band == null) continue;
            Double target = num(aura.get("targetType"));
            if (target != null && target != 0.0) continue; // 只打导弹的 aura 不入卡
            Double areaDamage = num(aura.get("areaDamage"));
            Double period = num(aura.get("areaDamagePeriod"));
            Double hitChance = num(aura.get("hitChance"));
            Double minDistance = num(aura.get("minDistance"));
            Double maxDistance = num(aura.get("maxDistance"));
            if (areaDamage == null || period == null || hitChance == null || minDistance == null
                    || maxDistance == null) continue;
            if (period <= 0.0) continue;
            double areaDps = Math.round(areaDamage / period);

            FlakFields flak = null;
            Double bubble = num(aura.get("bubbleDamage"));
            if (bubble != null && bubble > 0.0) {
                Integer inner = count(aura.get("innerBubbleCount"));
                Integer outer = count(aura.get("outerBubbleCount"));
                Double radius = num(aura.get("bubbleRadius"));
                Double innerZone = num(aura.get("innerBubbleZone"));
                Double halfOuter = num(aura.get("halfOuterBubbleZone"));
                Double duration = num(aura.get("bubbleDuration"));
                if (inner != null && outer != null && radius != null && innerZone != null
                        && halfOuter != null && duration != null) {
                    flak = new FlakFields(bubble, inner, outer, radius, innerZone, halfOuter, duration);
                }
            }

            var mounts = new ArrayList<Mount>();
            List<Object> guns = Fields.asList(aura.get("guns"));
            if (guns != null) {
                for (Object gh : guns) {
                    if (!(gh instanceof String hardpoint)) continue;
                    Map<String, Object> gun = Fields.asMap(fields.get(hardpoint));
                    if (gun == null) continue;
                    Object name = gun.get("name");
                    if (!(name instanceof String gunName)) continue;
                    Double diameter = num(gun.get("barrelDiameter"));
                    mounts.add(new Mount(hardpoint, gunName,
                            diameter == null ? null : diameter * 1000.0,
                            count(gun.get("numBarrels"))));
                }
            }
            boolean enableBarrage = !(aura.get("enableBarrage") instanceof Boolean b) || b;
            auras.add(new Aura(e.getKey(), band, areaDamage, period, areaDps, hitChance, minDistance, maxDistance,
                    enableBarrage, flak, List.copyOf(mounts)));
        }
        auras.sort(Comparator.comparing(Aura::name));

        var phases = new ArrayList<Phase>();
        List<Object> rawPhases = Fields.asList(fields.get("prioritySectorPhases"));
        if (rawPhases != null) {
            for (Object p : rawPhases) {
                List<Object> pt = Fields.asList(p);
                if (pt == null || pt.size() < 5) continue;
                Double duration = num(pt.get(0));
                Double start = num(pt.get(2));
                Double from = num(pt.get(3));
                Double to = num(pt.get(4));
                if (duration == null || start == null || from == null || to == null) continue;
                phases.add(new Phase(duration, start, from, to));
            }
        }
        Double cooldown = num(fields.get("prioritySectorCooldown"));
        if (auras.isEmpty() && phases.isEmpty()) return null;
        return new Component(List.copyOf(auras), cooldown, List.copyOf(phases));
    }

    // ── flak / mount groups ──────────────────────────────────────────────

    private static FlakDefense flak(List<Aura> auras, ModifierBundle mods, DefensiveAaFire barrage) {
        var flak = new ArrayList<FlakAura>();
        var ranks = new ArrayList<double[]>();
        for (Aura aura : auras) {
            FlakFields f = aura.flak();
            if (f == null || f.damagePerTick() <= 0.0) continue;
            int bursts = f.inner() + f.outer();
            if (bursts == 0) continue;
            double far = aura.band() == Band.Long ? mods.coef("AABubbleDamage") : 1.0;
            double damage = f.damagePerTick() * TICKS_PER_SECOND * far;
            double caliber = 0;
            for (Mount m : aura.mounts()) if (m.caliber() != null) caliber = Math.max(caliber, m.caliber());
            double barrageBubble = barrage != null && aura.enableBarrage()
                    ? barrage.bubbleDamageMultiplier() * mods.coef("airDefenseBarrageBubbleDamageCoef") : 1.0;
            flak.add(new FlakAura(aura.band(), bursts, f.inner(), f.outer(), damage * barrageBubble,
                    aura.hitChance(), aura.minDistance() / 1000.0, aura.maxDistance() / 1000.0,
                    f.radius(), f.innerZone(), f.halfOuterZone()));
            ranks.add(new double[]{damage * bursts, aura.maxDistance(), caliber});
        }
        if (flak.isEmpty()) return null;
        int main = 0;
        for (int i = 1; i < ranks.size(); i++) {
            if (compareRank(ranks.get(i), ranks.get(main)) >= 0) main = i;
        }
        int extra = (int) Math.max(0.0, Math.round(mods.bonus("AAExtraBubbles")));
        FlakAura m = flak.get(main);
        flak.set(main, new FlakAura(m.band(), m.bursts() + extra, m.inner() + extra, m.outer(), m.damage(),
                m.hitChance(), m.minRangeKm(), m.maxRangeKm(), m.radius(), m.innerZone(), m.halfOuterZone()));
        return new FlakDefense(List.copyOf(flak));
    }

    private static int compareRank(double[] a, double[] b) {
        for (int i = 0; i < a.length; i++) {
            int c = Double.compare(a[i], b[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    private static List<MountGroup> mountGroups(List<Aura> auras) {
        var seen = new java.util.HashSet<String>();
        var groups = new LinkedHashMap<String, MountGroup>();
        for (Aura aura : auras) {
            for (Mount m : aura.mounts()) {
                if (!seen.add(m.hardpoint())) continue;
                MountGroup g = groups.get(m.gun());
                if (g == null) {
                    groups.put(m.gun(), new MountGroup(m.gun(), m.caliber(), m.barrels(), 1));
                } else {
                    groups.put(m.gun(), new MountGroup(g.gun(), g.caliber(), g.barrels(), g.count() + 1));
                }
            }
        }
        var list = new ArrayList<>(groups.values());
        list.sort((x, y) -> {
            int c = Double.compare(y.caliber() == null ? 0 : y.caliber(), x.caliber() == null ? 0 : x.caliber());
            return c != 0 ? c : x.gun().compareTo(y.gun());
        });
        return List.copyOf(list);
    }

    // ── AA rating (wows-ship-stats/src/anti_air.rs) ───────────────────────

    /** AA rating：从最远 aura 外沿直线飞入的飞机受到的期望伤害（连续 + flak）。 */
    public static double rating(Defense defense) {
        double speed = PLANE_SPEED_KN * BW_KNOTS_TO_BALLISTIC_MPS; // ballistic m/s

        double continuous = 0;
        for (BandDefense band : defense.bands()) {
            for (AuraDamage aura : band.auras()) {
                double crossing = Math.max(0.0, (aura.maxRangeKm() - aura.minRangeKm()) * 1000.0) / speed;
                continuous += aura.expectedDps() * crossing;
            }
        }
        double flakDamage = 0;
        if (defense.flak() != null) {
            for (FlakAura aura : defense.flak().auras()) {
                double perSecond = aura.bursts() * aura.hitChance() / BUBBLE_UPDATE_INTERVAL;
                double crossing = Math.max(0.0, (aura.maxRangeKm() - aura.minRangeKm()) * 1000.0) / speed;
                flakDamage += perSecond * crossing * aura.damage() * FLAK_HIT_FACTOR;
            }
        }
        return continuous + flakDamage;
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private static Integer count(Object v) {
        Double d = num(v);
        if (d == null || d < 0 || d != Math.floor(d)) return null;
        return (int) Math.round(d);
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }
}
