package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.spi.HullHardpointFacings;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.ttx.AntiAirDefense;
import com.shinoaki.wowsreplay.shipdata.ttx.ConsumablesBuilder;
import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.ComponentsFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.ttx.TorpedoLayout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P2 派生统计核心（移植 wows-toolkit {@code wows-ship-stats/src/derived.rs} 的前 9 项）。
 *
 * <p>覆盖 {@code DerivedStat.MainBatteryBarrels} 到 {@code DerivedStat.TorpedoTubes}：主炮炮管数、
 * 齐射伤害、DPM、stock 射程处主炮水平/垂直散布、主炮 σ、副炮逐组水平/垂直散布、鱼雷管数。
 * 行序与语义对齐 {@code derived.rs:887-980} 的 {@code rows()}；Rust 的 {@code None} 对应 Java 的 null
 * （该行不输出），不补 0 或默认值。P5 已把着火/进水/防空/鱼雷速率/飞机等 42 项也接进本类；
 * by-bearing 的 10 项要 {@code HullHardpointFacings} SPI 提供 hardpoint 朝向（否则按 coverage=None 跳过）。</p>
 *
 * <p>Rust 以 f32 计算，本仓库约定用 double（见 docs/ship-data-pipeline/03-ttx-engine.md §6.4）。
 * {@link Components} 由 {@link ComponentsFactory#build(Ship)} 构建，等价于 Rust 各方法里取
 * {@code ship.vehicle()?.ttx_components()?}。Stock 卡用 {@link ModifierBundle#identity()}，
 * 但公式仍走 {@code coef(...)}，P3 可直接复用。</p>
 */
public final class Derived {

    private Derived() {
    }

    /**
     * stock 船的两个射击距离（km）：{@code AtStockRange} 散布的测量点。
     * 对齐 {@code derived.rs:848-864} 的 {@code StockRanges}；null = 该分段/射程缺省。
     */
    public record StockRanges(Double mainBatteryKm, Double secondaryKm) {

        /**
         * 取 stock 卡的 {@code artillery.range} 与 {@code secondaries.range}
         * （{@code derived.rs:858-863} {@code StockRanges::from_stock_card}）。
         */
        public static StockRanges fromStockCard(ShipStats stock) {
            if (stock == null) return new StockRanges(null, null);
            return new StockRanges(
                    stock.artillery() == null ? null : stock.artillery().range(),
                    stock.secondaries() == null ? null : stock.secondaries().range());
        }
    }

    /** 一组弹种的齐射伤害（qualifier → hp）；仅保存 salvo > 0 的组（{@code derived.rs:1303-1313}）。 */
    private record Salvo(String qualifier, double value) {
    }

    /** 一个副炮组的散布椭圆（label 为卡面 qualifier，{@code derived.rs:1340-1363}）。 */
    private record SecondaryDispersion(String label, Constants.DispersionEllipse ellipse) {
    }

    /**
     * 核心 9 项派生统计，行序对齐 {@code wows-ship-stats/src/derived.rs:887-980} 的 {@code rows()}：
     * <ol>
     *   <li>{@code MainBatteryBarrels}（可选，qualifier=null，count）</li>
     *   <li>{@code MainBatterySalvoDamage}（按弹种 qualifier；只输出 salvo &gt; 0 的组，hp）</li>
     *   <li>{@code MainBatteryDamagePerMinute}（同上的弹种组；仅 reload &gt; 0，hp/min）</li>
     *   <li>{@code MainBatteryDispersionAtStockRange} / {@code MainBatteryVerticalDispersionAtStockRange}（m）</li>
     *   <li>{@code MainBatterySigma}（ratio）</li>
     *   <li>{@code SecondaryDispersionAtStockRange} / {@code SecondaryVerticalDispersionAtStockRange}
     *       （逐 mount：先水平后垂直，qualifier=mount.label，m）</li>
     *   <li>{@code TorpedoTubes}（仅 Σ &gt; 0，count）</li>
     * </ol>
     * 所有行的 consumable 均为 null。
     *
     * @param ship        舰船实体（{@link ComponentsFactory#build(Ship)} 会读它的升级项与组件）
     * @param selection   5 槽位选中项（stock 用 {@link Selection#stock(Ship)}）
     * @param stats       已算好的卡面统计（通常来自所选工厂）；null 时无行可算 → 空列表
     * @param modifiers   修饰符折叠结果；null 视为恒等（仅防御性处理）
     * @param stockRanges stock 卡射程；null 时从 {@code stats} 现取（同 4 参重载）
     * @return 按 Rust 顺序排列的派生行；无任何可用值则为空列表
     */
    public static List<DerivedRow> core(Ship ship, Selection selection, ShipStats stats,
                                        ModifierBundle modifiers, StockRanges stockRanges) {
        return core(ship, selection, stats, modifiers, stockRanges, null);
    }

    /** P5 重载：带 {@link GameParamsIndex} 时可查消耗品 Ability 参数（torpedo booster / buff）。 */
    public static List<DerivedRow> core(Ship ship, Selection selection, ShipStats stats,
                                        ModifierBundle modifiers, StockRanges stockRanges, GameParamsIndex index) {
        return core(ship, selection, stats, modifiers, stockRanges, index, false);
    }

    /**
     * P5 重载：{@code mergesFireZones} = Fire Prevention Expert（技能 {@code fireResistanceEnabled}；数据源见 equipment.skills[].traits），
     * 会把 BurnNodes 从 &gt;2 减 1（resistance.rs:36-54）。
     */
    public static List<DerivedRow> core(Ship ship, Selection selection, ShipStats stats,
                                        ModifierBundle modifiers, StockRanges stockRanges, GameParamsIndex index,
                                        boolean mergesFireZones) {
        return core(ship, selection, stats, modifiers, stockRanges, index, mergesFireZones, null);
    }

    /**
     * P5 重载：{@code facings} = 船体 hardpoint 朝向 SPI（{@link HullHardpointFacings}）。
     * 有数据时打开 by-bearing 口径的 10 项派生（{@code FiresPerMinuteTotal} 等）；
     * null → 与 Rust {@code coverage: None} 一致，跳过它们。
     */
    public static List<DerivedRow> core(Ship ship, Selection selection, ShipStats stats,
                                        ModifierBundle modifiers, StockRanges stockRanges, GameParamsIndex index,
                                        boolean mergesFireZones, HullHardpointFacings facings) {
        if (stats == null) return List.of();
        Selection sel = selection == null ? new Selection(null, null, null, null, null) : selection;
        ModifierBundle mods = modifiers == null ? ModifierBundle.identity() : modifiers;
        StockRanges ranges = stockRanges == null ? StockRanges.fromStockCard(stats) : stockRanges;
        Components components = ComponentsFactory.build(ship, sel);

        List<DerivedRow> rows = new ArrayList<>();

        // MainBatteryBarrels — derived.rs:890-898 / 1317-1325.
        Long barrels = mainBatteryBarrels(components, sel);
        if (barrels != null) {
            rows.add(new DerivedRow(DerivedStat.MainBatteryBarrels, null, barrels, DerivedUnit.Count, null));
        }

        // MainBatterySalvoDamage — derived.rs:900-908 / 1288-1314. 组顺序 = shells 首次出现顺序。
        List<Salvo> salvos = mainBatterySalvos(components, sel, stats);
        for (Salvo salvo : salvos) {
            rows.add(new DerivedRow(DerivedStat.MainBatterySalvoDamage, salvo.qualifier(), salvo.value(),
                    DerivedUnit.Hp, null));
        }

        // MainBatteryDamagePerMinute — derived.rs:910-929; DamagePerMinute::from_reload (units.rs:611-613).
        // 装填时间 null 或 0 及以下时没有每分钟速率（Rust filter(|reload| reload.value() > 0.0)）。
        ShipStats.Artillery artilleryStats = stats.artillery();
        Double reload = artilleryStats == null ? null : artilleryStats.reloadTime();
        if (reload != null && reload > 0.0) {
            for (Salvo salvo : salvos) {
                rows.add(new DerivedRow(DerivedStat.MainBatteryDamagePerMinute, salvo.qualifier(),
                        60.0 * salvo.value() / reload, DerivedUnit.DamagePerMinute, null));
            }
        }

        // MainBatteryDispersionAtStockRange / Vertical — derived.rs:931-944 / 1327-1336.
        Constants.DispersionEllipse ellipse =
                mainBatteryDispersionAtStockRange(components, sel, stats, mods, ranges);
        if (ellipse != null) {
            rows.add(new DerivedRow(DerivedStat.MainBatteryDispersionAtStockRange, null,
                    ellipse.horizontalMeters(), DerivedUnit.Meters, null));
            rows.add(new DerivedRow(DerivedStat.MainBatteryVerticalDispersionAtStockRange, null,
                    ellipse.verticalMeters(), DerivedUnit.Meters, null));
        }

        // MainBatterySigma — derived.rs:946-953; artillery_sigma (orchestration.rs:100-113).
        Double sigma = mainBatterySigma(components, sel, mods);
        if (sigma != null) {
            rows.add(new DerivedRow(DerivedStat.MainBatterySigma, null, sigma, DerivedUnit.Ratio, null));
        }

        // SecondaryDispersionAtStockRange / Vertical — derived.rs:955-968 / 1340-1364.
        for (SecondaryDispersion sd : secondaryDispersionAtStockRange(components, sel, stats, mods, ranges)) {
            rows.add(new DerivedRow(DerivedStat.SecondaryDispersionAtStockRange, sd.label(),
                    sd.ellipse().horizontalMeters(), DerivedUnit.Meters, null));
            rows.add(new DerivedRow(DerivedStat.SecondaryVerticalDispersionAtStockRange, sd.label(),
                    sd.ellipse().verticalMeters(), DerivedUnit.Meters, null));
        }

        // TorpedoTubes — derived.rs:970-980.
        Long tubes = torpedoTubes(stats);
        if (tubes != null) {
            rows.add(new DerivedRow(DerivedStat.TorpedoTubes, null, tubes, DerivedUnit.Count, null));
        }

        // ── P5：消耗品总时长 / 电池 / 起火进水（derived.rs:982-1006, 1200-1235）──────

        // ConsumableAllChargesTime — derived.rs:982-994；仅有限 charges + work_time 的卡出行。
        if (stats.consumables() != null) {
            for (ShipVo.Consumable c : stats.consumables()) {
                if (c.charges() == null || c.charges() < 0) continue; // -1 = 无限，不出行
                if (c.workTime() == null || c.reloadTime() == null) continue;
                double cycle = c.workTime() + c.reloadTime();
                rows.add(new DerivedRow(DerivedStat.ConsumableAllChargesTime, c.type(),
                        c.charges() * cycle, DerivedUnit.Seconds, null));
            }
        }

        // BatteryRechargeTime — derived.rs:996-1006.
        if (stats.battery() != null && stats.battery().capacity() != null
                && stats.battery().regeneration() != null && stats.battery().regeneration() > 0.0) {
            rows.add(new DerivedRow(DerivedStat.BatteryRechargeTime, null,
                    stats.battery().capacity() / stats.battery().regeneration(), DerivedUnit.Seconds, null));
        }

        // ── P5：起火每分钟（fires.rs；all-mounts + aircraft +（有 coverage 时）by-bearing）──
        List<AircraftFires.Source> aircraftFires = index == null
                ? List.of() : AircraftFires.sources(ship, sel, index, mods);
        List<FireSource> fireSources = fireSources(ship, sel, stats, aircraftFires);

        // 1) total_fires_all_mounts：主炮 best 弹种 + 副炮全组 + stock 机队 best + 空袭 best。
        Double firesTotal = allMountsTotal(fireSources);
        if (firesTotal != null) {
            rows.add(new DerivedRow(DerivedStat.FiresPerMinuteTotalAllMounts, null, firesTotal,
                    DerivedUnit.FiresPerMinute, null));
        }

        // 2) by-bearing（Rust coverage 有值才会出）：需要 SPI 的 hardpoint facing。
        MountCoverage coverage = facings == null ? null : MountCoverage.build(ship, sel, facings);
        if (coverage == null && fireSources.stream().allMatch(Derived::isAircraftSource)) {
            // Rust: coverage.or_else(|| fires.iter().all(aircraft).then_some(&no_mounts))
            coverage = MountCoverage.empty();
        }
        if (coverage != null) {
            PerBearing total = totalFiresByBearing(fireSources, coverage);
            if (total != null) {
                rows.add(new DerivedRow(DerivedStat.FiresPerMinuteTotal, null,
                        total.at(total.best()), DerivedUnit.FiresPerMinute, null));
            }
            PerBearing secondary = secondaryFiresByBearing(fireSources, coverage);
            if (secondary != null) {
                rows.add(new DerivedRow(DerivedStat.FiresPerMinuteSecondary, null,
                        secondary.at(secondary.best()), DerivedUnit.FiresPerMinute, null));
            }
            for (FireSource source : fireSources) {
                DerivedStat stat = switch (source.armament()) {
                    case "main" -> DerivedStat.FiresPerMinuteMainBattery;
                    case "secondary" -> DerivedStat.FiresPerMinuteSecondaryGroup;
                    default -> null;
                };
                if (stat == null) continue;
                PerBearing pb = sourceByBearing(source, coverage);
                rows.add(new DerivedRow(stat, source.qualifier(), pb.at(pb.best()),
                        DerivedUnit.FiresPerMinute, null));
            }
        }

        // 3) secondary ceiling（全副炮组和）。
        Double secondaryFires = secondaryAllMountsTotal(fireSources);
        if (secondaryFires != null) {
            rows.add(new DerivedRow(DerivedStat.FiresPerMinuteSecondaryAllMounts, null, secondaryFires,
                    DerivedUnit.FiresPerMinute, null));
        }
        for (AircraftFires.Source s : aircraftFires) {
            rows.add(new DerivedRow(DerivedStat.FiresPerMinuteAircraft, s.qualifier(), s.firesPerMinute(),
                    DerivedUnit.FiresPerMinute, null));
        }
        for (AircraftFires.Source s : aircraftFires) {
            rows.add(new DerivedRow(DerivedStat.AircraftFireChance, s.qualifier(), s.fireChance() * 100.0,
                    DerivedUnit.Percent, null));
        }

        // ── P5：鱼雷速率（torpedoes.rs；all-launchers +（有 coverage 时）one-target）──
        addTorpedoRateRows(rows, ship, sel, stats, index, mods, coverage);

        // FireResistance / Flooding — resistance.rs:36-93（mergesFireZones 默认 false）。
        Components.Hull hull = selection.hull() == null ? null : components.hull(selection.hull());
        Double health = stats.durability() == null ? null : stats.durability().health();
        if (hull != null && hull.burnNodes() != null && !hull.burnNodes().isEmpty()) {
            Components.BurnNode node = hull.burnNodes().get(0);
            double chanceFactor = node.probability() * mods.coef("burnProb");
            rows.add(new DerivedRow(DerivedStat.FireChanceReduction, null,
                    round2(100.0 * (1.0 - chanceFactor)), DerivedUnit.Percent, null));
            int zones = hull.burnNodes().size();
            if (mergesFireZones && zones > 2) zones -= 1; // Fire Prevention Expert（resistance.rs:40-44）
            rows.add(new DerivedRow(DerivedStat.FireZones, null, (long) zones, DerivedUnit.Count, null));
            double duration = node.duration() * mods.coef("hlCritTimeCoeff") * mods.coef("burnTime");
            rows.add(new DerivedRow(DerivedStat.FireDuration, null, duration, DerivedUnit.Seconds, null));
            double dps = node.damagePerSec() * mods.coef("vulnerabilityBurn");
            rows.add(new DerivedRow(DerivedStat.FireDamagePerSecond, null, round2(dps), DerivedUnit.Percent, null));
            if (health != null) {
                rows.add(new DerivedRow(DerivedStat.FireDamage, null,
                        health * dps / 100.0 * duration, DerivedUnit.Hp, null));
            }
        }
        if (hull != null && hull.floodNodes() != null && !hull.floodNodes().isEmpty()) {
            Components.FloodNode node = hull.floodNodes().get(0);
            double duration = node.duration() * mods.coef("hlCritTimeCoeff") * mods.coef("floodTime");
            double dps = node.damagePerSec() * mods.coef("vulnerabilityFlood");
            rows.add(new DerivedRow(DerivedStat.FloodDuration, null, duration, DerivedUnit.Seconds, null));
            rows.add(new DerivedRow(DerivedStat.FloodDamagePerSecond, null, round2(dps), DerivedUnit.Percent, null));
            if (health != null) {
                rows.add(new DerivedRow(DerivedStat.FloodDamage, null,
                        health * dps / 100.0 * duration, DerivedUnit.Hp, null));
            }
        }

        // ── P5：防空（derived.rs:1239-1284；barrage=null 即无 Defensive AA Fire）──────
        AntiAirDefense.Defense aa = AntiAirDefense.defense(ship, sel, mods, null);
        if (aa != null) {
            for (var e : new Object[][]{
                    {AntiAirDefense.Band.Short, DerivedStat.AaShortDps},
                    {AntiAirDefense.Band.Medium, DerivedStat.AaMediumDps},
                    {AntiAirDefense.Band.Long, DerivedStat.AaLongDps}}) {
                var band = aa.band((AntiAirDefense.Band) e[0]);
                if (band != null) rows.add(new DerivedRow((DerivedStat) e[1], null,
                        Math.round(band.dps()), DerivedUnit.DamagePerSecond, null));
            }
            for (var e : new Object[][]{
                    {AntiAirDefense.Band.Short, DerivedStat.AaShortRange},
                    {AntiAirDefense.Band.Medium, DerivedStat.AaMediumRange},
                    {AntiAirDefense.Band.Long, DerivedStat.AaLongRange}}) {
                var band = aa.band((AntiAirDefense.Band) e[0]);
                if (band != null) rows.add(new DerivedRow((DerivedStat) e[1], null,
                        round2(band.rangeKm()), DerivedUnit.Km, null));
            }
            for (var e : new Object[][]{
                    {AntiAirDefense.Band.Short, DerivedStat.AaShortMounts},
                    {AntiAirDefense.Band.Medium, DerivedStat.AaMediumMounts},
                    {AntiAirDefense.Band.Long, DerivedStat.AaLongMounts}}) {
                var band = aa.band((AntiAirDefense.Band) e[0]);
                if (band != null) rows.add(new DerivedRow((DerivedStat) e[1], null,
                        (long) band.mountCount(), DerivedUnit.Count, null));
            }
            if (aa.flak() != null) {
                rows.add(new DerivedRow(DerivedStat.AaFlakCount, null, (long) aa.flak().bursts(),
                        DerivedUnit.Count, null));
                rows.add(new DerivedRow(DerivedStat.AaFlakDamage, null, Math.round(aa.flak().damage()),
                        DerivedUnit.Hp, null));
            }
            rows.add(new DerivedRow(DerivedStat.AaRating, null, Math.round(AntiAirDefense.rating(aa)),
                    DerivedUnit.Hp, null));
        }

        return rows;
    }

    /** 火概率小数（fires.rs:493）：burnChance 是百分数，clamp 到 0..1。 */
    private static double burnFraction(ShipStats.Shell shell) {
        if (shell == null || shell.burnChance() == null) return 0.0;
        return Math.max(0.0, Math.min(1.0, shell.burnChance() / 100.0));
    }

    /** 一个炮座的起火输出（fires.rs:133-143 MountFires）。 */
    private record MountFires(String hardpoint, double barrels, double fireChance, double firesPerMinute) {
    }

    /** 一个起火源：armament ∈ {main, secondary, squadron, airStrike}。 */
    private record FireSource(String armament, String qualifier, boolean moduleUpgrade,
                              double firesPerMinute, List<MountFires> mounts) {
    }

    /**
     * 全部起火源（fires.rs:158-365）：主炮（按 ammo 分组，mounts 按 aiming mount）、
     * 副炮（按副炮组）、机队/空袭（来自 {@link AircraftFires}）。
     */
    private static List<FireSource> fireSources(Ship ship, Selection selection, ShipStats stats,
                                                List<AircraftFires.Source> aircraft) {
        var out = new ArrayList<FireSource>();

        // 主炮：每弹种一个源；座 = aiming mount（traverse 有 + numBarrels 合法）。
        ShipStats.Artillery artilleryStats = stats.artillery();
        Double reload = artilleryStats == null ? null : artilleryStats.reloadTime();
        if (reload != null && reload > 0.0) {
            var kinds = new LinkedHashMap<String, List<ShipStats.Shell>>();
            for (ShipStats.Shell shell : artilleryStats.shells()) {
                if (shell.ammo() == null) continue; // Rust: ammo_kind? else continue
                kinds.computeIfAbsent(shell.ammo(), k -> new ArrayList<>()).add(shell);
            }
            List<MountCoverage.MountAim> mounts = MountCoverage.aimingMounts(ship, selection, "GM");
            for (var kind : kinds.entrySet()) {
                var perMount = new ArrayList<MountFires>();
                double fires = 0.0;
                for (MountCoverage.MountAim mount : mounts) {
                    ShipStats.Shell hit = findShell(mount.ammo(), kind.getValue());
                    if (hit == null) continue;
                    double barrels = mount.numBarrels();
                    double chance = burnFraction(hit);
                    perMount.add(new MountFires(mount.hardpoint(), barrels, chance,
                            60.0 * barrels * chance / reload));
                    fires += barrels * chance;
                }
                if (fires <= 0.0) continue;
                out.add(new FireSource("main", kind.getKey(), false, 60.0 * fires / reload,
                        List.copyOf(perMount)));
            }
        }

        // 副炮：每个副炮组一个源（mounts 按 hardpoint 归组，只数 aiming mounts）。
        ShipStats.Secondaries battery = stats.secondaries();
        if (battery != null) {
            List<MountCoverage.MountAim> mounts = MountCoverage.aimingMounts(ship, selection, "GS");
            for (ShipStats.SecondaryMount group : battery.mounts()) {
                double chance = burnFraction(group.shell());
                Double groupReload = group.reloadTime();
                if (chance <= 0.0 || groupReload == null || groupReload <= 0.0) continue;
                var perMount = new ArrayList<MountFires>();
                double barrels = 0.0;
                for (MountCoverage.MountAim mount : mounts) {
                    if (!group.hardpoints().contains(mount.hardpoint())) continue;
                    double b = mount.numBarrels();
                    perMount.add(new MountFires(mount.hardpoint(), b, chance,
                            60.0 * b * chance / groupReload));
                    barrels += b;
                }
                if (barrels <= 0.0) continue;
                double fpm = 60.0 * barrels * chance / groupReload;
                if (fpm > 0.0) {
                    out.add(new FireSource("secondary", group.label(), false, fpm, List.copyOf(perMount)));
                }
            }
        }

        for (AircraftFires.Source a : aircraft) {
            out.add(new FireSource(a.airStrike() ? "airStrike" : "squadron", a.qualifier(),
                    a.moduleUpgrade(), a.firesPerMinute(), List.of()));
        }
        return out;
    }

    private static ShipStats.Shell findShell(List<String> ammo, List<ShipStats.Shell> shells) {
        for (String name : ammo) {
            for (ShipStats.Shell shell : shells) {
                if (Objects.equals(shell.name(), name)) return shell;
            }
        }
        return null;
    }

    private static boolean isAircraftSource(FireSource source) {
        return "squadron".equals(source.armament()) || "airStrike".equals(source.armament());
    }

    /** Rust {@code total_fires_all_mounts}：主炮 best 弹种 + 副炮组和 + 机队 best + 空袭 best。 */
    private static Double allMountsTotal(List<FireSource> sources) {
        Double main = null, secondary = null, squadron = null, airStrike = null;
        for (FireSource s : sources) {
            if (s.moduleUpgrade()) continue; // Parts 只算 stock 模块
            switch (s.armament()) {
                case "main" -> main = main == null ? s.firesPerMinute() : Math.max(main, s.firesPerMinute());
                case "secondary" -> secondary = secondary == null ? s.firesPerMinute()
                        : secondary + s.firesPerMinute();
                case "squadron" -> squadron = squadron == null ? s.firesPerMinute()
                        : Math.max(squadron, s.firesPerMinute());
                case "airStrike" -> airStrike = airStrike == null ? s.firesPerMinute()
                        : Math.max(airStrike, s.firesPerMinute());
                default -> {
                }
            }
        }
        Double total = null;
        for (Double part : new Double[]{main, secondary, squadron, airStrike}) {
            if (part != null) total = total == null ? part : total + part;
        }
        return total;
    }

    /** Rust {@code secondary_ceiling}：所有副炮组 fires_per_minute 之和。 */
    private static Double secondaryAllMountsTotal(List<FireSource> sources) {
        Double sum = null;
        for (FireSource s : sources) {
            if (!"secondary".equals(s.armament())) continue;
            sum = sum == null ? s.firesPerMinute() : sum + s.firesPerMinute();
        }
        return sum;
    }

    /** Rust {@code FireSource::by_bearing}：炮源按能打到的炮座求和；飞机源每舷角相同。 */
    private static PerBearing sourceByBearing(FireSource source, MountCoverage coverage) {
        if (isAircraftSource(source)) return PerBearing.uniform(source.firesPerMinute());
        PerBearing sum = PerBearing.uniform(0.0);
        for (MountFires m : source.mounts()) {
            sum = sum.plus(PerBearing.mount(coverage, m.hardpoint(), m.firesPerMinute()));
        }
        return sum;
    }

    /** Rust {@code total_fires_by_bearing}。 */
    private static PerBearing totalFiresByBearing(List<FireSource> sources, MountCoverage coverage) {
        PerBearing main = null, secondary = null, squadron = null, airStrike = null;
        for (FireSource s : sources) {
            if (s.moduleUpgrade()) continue;
            PerBearing pb = sourceByBearing(s, coverage);
            switch (s.armament()) {
                case "main" -> main = main == null ? pb : main.max(pb);
                case "secondary" -> secondary = secondary == null ? pb : secondary.plus(pb);
                case "squadron" -> squadron = squadron == null ? pb : squadron.max(pb);
                case "airStrike" -> airStrike = airStrike == null ? pb : airStrike.max(pb);
                default -> {
                }
            }
        }
        PerBearing total = null;
        for (PerBearing p : new PerBearing[]{main, secondary, squadron, airStrike}) {
            if (p == null) continue;
            total = total == null ? p : total.plus(p);
        }
        return total;
    }

    /** Rust {@code secondary_fires_by_bearing}：只取 secondary 部分。 */
    private static PerBearing secondaryFiresByBearing(List<FireSource> sources, MountCoverage coverage) {
        PerBearing secondary = null;
        for (FireSource s : sources) {
            if (s.moduleUpgrade() || !"secondary".equals(s.armament())) continue;
            PerBearing pb = sourceByBearing(s, coverage);
            secondary = secondary == null ? pb : secondary.plus(pb);
        }
        return secondary;
    }

    // ── P5：鱼雷速率（torpedoes.rs 1107-1196 torpedo_rate_rows）────────────────────────

    private record Cadence(double salvosPerMinute, String consumable,
                           DerivedStat torpedoesOne, DerivedStat torpedoesStat,
                           DerivedStat damageOne, DerivedStat damageStat) {
    }

    private record BoosterCycle(double period, int salvos) {
        double rate() {
            return salvos / period;
        }
    }

    /**
     * 14 个 fish-rate 行（all-launchers 口径）：on-reload +（有则）ReloadBooster 周期 +
     * （有则）ReloadBuff 周期。Rust 的 one-target 口径要 bearing coverage（GameParams 无朝向数据），跳过。
     */
    private static void addTorpedoRateRows(List<DerivedRow> rows, Ship ship, Selection sel, ShipStats stats,
                                           GameParamsIndex index, ModifierBundle mods, MountCoverage coverage) {
        ShipStats.Torpedoes torps = stats.torpedoes();
        TorpedoLayout layout = TorpedoLayout.of(ship, sel);
        if (torps == null || layout == null || torps.reloadTime() == null || torps.reloadTime() <= 0) return;
        double reload = torps.reloadTime();

        var cadences = new ArrayList<Cadence>();
        cadences.add(new Cadence(60.0 / reload, null,
                DerivedStat.TorpedoesPerMinute, DerivedStat.TorpedoesPerMinuteAllLaunchers,
                DerivedStat.TorpedoDamagePerMinute, DerivedStat.TorpedoDamagePerMinuteAllLaunchers));

        if (index != null) {
            var facts = ConsumablesBuilder.facts(ship, index, mods);
            ConsumablesBuilder.ConsumableFact booster = null;
            for (var f : facts) {
                if ("torpedoReloader".equals(f.type())) {
                    booster = f;
                    break;
                }
            }
            if (booster != null) {
                Double torpedoReload = booster.effectFields().get("torpedoReloadTime");
                Double workTime = booster.workTime();
                if (torpedoReload != null && workTime != null && booster.reloadTime() != null
                        && !layout.loaderLimited()) {
                    BoosterCycle cycle = boosterCycle(reload, torpedoReload, workTime + booster.reloadTime());
                    cadences.add(new Cadence(60.0 * cycle.salvos() / cycle.period(), booster.type(),
                            DerivedStat.TorpedoesPerMinuteWithReloadBooster,
                            DerivedStat.TorpedoesPerMinuteWithReloadBoosterAllLaunchers,
                            DerivedStat.TorpedoDamagePerMinuteWithReloadBooster,
                            DerivedStat.TorpedoDamagePerMinuteWithReloadBoosterAllLaunchers));
                }
            }

            // ReloadBuff（torpedoes.rs:334-409）：buff → Modifier param 的首级 GTShotDelay < 1。
            for (var f : facts) {
                if (f.workTime() == null || f.reloadTime() == null) continue;
                String buffName = "ally".equals(f.targetTeam()) ? f.buffOnSelf() : f.buff();
                if (buffName == null || buffName.isBlank()) continue;
                Double factor = reloadBuffFactor(index, buffName, ship.species());
                if (factor == null || factor >= 1.0) continue;
                double period = f.workTime() + f.reloadTime();
                if (period <= 0.0) continue;
                double progress = f.reloadTime() + f.workTime() / factor;
                double salvosPerMin = 60.0 * progress / (period * reload);
                cadences.add(new Cadence(salvosPerMin, f.type(),
                        DerivedStat.TorpedoesPerMinuteWithReloadBuff,
                        DerivedStat.TorpedoesPerMinuteWithReloadBuffAllLaunchers,
                        DerivedStat.TorpedoDamagePerMinuteWithReloadBuff,
                        DerivedStat.TorpedoDamagePerMinuteWithReloadBuffAllLaunchers));
                break;
            }
        }

        Double oneTargetTubes = null;
        if (coverage != null) {
            PerBearing byBearing = layout.tubesPerReloadByBearing(coverage);
            if (byBearing != null) oneTargetTubes = byBearing.at(byBearing.best());
        }

        for (Cadence c : cadences) {
            if (oneTargetTubes != null) {
                rows.add(new DerivedRow(c.torpedoesOne(), null, oneTargetTubes * c.salvosPerMinute(),
                        DerivedUnit.TorpedoesPerMinute, c.consumable()));
            }
            rows.add(new DerivedRow(c.torpedoesStat(), null, layout.tubesPerReload() * c.salvosPerMinute(),
                    DerivedUnit.TorpedoesPerMinute, c.consumable()));
        }
        for (Cadence c : cadences) {
            if (oneTargetTubes != null) {
                double oneTpm = oneTargetTubes * c.salvosPerMinute();
                for (ShipStats.Torpedo t : torps.torpedoes()) {
                    if (t.damage() == null) continue;
                    rows.add(new DerivedRow(c.damageOne(), t.name(), oneTpm * t.damage(),
                            DerivedUnit.DamagePerMinute, c.consumable()));
                }
            }
            double tpm = layout.tubesPerReload() * c.salvosPerMinute();
            for (ShipStats.Torpedo t : torps.torpedoes()) {
                if (t.damage() == null) continue;
                rows.add(new DerivedRow(c.damageStat(), t.name(), tpm * t.damage(),
                        DerivedUnit.DamagePerMinute, c.consumable()));
            }
        }
    }

    /**
     * ReloadBuff 的 GTShotDelay 系数（torpedoes.rs:364-398 + provider.rs:754-793 + 217-284）：
     * buff → Modifier param；restrictions.subtype 空 = 全舰种；读首个 level 块的 GTShotDelay
     * （数字 = 全舰种同值；dict = 按 species）。无该 modifier / 不适用 / ≥1 → null。
     */
    static Double reloadBuffFactor(GameParamsIndex index, String buffName, String species) {
        if (index == null || buffName == null || species == null) return null;
        var param = index.byName(buffName);
        if (param == null) return null;
        Map<String, Object> fields = Fields.asMap(param.fields());
        if (fields == null) return null;

        Map<String, Object> restrictions = Fields.asMap(fields.get("restrictions"));
        if (restrictions != null) {
            List<Object> subtype = Fields.asList(restrictions.get("subtype"));
            if (subtype != null && !subtype.isEmpty()) {
                boolean applies = false;
                for (Object s : subtype) if (species.equals(s)) applies = true;
                if (!applies) return null;
            }
        }

        // lowest level_N block; fall back to single "modifier" block.
        Map<String, Object> block = null;
        int bestLevel = Integer.MAX_VALUE;
        for (var e : fields.entrySet()) {
            if (!e.getKey().startsWith("level_")) continue;
            int n;
            try {
                n = Integer.parseInt(e.getKey().substring("level_".length()));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (n >= bestLevel) continue;
            Map<String, Object> m = Fields.asMap(e.getValue());
            if (m == null) continue;
            bestLevel = n;
            block = m;
        }
        if (block == null) block = Fields.asMap(fields.get("modifier"));
        if (block == null) return null;

        Object value = block.get("GTShotDelay");
        if (value == null) return null;
        if (value instanceof Number n) return n.doubleValue();
        Map<String, Object> perSpecies = Fields.asMap(value);
        if (perSpecies == null) return null;
        Object v = perSpecies.get(species);
        if (v instanceof Number n) return n.doubleValue();
        return 1.0; // Rust read_species 缺列 → 1.0
    }

    /** Rust {@code ReloadBooster::cycle}（torpedoes.rs:296-327）。 */
    static BoosterCycle boosterCycle(double reload, double boosted, double ready) {
        BoosterCycle best = new BoosterCycle(reload, 1);
        if (boosted >= reload) return best;
        double after = Math.ceil(Math.max(ready - boosted, 0.0) / reload);
        var waiting = new BoosterCycle(boosted + after * reload, (int) after + 1);
        if (waiting.rate() > best.rate()) best = waiting;
        double before = Math.floor((ready - boosted) / reload);
        if (before >= 0.0 && (before + 1.0) * reload >= ready) {
            var atOnce = new BoosterCycle(ready, (int) before + 1);
            if (atOnce.rate() > best.rate()) best = atOnce;
        }
        return best;
    }

    /** Rust {@code (value * 100.0).round() / 100.0}（derived.rs:1211 percent 闭包）。 */
    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /** {@link #core} 的 4 参重载：stock 射程取 {@link StockRanges#fromStockCard(ShipStats)}。 */
    public static List<DerivedRow> core(Ship ship, Selection selection, ShipStats stats, ModifierBundle modifiers) {
        return core(ship, selection, stats, modifiers, StockRanges.fromStockCard(stats));
    }

    /** {@link #core} 的别名（5 参），方便后续扩展其它派生时保留调用点。 */
    public static List<DerivedRow> rows(Ship ship, Selection selection, ShipStats stats,
                                        ModifierBundle modifiers, StockRanges stockRanges) {
        return core(ship, selection, stats, modifiers, stockRanges);
    }

    /** {@link #core} 的别名（4 参）。 */
    public static List<DerivedRow> rows(Ship ship, Selection selection, ShipStats stats, ModifierBundle modifiers) {
        return core(ship, selection, stats, modifiers);
    }

    // ── main battery ────────────────────────────────────────────────────────────────────────

    /**
     * 选中主炮组件全部炮座的炮管数之和（{@code derived.rs:1317-1325} {@code main_battery_barrels}）。
     * 没有主炮组件或 guns 为空 → null（不出行）。numBarrels 逐个 {@code round()} 后求和
     * （Rust {@code num_barrels.map(|b| b.round() as u32)}）。
     *
     * <p>边界（严格 1:1 Rust）：Rust 的 {@code .sum()} 接收类型是 {@code Option<u32>}，走 Option 的
     * {@code Sum} 语义 —— 任一炮座 {@code numBarrels == null} 则整体 {@code None} → 整行不产出
     * （不是跳过该炮座）。只有全部炮座都有 numBarrels 才求和；空 guns 已在上面提前 null。
     * 已用 rustc 验证：{@code [Some(3), None, Some(2)] -> None}，{@code [] -> Some(0)}。</p>
     */
    private static Long mainBatteryBarrels(Components components, Selection selection) {
        Components.Artillery artillery = components.artillery(selection.artillery());
        if (artillery == null || artillery.guns().isEmpty()) return null;
        long barrels = 0;
        for (Components.Gun gun : artillery.guns()) {
            // 对齐 Rust Option<u32>::sum：任一 None → None（整行不产出）。
            if (gun.numBarrels() == null) return null;
            barrels += Math.round(gun.numBarrels());
        }
        return barrels;
    }

    /**
     * 每种弹种 qualifier 的单轮齐射伤害（{@code derived.rs:1288-1314} {@code main_battery_salvos}）。
     *
     * <p>弹种分组的 qualifier 取 {@code shell.ammo() != null ? ammo : name}
     * （{@code shell_qualifier}，model.rs:412-414），按 shells 首次出现顺序（LinkedHashMap）。
     * 每个 qualifying 炮座（{@code aiming_mounts}，mounts.rs:66-79：{@code hasTraverse()} 且
     * {@code numBarrels != null}）调用 {@link #mountSalvo}；全部炮座均为 null 时 salvo=0 → 该组
     * 不出行（{@code (salvo > 0.0).then(...)}）。</p>
     *
     * <p>与 Rust 的已知顺序差异：Rust 的 {@code aiming_mounts} 按 hardpoint 名排序；Java 的
     * {@link Components.Gun} 不带 hardpoint 名，只能按组件内数组顺序遍历。这里只做加法，
     * 结果等价（仅 f32 求和次序的末位差异，Java 用 double 更小）。</p>
     */
    private static List<Salvo> mainBatterySalvos(Components components, Selection selection, ShipStats stats) {
        ShipStats.Artillery artilleryStats = stats.artillery();
        if (artilleryStats == null) return List.of();

        LinkedHashMap<String, List<ShipStats.Shell>> kinds = new LinkedHashMap<>();
        for (ShipStats.Shell shell : artilleryStats.shells()) {
            String qualifier = shell.ammo() != null ? shell.ammo() : shell.name();
            kinds.computeIfAbsent(qualifier, key -> new ArrayList<>()).add(shell);
        }

        Components.Artillery artillery = components.artillery(selection.artillery());
        if (artillery == null) return List.of();

        List<Salvo> salvos = new ArrayList<>();
        for (Map.Entry<String, List<ShipStats.Shell>> kind : kinds.entrySet()) {
            double salvo = 0.0;
            for (Components.Gun gun : artillery.guns()) {
                if (!gun.hasTraverse() || gun.numBarrels() == null) continue;
                Double mount = mountSalvo(gun.ammo(), Math.round(gun.numBarrels()), kind.getValue());
                if (mount != null) salvo += mount;
            }
            if (salvo > 0.0) salvos.add(new Salvo(kind.getKey(), salvo));
        }
        return salvos;
    }

    /**
     * 一个炮座对一组弹种的齐射伤害（{@code derived.rs:1412-1417} {@code mount_salvo}）。
     *
     * <p>按 {@code ammo} 顺序逐个名字，在 {@code shells} 里找第一个同名弹（Rust {@code find}）；
     * 该弹的 {@code damage != null} 时返回 {@code barrels * damage}，否则继续下一个 ammo 名
     * （Rust {@code find_map} 的 {@code and_then} 语义）；都没有 → null（不是 0）。</p>
     *
     * @param ammo    炮座 ammoList（{@code Components.Gun.ammo()}）
     * @param barrels 该炮座管数（Rust 的 u32；Java 用 long 承接 Math.round）
     * @param shells  同 qualifier 组的弹（可能含 damage=null 的条目）
     * @return 齐射伤害；找不到可用弹 → null
     */
    public static Double mountSalvo(List<String> ammo, long barrels, List<ShipStats.Shell> shells) {
        if (ammo == null || shells == null) return null;
        for (String name : ammo) {
            ShipStats.Shell match = null;
            for (ShipStats.Shell shell : shells) {
                if (Objects.equals(shell.name(), name)) {
                    match = shell;
                    break;
                }
            }
            if (match != null && match.damage() != null) {
                return barrels * match.damage();
            }
        }
        return null;
    }

    /**
     * 主炮在 stock 射程处的散布椭圆（{@code derived.rs:1327-1336}
     * {@code main_battery_dispersion_at_stock_range}）。
     *
     * <p>前提：stock 主炮射程非空、{@code stats.artillery.range} 非空、选中主炮组件非空且
     * {@code guns[0]} 的散布曲线七字段齐全；否则 null（Rust {@code ?} 链）。
     * {@code profile.ellipse_at(stock_range)} 即 {@link Constants#dispersionEllipse}
     * （{@code ArtilleryDispersion::ellipse_at}，orchestration.rs:55-64；客户端 getEllipse，
     * md938aab1.py:209-228）：dist 先夹到 maxRange，垂直 = 水平 × clamped coeff。</p>
     */
    private static Constants.DispersionEllipse mainBatteryDispersionAtStockRange(
            Components components, Selection selection, ShipStats stats, ModifierBundle modifiers,
            StockRanges stockRanges) {
        Double stockRange = stockRanges.mainBatteryKm();
        if (stockRange == null) return null;
        ShipStats.Artillery artilleryStats = stats.artillery();
        if (artilleryStats == null || artilleryStats.range() == null) return null;
        Components.Artillery artillery = components.artillery(selection.artillery());
        if (artillery == null || artillery.guns().isEmpty()) return null;
        Constants.DispersionCurve curve = Constants.DispersionCurve.of(artillery.guns().get(0));
        if (curve == null) return null;
        return Constants.dispersionEllipse(curve, stockRange, artilleryStats.range(),
                modifiers.coef("GMIdealRadius"));
    }

    /**
     * 主炮 σ：{@code sigmaCount × fc.sigmaCountCoef × GMSigmaCount}
     * （{@code derived.rs:946-953}；{@code orchestration.rs:100-113} {@code artillery_sigma}）。
     * 选中火控且其组件存在才乘 {@code sigmaCountCoef}；否则（无火控槽/无该组件）按 1.0
     * （Rust {@code WITHOUT_FIRE_CONTROL = 1.0}）。主炮组件或 sigmaCount 缺省 → null。
     */
    private static Double mainBatterySigma(Components components, Selection selection, ModifierBundle modifiers) {
        Components.Artillery artillery = components.artillery(selection.artillery());
        if (artillery == null || artillery.sigmaCount() == null) return null;
        Components.FireControl fireControl = components.fireControl(selection.fireControl());
        double fcSigmaCoef = fireControl == null ? 1.0 : fireControl.sigmaCountCoef();
        return artillery.sigmaCount() * fcSigmaCoef * modifiers.coef("GMSigmaCount");
    }

    // ── secondaries ─────────────────────────────────────────────────────────────────────────

    /**
     * 副炮逐 mount 在 stock 副炮射程处的散布椭圆（{@code derived.rs:1340-1364}
     * {@code secondary_dispersion_at_stock_range}）。
     *
     * <p>需要 stock 副炮射程、{@code stats.secondaries}、选中 hull 的 ATBA 组件都存在（否则空列表）。
     * 按 {@code battery.mounts} 顺序，每个 mount 在 atba.guns 里找第一个 hardpoint 属于
     * {@code mount.hardpoints} 的 gun（Rust {@code find}；找到后不再看别的 gun），该 gun 的散布曲线
     * 齐全才产出；{@code battery.range} 为 null 时跳过（Rust 里 range 是必填 Km，Java 字段可空）。
     * 系数用 {@code modifiers.coef("GSIdealRadius")}。</p>
     */
    private static List<SecondaryDispersion> secondaryDispersionAtStockRange(
            Components components, Selection selection, ShipStats stats, ModifierBundle modifiers,
            StockRanges stockRanges) {
        Double stockRange = stockRanges.secondaryKm();
        ShipStats.Secondaries battery = stats.secondaries();
        if (stockRange == null || battery == null || battery.range() == null) return List.of();
        Components.Secondaries atba = components.secondaries(selection.hull());
        if (atba == null) return List.of();
        double idealRadiusCoef = modifiers.coef("GSIdealRadius");

        List<SecondaryDispersion> out = new ArrayList<>();
        for (ShipStats.SecondaryMount mount : battery.mounts()) {
            Components.SecondaryGun matched = null;
            for (Components.SecondaryGun gun : atba.guns()) {
                if (mount.hardpoints().contains(gun.hardpoint())) {
                    matched = gun;
                    break;
                }
            }
            if (matched == null) continue;
            Constants.DispersionCurve curve = Constants.DispersionCurve.of(matched.gun());
            if (curve == null) continue;
            out.add(new SecondaryDispersion(mount.label(),
                    Constants.dispersionEllipse(curve, stockRange, battery.range(), idealRadiusCoef)));
        }
        return out;
    }

    // ── torpedoes ───────────────────────────────────────────────────────────────────────────

    /**
     * 鱼雷管数：{@code stats.torpedoes.launchers} 的 {@code numBarrels} 之和（null 跳过）；
     * 仅 Σ &gt; 0 时输出 Count 行（{@code derived.rs:970-980}）。无 torpedoes 分段或和为 0 → null。
     */
    private static Long torpedoTubes(ShipStats stats) {
        ShipStats.Torpedoes torpedoes = stats.torpedoes();
        if (torpedoes == null) return null;
        long tubes = 0;
        for (ShipStats.Launcher launcher : torpedoes.launchers()) {
            if (launcher.numBarrels() != null) tubes += launcher.numBarrels();
        }
        return tubes > 0 ? tubes : null;
    }
}