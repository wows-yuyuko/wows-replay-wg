package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.MiniGameParams;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedStat;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 三个曾经不起作用的技能：消耗品装填、防火专家、飞机起火率。 */
class SkillTraitsTest {

    final GameParamsIndex index = MiniGameParams.index();
    final Ship ship = MiniGameParams.ship(index);

    @Test
    void consumablesReloadShortensEveryConsumableExceptTheExcludedOnes() {
        BuildEffects effects = MiniGameParams.skills(ship, index, "ConsumablesReload");
        assertTrue(effects.unknownModifiers().isEmpty(), effects.unknownModifiers().toString());

        Map<String, ShipVo.Consumable> cards = MiniGameParams.card(ship, index, effects).consumables().stream()
                .collect(Collectors.toMap(ShipVo.Consumable::type, Function.identity()));
        assertEquals(90.0, cards.get("rls").reloadTime(), 1e-9);
        assertEquals(18.0, cards.get("rls").preparationTime(), 1e-9);
        assertEquals(90.0, cards.get("smokeGenerator").reloadTime(), 1e-9);
        assertEquals(100.0, cards.get("regenCrew").reloadTime(), 1e-9);
        // 没有 <type>ReloadCoeff 的类型不受影响
        assertEquals(60.0, cards.get("subsEnergyFreeze").reloadTime(), 1e-9);
    }

    @Test
    void theExclusionListStaysOutOfTheEmittedSkill() {
        var options = OptionExtractor.extract(index);
        assertEquals(java.util.List.of("reloadFactor"),
                options.skillByKey().get("ConsumablesReload").modifiers().stream().map(m -> m.name()).toList());
    }

    @Test
    void firePreventionExpertMergesTwoFireZones() {
        BuildEffects none = MiniGameParams.skills(ship, index);
        BuildEffects expert = MiniGameParams.skills(ship, index, "DefenceFireProbability");
        assertFalse(none.mergesFireZones());
        assertTrue(expert.mergesFireZones());
        assertEquals(4.0, value(none, DerivedStat.FireZones, null), 1e-9);
        assertEquals(3.0, value(expert, DerivedStat.FireZones, null), 1e-9);
    }

    @Test
    void aircraftFireChanceIncludesTheSkillBonus() {
        BuildEffects none = MiniGameParams.skills(ship, index);
        BuildEffects skill = MiniGameParams.skills(ship, index, "HeFireProbabilityCv");
        assertEquals(7.0, value(none, DerivedStat.AircraftFireChance, "PXAF001_RocketPlane"), 1e-9);
        assertEquals(8.0, value(skill, DerivedStat.AircraftFireChance, "PXAF001_RocketPlane"), 1e-9);
        assertEquals(50.0, value(none, DerivedStat.AircraftFireChance, "PXAB001_BombPlane"), 1e-9);
        assertEquals(55.0, value(skill, DerivedStat.AircraftFireChance, "PXAB001_BombPlane"), 1e-9);
        assertEquals(value(none, DerivedStat.FiresPerMinuteAircraft, "PXAF001_RocketPlane") * 8 / 7,
                value(skill, DerivedStat.FiresPerMinuteAircraft, "PXAF001_RocketPlane"), 1e-9);
    }

    private double value(BuildEffects effects, DerivedStat stat, String qualifier) {
        return MiniGameParams.derived(ship, index, effects).stream()
                .filter(r -> r.stat() == stat && (qualifier == null || qualifier.equals(r.qualifier())))
                .findFirst().orElseThrow().value();
    }
}
