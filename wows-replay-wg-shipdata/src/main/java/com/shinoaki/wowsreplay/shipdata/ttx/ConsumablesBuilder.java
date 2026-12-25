package com.shinoaki.wowsreplay.shipdata.ttx;

import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 消耗品卡（P5）：{@code Ship.ShipAbilities} 的槽位 → {@link ShipVo.Consumable}（05 §3.1 的 19 个字段）。
 *
 * <p>对齐 Rust {@code ttx/consumables.rs} 的 {@code effective_consumable} + {@code orchestration.rs}
 * 的 {@code build_consumable_cards}（15.10 实测）。{@code build(ship, index, modifiers)} 会按
 * {@code effective_consumable} 折入 modifier bundle 的各类系数（reload/workTime/charges/…）。</p>
 *
 * <p>槽位遍历：{@code ShipAbilities} 的键（AbilitySlot0..4 / AbilitySpecial）按 {@code slot} 数值升序；
 * 槽内 {@code abils} 每一项是 {@code [AbilityParamName, variantName]} 的二元组。按能力名去重（Rust
 * {@code seen}）。</p>
 */
public final class ConsumablesBuilder {

    private ConsumablesBuilder() {
    }

    /** BigWorld distance → km：{@code BW_TO_BALLISTIC / KM_TO_M = 30 / 1000}（constants.rs:53）。 */
    private static final double BW_TO_KM = 30.0 / 1000.0;
    private static final double BW_TO_METERS = 30.0;

    /** {@code ship.shipAbilities} → 消耗品卡（顺序：slot 升序 → abils 顺序，按能力名去重）。 */
    public static List<ShipVo.Consumable> build(Ship ship, GameParamsIndex index) {
        return build(ship, index, ModifierBundle.identity());
    }

    /** 带 build 修改器的消耗品卡（Rust {@code effective_consumable(category, modifiers)}）。 */
    public static List<ShipVo.Consumable> build(Ship ship, GameParamsIndex index, ModifierBundle modifiers) {
        ModifierBundle mods = modifiers == null ? ModifierBundle.identity() : modifiers;
        var out = new ArrayList<ShipVo.Consumable>();
        Set<String> seenTypes = new HashSet<>(); // Rust seen：按 consumable 类型去重
        for (AbilityRef ref : abilityRefs(ship, index)) {
            var c = buildOne(ref.abilityName(), ref.variantName(), ref.slot(), ref.variant(), mods);
            if (c != null && seenTypes.add(c.type())) out.add(c);
        }
        return List.copyOf(out);
    }

    /**
     * 机载消耗品：Aircraft 的 {@code PlaneAbilities.AbilitySlotN.abils}，结构与 {@code ShipAbilities} 相同。
     * 没有 → 空列表。
     */
    public static List<ShipVo.Consumable> planeConsumables(Map<String, Object> aircraft, GameParamsIndex index) {
        var out = new ArrayList<ShipVo.Consumable>();
        for (AbilityRef ref : abilityRefs(Fields.asMap(aircraft.get("PlaneAbilities")), index)) {
            var c = buildOne(ref.abilityName(), ref.variantName(), ref.slot(), ref.variant(), ModifierBundle.identity());
            if (c != null) out.add(c);
        }
        return List.copyOf(out);
    }

    /**
     * 派生（torpedo rates 等）用的消耗品事实：effect 字段（含 {@code torpedoReloadTime}）与 buff 名。
     * 与 {@link #build} 同序、同去重。
     */
    public record ConsumableFact(String key, String type, Double reloadTime, Double workTime,
                                 Map<String, Double> effectFields, String buff, String buffOnSelf,
                                 String targetTeam) {
    }

    public static List<ConsumableFact> facts(Ship ship, GameParamsIndex index) {
        return facts(ship, index, ModifierBundle.identity());
    }

    public static List<ConsumableFact> facts(Ship ship, GameParamsIndex index, ModifierBundle modifiers) {
        ModifierBundle mods = modifiers == null ? ModifierBundle.identity() : modifiers;
        var out = new ArrayList<ConsumableFact>();
        Set<String> seenTypes = new HashSet<>();
        for (AbilityRef ref : abilityRefs(ship, index)) {
            var v = ref.variant();
            var c = buildOne(ref.abilityName(), ref.variantName(), ref.slot(), v, mods);
            if (c == null || !seenTypes.add(c.type())) continue;
            Map<String, Object> logic = Fields.asMap(v.get("logic"));
            Map<String, Object> tactical = Fields.asMap(v.get("tacticalParams"));
            out.add(new ConsumableFact(ref.abilityName(), c.type(), c.reloadTime(), c.workTime(),
                    effectFields(v),
                    stringField(v.get("buff"), logic == null ? null : logic.get("buff")),
                    stringField(v.get("buffOnSelf"), logic == null ? null : logic.get("buffOnSelf")),
                    tactical == null ? null : stringField(null, tactical.get("targetTeam"))));
        }
        return List.copyOf(out);
    }

    private record AbilityRef(String abilityName, String variantName, int slot, Map<String, Object> variant) {
    }

    /** ShipAbilities 槽位（slot 升序）→ [abilityName, variant] 解析；只做存在性解析，不做类型去重。 */
    private static List<AbilityRef> abilityRefs(Ship ship, GameParamsIndex index) {
        return abilityRefs(Fields.asMap(ship.fields().get("ShipAbilities")), index);
    }

    private static List<AbilityRef> abilityRefs(Map<String, Object> root, GameParamsIndex index) {
        if (root == null || root.isEmpty()) return List.of();

        record Slot(int slot, int order, List<Object> abils) {
        }
        var slots = new ArrayList<Slot>();
        int order = 0;
        for (var e : root.entrySet()) {
            Map<String, Object> slotMap = Fields.asMap(e.getValue());
            if (slotMap == null) continue;
            int slotNo = toInt(slotMap.get("slot"), order);
            List<Object> abils = Fields.asList(slotMap.get("abils"));
            slots.add(new Slot(slotNo, order++, abils == null ? List.of() : abils));
        }
        slots.sort(Comparator.comparingInt(Slot::slot).thenComparingInt(Slot::order));

        var out = new ArrayList<AbilityRef>();
        Set<String> seenAbilities = new HashSet<>();
        for (Slot slot : slots) {
            for (Object ab : slot.abils()) {
                List<Object> pair = Fields.asList(ab);
                if (pair == null || pair.size() < 2) continue;
                String abilityName = String.valueOf(pair.get(0));
                String variantName = String.valueOf(pair.get(1));
                if (!seenAbilities.add(abilityName)) continue;
                Param ability = index.byName(abilityName);
                if (ability == null) continue;
                Map<String, Object> variant = Fields.asMap(ability.fields().get(variantName));
                if (variant == null) continue;
                out.add(new AbilityRef(abilityName, variantName, slot.slot(), variant));
            }
        }
        return out;
    }

    private static ShipVo.Consumable buildOne(String abilityName, String variantName, int slot,
                                              Map<String, Object> v, ModifierBundle modifiers) {
        String type = v.get("consumableType") instanceof String s ? s : null;
        Double reloadTime = num(v.get("reloadTime"));
        if (type == null || reloadTime == null) return null;

        // ConsumableLifecycle: absent / 0 = COUNT_BASED; 1 = TIME_BASED.
        int lifeCycle = (int) Math.round(numOr(v.get("lifeCycleType"), 0));
        boolean timeBased = lifeCycle == 1;

        // effect_fields：根的数字字段 + logic 数字字段 + tacticalParams + logic.modifiers（依次覆盖）。
        var ef = effectFields(v);

        Double workTime = null;
        Integer charges = null;
        Double maxCapacity = null;
        Double minWorkTime = null;
        Double capacityRegen = null;
        if (!timeBased) {
            Double wt = num(v.get("workTime"));
            Double nc = num(v.get("numConsumables"));
            if (wt == null || nc == null) return null;
            workTime = wt;
            charges = (int) Math.round(nc); // -1 = 无限（契约约定）
        } else {
            Double mc = num(v.get("maxCapacity"));
            if (mc != null) {
                if (mc == -1.0) maxCapacity = -1.0;          // unlimited
                else if (mc >= 0.0) maxCapacity = mc;
                else return null;                            // undefined negative → Rust None (category dropped)
            } else maxCapacity = -1.0;                        // absent → Unlimited (default)
            minWorkTime = numOr(v.get("minWorkTime"), 10.0);
            capacityRegen = numOr(v.get("capacityRegenCoeff"), 0.0);
        }

        Double preparationTime = num(v.get("preparationTime"));

        // detection radius：hydrophoneWaveRadius(m) 优先，否则 distShip(BW) × 30。
        Double detectionRadius = ef.get("hydrophoneWaveRadius");
        if (detectionRadius == null && ef.get("distShip") != null) {
            detectionRadius = ef.get("distShip") * BW_TO_METERS;
        }

        Double regenerationHpSpeed = null, smokeRadius = null, smokeLifetime = null, fightersCount = null;
        Double callFightersRadius = null, callFightersTimeDelay = null, callFightersTimeFromHeaven = null;
        Double planeRegenerationRate = null;
        Double torpedoDetectionRadius = null, speedBoost = null, artilleryRangeCoeff = null, reloadCoeff = null;
        Double torpedoReloadTime = null, aaDamageCoeff = null, aaFlakCoeff = null;
        switch (type) {
            case "sonar" -> {
                Double dt = ef.get("distTorpedo");
                torpedoDetectionRadius = dt == null ? null : dt * BW_TO_METERS;
            }
            case "speedBoosters" -> speedBoost = ef.get("boostCoeff");
            case "scout" -> artilleryRangeCoeff = ef.get("artilleryDistCoeff");
            case "artilleryBoosters" -> reloadCoeff = ef.get("boostCoeff");
            case "weaponReloadBooster" -> reloadCoeff = ef.get("reloadBoostCoeff");
            case "torpedoReloader" -> torpedoReloadTime = ef.get("torpedoReloadTime");
            case "airDefenseDisp" -> {
                aaDamageCoeff = ef.get("areaDamageMultiplier");
                aaFlakCoeff = ef.get("bubbleDamageMultiplier");
            }
            case "regenCrew" -> {
                Double v0 = ef.get("regenerationHPSpeed");
                regenerationHpSpeed = v0 == null ? null : v0 * modifiers.coef("regenerationHPSpeed");
            }
            case "smokeGenerator" -> {
                Double lt = ef.get("lifeTime");
                smokeLifetime = lt == null ? null : modifiers.apply(lt, "smokeGeneratorLifeTime");
                Double r = ef.get("radius");
                smokeRadius = r == null ? null : modifiers.apply(r, "smokeScreenRadiusCoefficient") * BW_TO_KM;
            }
            case "planeSmokeGenerator" -> {
                Double lt = ef.get("lifeTime");
                smokeLifetime = lt == null ? null : modifiers.apply(lt, "planeSmokeGeneratorLifeTime");
            }
            case "regenerateHealth" -> {
                Double rr = ef.get("regenerationRate");
                planeRegenerationRate = rr == null ? null : modifiers.apply(rr, "planeRegenerationRate");
            }
            case "fighter" -> {
                Double fn = ef.get("fightersNum");
                fightersCount = fn == null ? null : modifiers.apply(fn, "extraFighterCount");
            }
            case "callFighters", "planeTacticalFighters" -> {
                Double r = ef.get("radius");
                callFightersRadius = r == null ? null : modifiers.apply(r, "callFightersRadiusCoeff") * BW_TO_KM;
                Double td = ef.get("timeDelayAttack");
                callFightersTimeDelay = td == null ? null : modifiers.apply(td, "callFightersTimeDelayAttack");
                Double tf = ef.get("timeFromHeaven");
                callFightersTimeFromHeaven = tf == null ? null : modifiers.apply(tf, "callFightersAppearDelay");
            }
            default -> {
            }
        }

        // ── P5：effective_consumable（consumables.rs:407-571）——把 build modifier 折进卡面值 ──
        String group = v.get("group") instanceof String gs ? gs : null;
        double reloadCoef = consumableReloadCoeff(modifiers, type, group);
        reloadTime = reloadTime * reloadCoef;
        if (preparationTime != null) preparationTime = preparationTime * reloadCoef;
        if (!timeBased) {
            workTime = workTime * consumableWorkTimeCoeff(modifiers, type, group);
            if (charges != null && charges >= 0) {
                double added = additionalConsumablesCount(modifiers, type)
                        + additionalConsumablesForGroup(modifiers, group);
                charges = (int) Math.max(0.0, Math.round(charges + added));
            }
        } else {
            if (maxCapacity != null && maxCapacity >= 0.0) {
                maxCapacity = maxCapacity * consumableCapacityCoeff(modifiers, type, group);
            }
            minWorkTime = minWorkTime * modifiers.coef("consumableMinimumWorkTimeCoeff");
            capacityRegen = capacityRegen * modifiers.coef("consumableCapacityRegenCoeff");
        }

        return new ShipVo.Consumable(abilityName, IdsKeys.consumableName(abilityName), type,
                reloadTime, workTime, preparationTime, charges, maxCapacity, minWorkTime, capacityRegen,
                detectionRadius, regenerationHpSpeed, smokeRadius, smokeLifetime, fightersCount,
                callFightersRadius, callFightersTimeDelay, callFightersTimeFromHeaven, planeRegenerationRate,
                group, slot, variantName, torpedoDetectionRadius, speedBoost, artilleryRangeCoeff, reloadCoeff,
                torpedoReloadTime, aaDamageCoeff, aaFlakCoeff, airSupport(ef), logicModifiers(v));
    }

    /** 呼叫飞机的消耗品（战斗机 / 支援机组 / 侦察中队）都带 {@code timeFromHeaven}；其他类型 → null。 */
    private static ShipVo.AirSupport airSupport(Map<String, Double> ef) {
        Double arrival = ef.get("timeFromHeaven");
        if (arrival == null) return null;
        Double radius = ef.get("radius");
        return new ShipVo.AirSupport(ef.get("fightersNum"), radius == null ? null : radius * BW_TO_KM,
                ef.get("timeDelayAttack"), arrival);
    }

    /** {@code logic.modifiers}：生效期间附加的加成（按名字排序，只收数值）；没有 → null。 */
    private static Map<String, Double> logicModifiers(Map<String, Object> v) {
        Map<String, Object> logic = Fields.asMap(v.get("logic"));
        Map<String, Object> raw = logic == null ? null : Fields.asMap(logic.get("modifiers"));
        if (raw == null) return null;
        var out = new TreeMap<String, Double>();
        putNumbers(out, raw);
        return out.isEmpty() ? null : out;
    }

    // ── P5：consumable modifier 系数（consumables.rs:80-156, 243-388）────────────

    /** 有 {@code <type>ReloadCoeff} 的消耗品类型；技能的 {@code reloadFactor} 也按这张表摊开。 */
    public static final List<String> CONSUMABLES_WITH_RELOAD_COEFFICIENTS = List.of(
            "artilleryBoosters", "torpedoReloader", "crashCrew", "airDefenseDisp", "scout", "fighter", "sonar",
            "rls", "smokeGenerator", "speedBoosters", "regenCrew", "healForsage", "regenerateHealth",
            "planeSmokeGenerator", "hydrophone", "submarineLocator", "activeManeuvering");
    private static final List<String> CONSUMABLES_WITH_WORK_TIME_COEFFICIENTS = List.of(
            "speedBoosters", "smokeGenerator", "scout", "crashCrew", "regenCrew", "airDefenseDisp", "sonar",
            "rls", "fighter", "regenerateHealth", "callFighters", "planeSmokeGenerator", "subsEnergyFreeze",
            "fastRudders", "submarineLocator", "planeTacticalFighters", "activeManeuvering");
    private static final List<String> CONSUMABLES_WITH_CAPACITY_COEFFICIENTS = List.of(
            "crashCrew", "regenCrew", "smokeGenerator", "planeSmokeGenerator", "speedBoosters", "sonar",
            "rls", "artilleryBoosters", "regenerateHealth", "subsEnergyFreeze", "scout", "fighter",
            "callFighters");
    private static final List<String> ADDITIONAL_CONSUMABLES_COUNT = List.of(
            "crashCrew", "regenCrew", "regenerateHealth", "callFighters", "scout", "torpedoReloader",
            "smokeGenerator", "planeTacticalFighters", "activeManeuvering");

    private static double consumableReloadCoeff(ModifierBundle mods, String type, String group) {
        double coeff = mods.coef("allConsumableReloadTime");
        if ("ship".equals(group)) coeff *= mods.coef("ConsumableReloadTime");
        else if ("squadron".equals(group)) coeff *= mods.coef("planeConsumableReloadTime");
        return CONSUMABLES_WITH_RELOAD_COEFFICIENTS.contains(type) ? coeff * mods.coef(type + "ReloadCoeff") : coeff;
    }

    private static double consumableWorkTimeCoeff(ModifierBundle mods, String type, String group) {
        double coeff = 1.0;
        if ("ship".equals(group)) coeff *= mods.coef("ConsumablesWorkTime");
        else if ("squadron".equals(group)) coeff *= mods.coef("planeConsumablesWorkTime");
        return CONSUMABLES_WITH_WORK_TIME_COEFFICIENTS.contains(type)
                ? coeff * mods.coef(type + "WorkTimeCoeff") : coeff;
    }

    private static double consumableCapacityCoeff(ModifierBundle mods, String type, String group) {
        double coeff = mods.coef("consumableCapacityCoeff");
        if ("ship".equals(group)) coeff *= mods.coef("shipConsumableCapacityCoeff");
        else if ("squadron".equals(group)) coeff *= mods.coef("squadronConsumableCapacityCoeff");
        return CONSUMABLES_WITH_CAPACITY_COEFFICIENTS.contains(type)
                ? coeff * mods.coef(type + "CapacityCoeff") : coeff;
    }

    private static double additionalConsumablesCount(ModifierBundle mods, String type) {
        if (!ADDITIONAL_CONSUMABLES_COUNT.contains(type)) return 0.0;
        return mods.bonus(type + "AdditionalConsumables");
    }

    private static double additionalConsumablesForGroup(ModifierBundle mods, String group) {
        if ("ship".equals(group)) return mods.bonus("additionalConsumables");
        if ("squadron".equals(group)) return mods.bonus("planeAdditionalConsumables");
        return 0.0;
    }

    // ── helpers ────────────────────────────────────────────────────────────

    /** effect_fields：根的数字字段 + logic 数字字段 + tacticalParams + logic.modifiers（依次覆盖）。 */
    private static Map<String, Double> effectFields(Map<String, Object> v) {
        var ef = new LinkedHashMap<String, Double>();
        putNumbers(ef, v);
        Map<String, Object> logic = Fields.asMap(v.get("logic"));
        putNumbers(ef, logic);
        putNumbers(ef, Fields.asMap(v.get("tacticalParams")));
        if (logic != null) putNumbers(ef, Fields.asMap(logic.get("modifiers")));
        return ef;
    }

    private static void putNumbers(Map<String, Double> ef, Map<String, Object> m) {
        if (m == null) return;
        for (var e : m.entrySet()) {
            if (e.getValue() instanceof Number n) ef.put(e.getKey(), n.doubleValue());
        }
    }

    private static String stringField(Object a, Object b) {
        if (a instanceof String s && !s.isEmpty()) return s;
        if (b instanceof String s && !s.isEmpty()) return s;
        return null;
    }

    private static Double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    private static double numOr(Object v, double def) {
        Double d = num(v);
        return d == null ? def : d;
    }

    private static int toInt(Object v, int def) {
        return v instanceof Number n ? (int) Math.round(n.doubleValue()) : def;
    }
}
