package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ArmorFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.ArtilleryFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.BatteryFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.DurabilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.MobilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.SecondariesFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.TorpedoesFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.UnderwaterMobilityFactory;
import com.shinoaki.wowsreplay.shipdata.ttx.factories.VisibilityFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * TTX 总装配（移植 wows-toolkit {@code ttx/orchestration.rs} 的 {@code ship_stats_with}）。
 *
 * <p>给定 {@link Ship} + {@link Selection} + {@link ModifierBundle}，用 {@link ComponentsFactory}
 * 构建组件快照，再按分区调用 factories，得到 {@link ShipStats}。缺失组件 → 该分段 null（不编造值）。</p>
 *
 * <p>P2 仅 stock 卡（{@link ModifierBundle#identity()} + {@link Selection#stock(Ship)}）；P3 的
 * BuildEffects 只要传入非 identity 的 bundle 即可复用同一条装配链；consumables 走 {@link ConsumablesBuilder}。</p>
 */
public final class Orchestrator {

    /** 无火控升级时的射程系数（PreprocessedFireControl.py:7; FactoryArtillery.py:42）。 */
    private static final double NO_FIRE_CONTROL_COEF = 1.0;

    /** 无火控升级时的 σ 系数（orchestration.rs artillery_sigma 的 WITHOUT_FIRE_CONTROL）。 */
    private static final double WITHOUT_FIRE_CONTROL_SIGMA_COEF = 1.0;

    private Orchestrator() {
    }

    /** stock 卡（stock selection + identity modifier bundle）。 */
    public static ShipStats shipStats(Ship ship, GameParamsIndex index) {
        return shipStats(ship, Selection.stock(ship), ModifierBundle.identity(), ship.tier(), index);
    }

    /** stock 卡的别名（与 Rust {@code ship_stats_stock} 对应）。 */
    public static ShipStats stock(Ship ship, GameParamsIndex index) {
        return shipStats(ship, index);
    }

    /** 指定 selection 与 modifier bundle（level = ship.tier()）。 */
    public static ShipStats shipStats(Ship ship, Selection selection, ModifierBundle modifiers, GameParamsIndex index) {
        return shipStats(ship, selection, modifiers, ship.tier(), index);
    }

    /** 总装配入口（对齐 {@code ship_stats_with}）。 */
    public static ShipStats shipStats(Ship ship, Selection selection, ModifierBundle modifiers, int level,
                                      GameParamsIndex index) {
        Components components = ComponentsFactory.build(ship);

        Components.Hull hull = selection.hull() == null ? null : components.hull(selection.hull());
        Components.Engine engine = selection.engine() == null ? null : components.engine(selection.engine());

        ShipStats.Durability durability = hull == null ? null
                : DurabilityFactory.durability(hull, level, modifiers);
        ShipStats.Mobility mobility = hull == null ? null
                : MobilityFactory.mobility(hull, engine, modifiers);
        ShipStats.UnderwaterMobility underwaterMobility = hull == null ? null
                : UnderwaterMobilityFactory.underwaterMobility(hull, modifiers);
        ShipStats.Battery battery = hull == null ? null : BatteryFactory.battery(hull, modifiers);

        // Fire-control maxDistCoef feeds main-battery range; default 1.0 when no FC is selected.
        double fcCoef = NO_FIRE_CONTROL_COEF;
        if (selection.fireControl() != null) {
            Double f = components.fireControlMaxDistCoef(selection.fireControl());
            if (f != null) fcCoef = f;
        }

        ShipStats.Artillery artillery = null;
        if (selection.artillery() != null) {
            Components.Artillery arty = components.artillery(selection.artillery());
            if (arty != null) {
                artillery = ArtilleryFactory.artillery(arty, fcCoef, level, index, modifiers);
            }
        }

        ShipStats.Secondaries secondaries = null;
        if (selection.hull() != null) {
            Components.Secondaries atba = components.secondaries(selection.hull());
            if (atba != null) {
                secondaries = SecondariesFactory.secondaries(atba, level, index, modifiers);
            }
        }

        ShipStats.Torpedoes torpedoes = null;
        if (selection.torpedoes() != null) {
            List<Components.TorpedoLauncher> launchers = components.torpedoes(selection.torpedoes());
            if (launchers != null) {
                torpedoes = TorpedoesFactory.torpedoes(launchers, index, modifiers);
            }
        }

        // Armor: the selected hull's plate map plus the main-battery mount armor maps.
        ShipStats.Armor armor = null;
        if (selection.hull() != null && hull != null) {
            List<Map<Long, Double>> artilleryArmor = new ArrayList<>();
            if (selection.artillery() != null) {
                Components.Artillery arty = components.artillery(selection.artillery());
                if (arty != null) {
                    for (Components.Gun gun : arty.guns()) {
                        if (gun.armor() != null && !gun.armor().isEmpty()) artilleryArmor.add(gun.armor());
                    }
                }
            }
            armor = ArmorFactory.armor(hull.armor(), artilleryArmor);
        }

        // has_big_gun: main battery present and its first gun's barrel diameter >= 0.149 m.
        boolean hasBigGunArtillery = false;
        if (selection.artillery() != null) {
            Components.Artillery arty = components.artillery(selection.artillery());
            if (arty != null && !arty.guns().isEmpty() && arty.guns().get(0).barrelDiameter() != null) {
                hasBigGunArtillery = arty.guns().get(0).barrelDiameter() >= Constants.SMALL_SHELL_MAX_DIAMETER_M;
            }
        }

        Double mgMaxDistKm = artillery == null ? null : artillery.range();
        Double atbaMaxDistKm = secondaries == null ? null : secondaries.range();
        ShipStats.Visibility visibility = hull == null ? null
                : VisibilityFactory.visibility(hull, hasBigGunArtillery, mgMaxDistKm, atbaMaxDistKm, modifiers);

        // Fire control has no standalone card (its coefficient folds into artillery range).
        // Consumable cards: P5（effective_consumable 已按 modifiers 折叠）。
        List<ShipVo.Consumable> consumables = ConsumablesBuilder.build(ship, index, modifiers);
        return new ShipStats(durability, mobility, underwaterMobility, armor, battery, artillery, secondaries,
                torpedoes, null, visibility, consumables);
    }

    /**
     * 主炮散布椭圆参数（对齐 orchestration.rs {@code artillery_dispersion}）：first gun 的曲线 +
     * FC 调整后的最大射程 + GMIdealRadius coefficient。无主炮 / 无曲线 → null。
     */
    public record ArtilleryDispersion(Constants.DispersionCurve curve, double maxRangeKm, double idealRadiusCoef) {
        public Constants.DispersionEllipse ellipseAt(double distKm) {
            return Constants.dispersionEllipse(curve, distKm, maxRangeKm, idealRadiusCoef);
        }

        public Constants.DispersionEllipse atMaxRange() {
            return ellipseAt(maxRangeKm);
        }
    }

    /** 对齐 orchestration.rs {@code artillery_dispersion}。 */
    public static ArtilleryDispersion artilleryDispersion(Ship ship, Selection selection, ModifierBundle modifiers) {
        Components components = ComponentsFactory.build(ship);
        if (selection == null || selection.artillery() == null) return null;
        Components.Artillery arty = components.artillery(selection.artillery());
        if (arty == null || arty.guns().isEmpty()) return null;
        Constants.DispersionCurve curve = Constants.DispersionCurve.of(arty.guns().get(0));
        if (curve == null) return null;
        double fcCoef = NO_FIRE_CONTROL_COEF;
        if (selection.fireControl() != null) {
            Double f = components.fireControlMaxDistCoef(selection.fireControl());
            if (f != null) fcCoef = f;
        }
        double rangeKm = rangeKm(arty, fcCoef, modifiers);
        if (Double.isNaN(rangeKm)) return null;
        return new ArtilleryDispersion(curve, rangeKm, modifiers.coef("GMIdealRadius"));
    }

    /** 对齐 orchestration.rs {@code artillery_sigma}：sigmaCount × fc.sigmaCountCoef × GMSigmaCount。 */
    public static Double artillerySigma(Ship ship, Selection selection, ModifierBundle modifiers) {
        Components components = ComponentsFactory.build(ship);
        if (selection == null || selection.artillery() == null) return null;
        Components.Artillery arty = components.artillery(selection.artillery());
        if (arty == null || arty.sigmaCount() == null) return null;
        double fcCoef = WITHOUT_FIRE_CONTROL_SIGMA_COEF;
        if (selection.fireControl() != null) {
            Components.FireControl fc = components.fireControl(selection.fireControl());
            if (fc != null) fcCoef = fc.sigmaCountCoef();
        }
        return arty.sigmaCount() * fcCoef * modifiers.coef("GMSigmaCount");
    }

    /** 主炮射程（km），与 {@code factories::artillery_range_km} 同一公式；无 maxDist 返回 NaN。 */
    private static double rangeKm(Components.Artillery arty, double fcMaxDistCoef, ModifierBundle modifiers) {
        if (arty.maxDist() == null) return Double.NaN;
        double range = (arty.maxDist() / Constants.KM_TO_M) * fcMaxDistCoef * modifiers.coef("GMMaxDist");
        Double cap = modifiers.cap("GMMaxDistAbsoluteCap");
        if (cap != null) range = Math.min(range, cap / Constants.KM_TO_M);
        return range;
    }
}
