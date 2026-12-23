package com.shinoaki.wowsreplay.shipdata;

import com.shinoaki.wowsreplay.shipdata.build.Build;
import com.shinoaki.wowsreplay.shipdata.build.BuildEffects;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFormatException;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手写的一小份 GameParams：一艘 8 级巡洋舰和它用到的弹药、飞机、消耗品、舰长。
 * 用它的测试不需要 {@code temp/wows-data} 里的真实数据，任何机器上都会跑。
 *
 * <p>两种船体各挂各的主炮和鱼雷。主炮列表 A 在前，鱼雷列表 B 在前：
 * stock 船体 A 的鱼雷、B 船体的主炮都<b>不是</b>列表第一个。</p>
 */
public final class MiniGameParams {

    public static final String SHIP = "PXSC001_Mini";
    public static final String HULL_A = "PXUH001_HULL_A";
    public static final String HULL_B = "PXUH002_HULL_B";

    private MiniGameParams() {
    }

    public static GameParamsIndex index() {
        var root = new LinkedHashMap<String, Object>();
        put(root, 1, SHIP, "Ship", "Cruiser", ship());
        put(root, 2, "PXPA001_HE", "Projectile", "Artillery", map("ammoType", "HE", "alphaDamage", 2000.0,
                "bulletDiametr", 0.152, "burnProb", 0.12, "bulletSpeed", 900.0, "bulletMass", 50.0));
        put(root, 3, "PXPT001_Torpedo", "Projectile", "Torpedo", map("ammoType", "torpedo", "alphaDamage", 30000.0,
                "damage", 1000.0, "speed", 60.0, "maxDist", 300.0, "visibilityFactor", 1.2, "bulletDiametr", 0.533,
                "burnProb", 0.0, "uwCritical", 1.0));
        put(root, 4, "PXPR001_Rocket", "Projectile", "Rocket", map("ammoType", "HE", "burnProb", 0.07,
                "bulletDiametr", 0.127));
        put(root, 5, "PXPB001_Bomb", "Projectile", "Bomb", map("ammoType", "HE", "burnProb", 0.5,
                "bulletDiametr", 0.4));
        put(root, 6, "PXAF001_RocketPlane", "Aircraft", "Fighter", plane("PXPR001_Rocket"));
        put(root, 7, "PXAB001_BombPlane", "Aircraft", "Dive", plane("PXPB001_Bomb"));
        put(root, 8, "PXCY001_Radar", "Ability", null, map("Var", consumable("rls", "distShip", 300.0)));
        put(root, 9, "PXCY002_Regen", "Ability", null, map("Var", consumable("regenCrew", "regenerationHPSpeed", 0.005)));
        put(root, 10, "PXCY003_Smoke", "Ability", null, map("Var",
                consumable("smokeGenerator", "radius", 15.0, "lifeTime", 80.0)));
        put(root, 11, "PXCY004_Fighter", "Ability", null, map("Var", consumable("fighter", "fightersNum", 3.0)));
        put(root, 12, "PXCY005_Freeze", "Ability", null, map("Var", map("consumableType", "subsEnergyFreeze",
                "reloadTime", 60.0, "preparationTime", 10.0, "group", "ship", "lifeCycleType", 1L, "maxCapacity", 65.0)));
        put(root, 13, "PXW001_Captain", "Crew", null, map("Skills", map(
                "ConsumablesReload", skill(map("reloadFactor", 0.9,
                        "excludedConsumables", List.of("crashCrew", "regenCrew"))),
                "DefenceFireProbability", skill(map("burnProb", 0.9, "fireResistanceEnabled", true)),
                "HeFireProbabilityCv", skill(map("rocketBurnChanceBonus", 0.01, "bombBurnChanceBonus", 0.05)))));
        try {
            return GameParamsIndex.build(root, new ArrayList<>());
        } catch (GameParamsFormatException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Ship ship(GameParamsIndex index) {
        return ShipMapper.toShip(index.byName(SHIP), index, new Fields(new ArrayList<>()));
    }

    /** 每个槽位都有选项的 selection，只换船体。 */
    public static Selection withHull(Ship ship, String hull) {
        Selection stock = Selection.stock(ship);
        return new Selection(hull, stock.engine(), stock.artillery(), stock.torpedoes(), stock.fireControl());
    }

    public static BuildEffects skills(Ship ship, GameParamsIndex index, String... skills) {
        return BuildEffects.resolve(ship, new Build(Selection.stock(ship), List.of(), List.of(skills), List.of(),
                List.of(), false, 100), index);
    }

    public static ShipStats card(Ship ship, GameParamsIndex index, BuildEffects effects) {
        return Orchestrator.shipStats(ship, Selection.stock(ship), effects.bundle(), ship.tier(), index);
    }

    public static List<DerivedRow> derived(Ship ship, GameParamsIndex index, BuildEffects effects) {
        ShipStats stock = Orchestrator.shipStats(ship, index);
        return Derived.core(ship, Selection.stock(ship), card(ship, index, effects), effects.bundle(),
                Derived.StockRanges.fromStockCard(stock), index, effects.mergesFireZones(), null);
    }

    // ── 原始字段 ─────────────────────────────────────────────────────────

    private static Map<String, Object> ship() {
        var upgrades = map(
                HULL_A, upgrade("_Hull", "", map("hull", List.of("A_Hull"),
                        "artillery", List.of("A1_Artillery"), "torpedoes", List.of("A1_Torpedoes"))),
                HULL_B, upgrade("_Hull", HULL_A, map("hull", List.of("B_Hull"),
                        "artillery", List.of("B1_Artillery"), "torpedoes", List.of("B1_Torpedoes"))),
                "PXUE001_ENGINE", upgrade("_Engine", "", map("engine", List.of("A_Engine"))),
                "PXUS001_SUO", upgrade("_Suo", "", map("fireControl", List.of("A_FireControl"))),
                "PXUA001_GUN", upgrade("_Artillery", "", map("artillery", List.of("A1_Artillery", "B1_Artillery"))),
                "PXUT001_TORP", upgrade("_Torpedoes", "", map("torpedoes", List.of("B1_Torpedoes", "A1_Torpedoes"))),
                "PXUF001_ROCKETS", upgrade("_Fighter", "", map("fighter", List.of("A_Fighter"))),
                "PXUD001_BOMBS", upgrade("_DiveBomber", "", map("diveBomber", List.of("A_DiveBomber"))));
        var abilities = new LinkedHashMap<String, Object>();
        int slot = 0;
        for (String a : List.of("PXCY001_Radar", "PXCY002_Regen", "PXCY003_Smoke", "PXCY004_Fighter", "PXCY005_Freeze")) {
            abilities.put("AbilitySlot" + slot, map("slot", (long) slot, "abils", List.of(List.of(a, "Var"))));
            slot++;
        }
        return map("level", 8L, "group", "start", "ShipUpgradeInfo", upgrades, "ShipAbilities", abilities,
                "A_Hull", hull(30000.0), "B_Hull", hull(33000.0),
                "A_Engine", map("speedCoef", 0.0), "A_FireControl", map("maxDistCoef", 1.0, "sigmaCountCoef", 1.0),
                "A1_Artillery", artillery(6.5), "B1_Artillery", artillery(4.0),
                "A1_Torpedoes", torpedoes(44.0), "B1_Torpedoes", torpedoes(66.0),
                "A_Fighter", map("planes", List.of("PXAF001_RocketPlane")),
                "A_DiveBomber", map("planes", List.of("PXAB001_BombPlane")));
    }

    private static Map<String, Object> hull(double health) {
        var node = List.of(0.1, 0.003, 30.0); // [概率, 每秒伤害, 持续时间]
        return map("health", health, "maxSpeed", 33.0, "speedCoef", 1.0, "turningRadius", 700.0, "rudderTime", 8.0,
                "visibilityFactor", 11.0, "visibilityFactorByPlane", 7.0, "visibilityCoefFire", 2.0,
                "visibilityCoefGKInSmoke", 6.0, "burnNodes", List.of(node, node, node, node),
                "floodNodes", List.of(node, node));
    }

    private static Map<String, Object> artillery(double reload) {
        return map("maxDist", 15000.0, "sigmaCount", 2.0, "HP_XGM_1", map("shotDelay", reload,
                "rotationSpeed", List.of(8.0, 8.0), "numBarrels", 3L, "barrelDiameter", 0.152,
                "horizSector", List.of(-150.0, 150.0), "ammoList", List.of("PXPA001_HE"),
                "minRadius", 1.0, "idealRadius", 10.0, "idealDistance", 1000.0, "radiusOnZero", 0.2,
                "radiusOnDelim", 0.5, "radiusOnMax", 0.6, "delim", 0.5));
    }

    private static Map<String, Object> torpedoes(double reload) {
        return map("HP_XGT_1", map("shotDelay", reload, "rotationSpeed", List.of(25.0, 25.0), "numBarrels", 4L,
                "ammoSwitchCoeff", 0.2, "horizSector", List.of(30.0, 150.0), "ammoList", List.of("PXPT001_Torpedo")));
    }

    private static Map<String, Object> plane(String ordnance) {
        return map("bombName", ordnance, "numPlanesInSquadron", 6L, "attackerSize", 2L, "attackCount", 1L,
                "projectilesPerAttack", 4L, "attackCooldown", 10.0);
    }

    private static Map<String, Object> consumable(String type, Object... logic) {
        return map("consumableType", type, "reloadTime", 100.0, "preparationTime", 20.0, "workTime", 30.0,
                "numConsumables", 3L, "group", "ship", "logic", map(logic));
    }

    private static Map<String, Object> skill(Map<String, Object> modifiers) {
        return map("skillType", 1L, "canBeLearned", true, "isEpic", false, "modifiers", modifiers,
                "tier", map("Cruiser", 1L, "Destroyer", 1L, "AirCarrier", 1L, "Submarine", 1L, "Battleship", 1L,
                        "Auxiliary", 1L));
    }

    private static Map<String, Object> upgrade(String ucType, String prev, Map<String, Object> components) {
        return map("ucType", ucType, "prev", prev, "nextShips", List.of(), "components", components);
    }

    private static void put(Map<String, Object> root, long id, String name, String type, String species,
                            Map<String, Object> fields) {
        var typeinfo = map("type", type, "nation", "Common");
        if (species != null) typeinfo.put("species", species);
        fields.putAll(map("id", id, "index", name.substring(0, name.indexOf('_')), "name", name, "typeinfo", typeinfo));
        root.put(name, fields);
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) m.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return m;
    }
}
