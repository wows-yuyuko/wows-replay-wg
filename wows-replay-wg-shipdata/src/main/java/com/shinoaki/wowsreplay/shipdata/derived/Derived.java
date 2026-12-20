package com.shinoaki.wowsreplay.shipdata.derived;

import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.ttx.Components;
import com.shinoaki.wowsreplay.shipdata.ttx.ComponentsFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.Constants;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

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
 * （该行不输出），不补 0 或默认值。着火/进水/防空/鱼雷每分钟等 P5 派生不在本类。</p>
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
        if (stats == null) return List.of();
        Selection sel = selection == null ? new Selection(null, null, null, null, null) : selection;
        ModifierBundle mods = modifiers == null ? ModifierBundle.identity() : modifiers;
        StockRanges ranges = stockRanges == null ? StockRanges.fromStockCard(stats) : stockRanges;
        Components components = ComponentsFactory.build(ship);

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

        return rows;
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
