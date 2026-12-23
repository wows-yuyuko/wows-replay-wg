package com.shinoaki.wowsreplay.shipdata.view;

import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedUnit;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.emit.View;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;
import com.shinoaki.wowsreplay.shipdata.ttx.TtxStat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code view} 模板生成（05 文档 §3.5；P4）。
 *
 * <p>输入 = 同一次 stock 计算的 {@link ShipStats} + 核心 {@link DerivedRow}；
 * 输出 = {@code sections → blocks → rows}。stock 卡与 P6 {@code calc} 共用本类。
 * 没有数据的 section / block / row 一律不生成（P5 的分区不输出假数据）。</p>
 *
 * <p>约定：</p>
 * <ul>
 *   <li>section key = 卡面分区（durability / mobility / underwaterMobility / armor / battery /
 *       artillery / secondaries / torpedoes / visibility）；</li>
 *   <li>block key = 分区内的展示块（main / gun / shells / mounts / derived）；</li>
 *   <li>row key = {@link TtxStat#name()}（有 qualifier 时追加 {@code .<qualifier>}）；
 *       derived 行前缀 {@code derived.}；同一 block 内唯一；</li>
 *   <li>labelKey / titleKey 是界面 i18n key（{@code datatools.ship.*}，不带 {@code @}）；
 *       带 qualifier 的行在 {@code labelArgs} 里给 {@code {"qualifier": <qualifier>}}；</li>
 *   <li>value 是未格式化数值（bool 格式为 Boolean），小数位由前端按 format 决定。</li>
 * </ul>
 */
public final class ViewBuilder {

    private ViewBuilder() {
    }

    /** 行级展示规格。format 只用 {@link ViewFormat} 的 wire 名。 */
    private record Spec(String section, String block, String format, String unit, Boolean positive) {
    }

    private static final List<String> SECTION_ORDER = List.of(
            "durability", "mobility", "underwaterMobility", "armor", "battery",
            "artillery", "secondaries", "torpedoes", "visibility", "fires", "flood", "antiAir", "consumables");

    /**
     * 由 stock 卡（{@link ShipStats}）与核心派生行构造 view。
     *
     * @param stats   卡面（可为 null → 空 view）
     * @param derived 派生行（可为 null → 无 derived block）
     */
    public static View build(ShipStats stats, List<DerivedRow> derived) {
        // section → block → rows（LinkedHashMap 保插入顺序，最后按 SECTION_ORDER / BLOCK_ORDER 稳定输出）
        var sections = new LinkedHashMap<String, LinkedHashMap<String, List<View.Row>>>();

        if (stats != null) {
            for (var row : stats.rows()) {
                TtxStat stat = TtxStat.valueOf(row.stat());
                Spec spec = specOf(stat);
                if (spec == null) continue; // 防御性兜底（51 个 TtxStat 全覆盖）
                Object value = convertValue(stat, row.value(), spec.format());
                add(sections, spec, stat.name(), row.qualifier(), labelKey(stat.name()), value);
            }
        }
        if (derived != null) {
            for (var row : derived) {
                Spec spec = derivedSpec(row.stat());
                if (spec == null) continue; // 防御性兜底（51 个 DerivedStat 全覆盖）
                var vo = row.toShipVo();
                add(sections, spec, "derived." + row.stat().name(), row.qualifier(),
                        labelKey(row.stat().name()), vo.value());
            }
        }

        var out = new ArrayList<View.Section>(sections.size());
        for (String sectionKey : SECTION_ORDER) {
            var blocks = sections.get(sectionKey);
            if (blocks == null || blocks.isEmpty()) continue;
            var outBlocks = new ArrayList<View.Block>();
            for (var e : blocks.entrySet()) {
                if (e.getValue().isEmpty()) continue;
                outBlocks.add(new View.Block(e.getKey(), blockTitle(sectionKey, e.getKey()), List.copyOf(e.getValue())));
            }
            if (!outBlocks.isEmpty()) out.add(new View.Section(sectionKey, List.copyOf(outBlocks)));
        }
        return new View(List.copyOf(out));
    }

    private static void add(Map<String, LinkedHashMap<String, List<View.Row>>> sections, Spec spec,
                            String keyBase, String qualifier, String labelKey, Object value) {
        var blocks = sections.computeIfAbsent(spec.section(), k -> new LinkedHashMap<>());
        var rows = blocks.computeIfAbsent(spec.block(), k -> new ArrayList<>());
        String rowKey = qualifier == null ? keyBase : keyBase + "." + sanitize(qualifier);
        Map<String, Object> args = qualifier == null ? null : Map.of("qualifier", qualifier);
        rows.add(new View.Row(rowKey, labelKey, args, value, spec.format(), spec.unit(), spec.positive()));
    }

    private static String sanitize(String q) {
        return q.replace(" ", "_");
    }

    /** i18n key：datatools.ship.labels.<camelCase(enum name)>。 */
    private static String labelKey(String enumName) {
        return "datatools.ship.labels." + Character.toLowerCase(enumName.charAt(0)) + enumName.substring(1);
    }

    private static String blockTitle(String section, String block) {
        return "datatools.ship.blocks." + switch (section + "/" + block) {
            case "artillery/main" -> "mainGuns";
            case "artillery/gun" -> "guns";
            case "artillery/shells" -> "shells";
            case "artillery/derived" -> "mainGunsDerived";
            case "secondaries/mounts" -> "secondaryMounts";
            case "secondaries/derived" -> "secondaryDerived";
            case "torpedoes/derived" -> "torpedoDerived";
            case "secondaries/main" -> "secondaries";
            case "torpedoes/main" -> "torpedoes";
            case "durability/main" -> "durability";
            case "mobility/main" -> "mobility";
            case "underwaterMobility/main" -> "underwaterMobility";
            case "armor/main" -> "armor";
            case "battery/main" -> "battery";
            case "visibility/main" -> "visibility";
            case "consumables/main" -> "consumables";
            case "consumables/derived" -> "consumablesDerived";
            case "fires/main" -> "fires";
            case "fires/aircraft" -> "firesAircraft";
            case "flood/main" -> "flood";
            case "antiAir/main" -> "antiAir";
            case "battery/derived" -> "batteryDerived";
            default -> block;
        };
    }

    /** BOOL 格式的 value 用 Boolean；回血速度从比例换成百分数（0.005 → 0.5）；其余保持数值。 */
    private static Object convertValue(TtxStat stat, Number value, String format) {
        if (ViewFormat.BOOL.wire().equals(format)) return value != null && value.intValue() != 0;
        if (stat == TtxStat.ConsumableRegenerationHpSpeed && value != null) return value.doubleValue() * 100.0;
        return value;
    }

    // ── TtxStat → 展示规格 ───────────────────────────────────────────────

    private static Spec specOf(TtxStat stat) {
        return switch (stat) {
            case Health -> new Spec("durability", "main", "int", "hp", true);
            case TorpedoProtection -> new Spec("durability", "main", "pct1", "%", true);
            case Speed -> new Spec("mobility", "main", "kn1", "kn", true);
            case TurningRadius -> new Spec("mobility", "main", "m0", "m", false);
            case RudderTime -> new Spec("mobility", "main", "sec2", "s", false);
            case PeriscopeSpeed -> new Spec("underwaterMobility", "main", "kn1", "kn", true);
            case SubmergedSpeed -> new Spec("underwaterMobility", "main", "kn1", "kn", true);
            case DivingPlaneShiftTime -> new Spec("underwaterMobility", "main", "sec2", "s", false);
            case DiveSpeed -> new Spec("underwaterMobility", "main", "dec2", "m/s", true);
            case ArmorMin, ArmorMax -> new Spec("armor", "main", "mm0", "mm", true);
            case BatteryCapacity -> new Spec("battery", "main", "sec1", "s", true);
            case BatteryRegeneration -> new Spec("battery", "main", "dec2", "s/s", true);
            case ArtilleryReloadTime -> new Spec("artillery", "main", "sec2", "s", false);
            case ArtilleryRange -> new Spec("artillery", "main", "km1", "km", true);
            case ArtilleryDispersion, ArtilleryDispersionVertical -> new Spec("artillery", "main", "m0", "m", false);
            case ArtilleryAmmoSwitchTime -> new Spec("artillery", "main", "sec2", "s", false);
            case GunCaliber -> new Spec("artillery", "gun", "mm0", "mm", null);
            case GunNumBarrels, GunNumGuns -> new Spec("artillery", "gun", "int", null, true);
            case GunRotationSpeed -> new Spec("artillery", "gun", "dec1", "deg/s", true);
            case GunRotationTime -> new Spec("artillery", "gun", "sec2", "s", false);
            case ShellDamage -> new Spec("artillery", "shells", "int", "hp", true);
            case ShellCaliber -> new Spec("artillery", "shells", "mm0", "mm", null);
            case ShellSpeed -> new Spec("artillery", "shells", "dec0", "m/s", true);
            case ShellPenetration -> new Spec("artillery", "shells", "mm0", "mm", true);
            case ShellBurnChance, ShellFloodChance -> new Spec("artillery", "shells", "pct1", "%", true);
            case ShellMaxAmmo -> new Spec("artillery", "shells", "int", null, true);
            case ShellDisabledUnderwater -> new Spec("artillery", "shells", "bool", null, null);
            case SecondaryRange -> new Spec("secondaries", "main", "km1", "km", true);
            case SecondaryReloadTime -> new Spec("secondaries", "mounts", "sec2", "s", false);
            case SecondaryDispersion, SecondaryDispersionVertical -> new Spec("secondaries", "mounts", "m0", "m", false);
            case SecondaryGunCaliber -> new Spec("secondaries", "mounts", "mm0", "mm", null);
            case SecondaryGunNumBarrels, SecondaryGunNumGuns -> new Spec("secondaries", "mounts", "int", null, true);
            case SecondaryGunRotationSpeed -> new Spec("secondaries", "mounts", "dec1", "deg/s", true);
            case SecondaryGunRotationTime -> new Spec("secondaries", "mounts", "sec2", "s", false);
            case SecondaryShellDamage -> new Spec("secondaries", "mounts", "int", "hp", true);
            case SecondaryShellCaliber -> new Spec("secondaries", "mounts", "mm0", "mm", null);
            case SecondaryShellSpeed -> new Spec("secondaries", "mounts", "dec0", "m/s", true);
            case SecondaryShellPenetration -> new Spec("secondaries", "mounts", "mm0", "mm", true);
            case SecondaryShellBurnChance, SecondaryShellFloodChance -> new Spec("secondaries", "mounts", "pct1", "%", true);
            case SecondaryShellMaxAmmo -> new Spec("secondaries", "mounts", "int", null, true);
            case TorpedoReloadTime -> new Spec("torpedoes", "main", "sec2", "s", false);
            case LauncherRotationSpeed -> new Spec("torpedoes", "main", "dec1", "deg/s", true);
            case LauncherRotationTime -> new Spec("torpedoes", "main", "sec2", "s", false);
            case LauncherNumBarrels -> new Spec("torpedoes", "main", "int", null, true);
            case TorpedoDamage -> new Spec("torpedoes", "main", "int", "hp", true);
            case TorpedoSpeed -> new Spec("torpedoes", "main", "kn1", "kn", true);
            case TorpedoRange -> new Spec("torpedoes", "main", "km1", "km", true);
            case TorpedoVisibility -> new Spec("torpedoes", "main", "km1", "km", false);
            case TorpedoDistanceOfMaxDamage -> new Spec("torpedoes", "main", "km1", "km", null);
            case TorpedoIsDamageIncreasing, TorpedoDisabledUnderwater -> new Spec("torpedoes", "main", "bool", null, null);
            case FireControlMaxDist -> new Spec("artillery", "main", "km1", "km", true);
            // consumables（P5 已产出 rows）
            case ConsumableReloadTime, ConsumablePreparationTime, ConsumableCallFightersTimeDelay,
                 ConsumableCallFightersTimeFromHeaven -> new Spec("consumables", "main", "sec1", "s", false);
            // maxCapacity 是计时型消耗品的总工作时间（秒）
            case ConsumableWorkTime, ConsumableSmokeLifetime, ConsumableMaxCapacity ->
                    new Spec("consumables", "main", "sec1", "s", true);
            case ConsumableCharges, ConsumableFightersCount -> new Spec("consumables", "main", "int", null, true);
            // detectionRadius 是米；烟雾和战斗机半径已换算成公里
            case ConsumableDetectionRadius -> new Spec("consumables", "main", "m0", "m", true);
            case ConsumableSmokeRadius, ConsumableCallFightersRadius ->
                    new Spec("consumables", "main", "km2", "km", true);
            // 每秒回复最大血量的比例，见 convertValue
            case ConsumableRegenerationHpSpeed -> new Spec("consumables", "main", "dec2", "%/s", true);
            case ConsumablePlaneRegenerationRate -> new Spec("consumables", "main", "ratio", "ratio", true);
            case SeaDetection, SeaDetectionOnFire, AirDetection, AirDetectionOnFire, DetectionInSmoke,
                 MainGunRangeDetection, SecondaryRangeDetection, PeriscopeDepthDetection ->
                    new Spec("visibility", "main", "km2", "km", false);
        };
    }

    /** derived 的展示规格（P5 后 51 项全覆盖；null 只作防御性兜底）。 */
    private static Spec derivedSpec(DerivedStat stat) {
        return switch (stat) {
            case MainBatteryBarrels -> new Spec("artillery", "derived", "int", "count", true);
            case MainBatterySalvoDamage -> new Spec("artillery", "derived", "int", "hp", true);
            case MainBatteryDamagePerMinute -> new Spec("artillery", "derived", "int", "hp/min", true);
            case MainBatteryDispersionAtStockRange -> new Spec("artillery", "derived", "m0", "m", false);
            case MainBatteryVerticalDispersionAtStockRange -> new Spec("artillery", "derived", "m0", "m", false);
            case MainBatterySigma -> new Spec("artillery", "derived", "ratio", "ratio", true);
            case SecondaryDispersionAtStockRange -> new Spec("secondaries", "derived", "m0", "m", false);
            case SecondaryVerticalDispersionAtStockRange -> new Spec("secondaries", "derived", "m0", "m", false);
            case TorpedoTubes -> new Spec("torpedoes", "derived", "int", "count", true);
            // P5 已实现：消耗品总时长 / 电池 / 起火进水
            case ConsumableAllChargesTime -> new Spec("consumables", "derived", "sec1", "s", null);
            case BatteryRechargeTime -> new Spec("battery", "derived", "sec1", "s", false);
            case FiresPerMinuteTotalAllMounts, FiresPerMinuteSecondaryAllMounts ->
                    new Spec("fires", "main", "dec1", "fires/min", true);
            case FiresPerMinuteAircraft -> new Spec("fires", "aircraft", "dec1", "fires/min", true);
            case AircraftFireChance -> new Spec("fires", "aircraft", "pct1", "%", true);
            case TorpedoesPerMinuteAllLaunchers, TorpedoesPerMinuteWithReloadBoosterAllLaunchers,
                 TorpedoesPerMinuteWithReloadBuffAllLaunchers ->
                    new Spec("torpedoes", "derived", "dec1", "torpedoes/min", true);
            case TorpedoDamagePerMinuteAllLaunchers, TorpedoDamagePerMinuteWithReloadBoosterAllLaunchers,
                 TorpedoDamagePerMinuteWithReloadBuffAllLaunchers ->
                    new Spec("torpedoes", "derived", "dec0", "hp/min", true);
            // P5 by-bearing（需 SPI HullHardpointFacings；无 SPI 时这些行不存在）
            case FiresPerMinuteTotal, FiresPerMinuteMainBattery, FiresPerMinuteSecondary,
                 FiresPerMinuteSecondaryGroup ->
                    new Spec("fires", "main", "dec1", "fires/min", true);
            case TorpedoesPerMinute, TorpedoesPerMinuteWithReloadBooster, TorpedoesPerMinuteWithReloadBuff ->
                    new Spec("torpedoes", "derived", "dec1", "torpedoes/min", true);
            case TorpedoDamagePerMinute, TorpedoDamagePerMinuteWithReloadBooster,
                 TorpedoDamagePerMinuteWithReloadBuff ->
                    new Spec("torpedoes", "derived", "dec0", "hp/min", true);
            case FireChanceReduction -> new Spec("fires", "main", "pct1", "%", true);
            case FireZones -> new Spec("fires", "main", "int", "count", false);
            case FireDuration -> new Spec("fires", "main", "sec1", "s", false);
            case FloodDuration -> new Spec("flood", "main", "sec1", "s", false);
            case FireDamagePerSecond -> new Spec("fires", "main", "pct1", "%", false);
            case FireDamage -> new Spec("fires", "main", "int", "hp", false);
            case FloodDamagePerSecond -> new Spec("flood", "main", "pct1", "%", false);
            case FloodDamage -> new Spec("flood", "main", "int", "hp", false);
            // P5 AA（12）
            case AaShortDps, AaMediumDps, AaLongDps -> new Spec("antiAir", "main", "dec0", "hp/s", true);
            case AaShortRange, AaMediumRange, AaLongRange -> new Spec("antiAir", "main", "km2", "km", true);
            case AaShortMounts, AaMediumMounts, AaLongMounts -> new Spec("antiAir", "main", "int", "count", null);
            case AaFlakCount -> new Spec("antiAir", "main", "int", "count", true);
            case AaFlakDamage, AaRating -> new Spec("antiAir", "main", "int", "hp", true);
            default -> null; // 防御性兜底（51 项均已覆盖）
        };
    }

    /**
     * 按 derived 的单位给出 format（P6 若扩展 derived 时可用）。
     * 这里仅作公开静态工具，当前核心 9 项用 {@link #derivedSpec} 的显式格式。
     */
    public static String formatForUnit(DerivedUnit unit) {
        if (unit == null) return ViewFormat.DEC1.wire();
        return switch (unit) {
            case Count -> ViewFormat.INT.wire();
            case Hp -> ViewFormat.INT.wire();
            case DamagePerMinute, DamagePerSecond, FiresPerMinute, TorpedoesPerMinute -> ViewFormat.DEC1.wire();
            case Meters -> ViewFormat.M0.wire();
            case Seconds -> ViewFormat.SEC1.wire();
            case Percent -> ViewFormat.PCT1.wire();
            case Ratio -> ViewFormat.RATIO.wire();
            case Km -> ViewFormat.KM1.wire();
        };
    }
}
