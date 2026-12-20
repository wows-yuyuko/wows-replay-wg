package com.shinoaki.wowsreplay.shipdata.model;

import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFormatException;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.gameparams.RawParamMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.RawObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fields 取值/告警 + RawParamMapper 未知类型 + IdsKeys 规则。 */
class FieldsAndIdsKeysTest {

    @Test
    void fieldsReadsValuesAndWarnsOnTypeMismatch() {
        var warns = new ArrayList<String>();
        var f = new Fields(warns);
        var m = new LinkedHashMap<String, Object>();
        m.put("s", "abc");
        m.put("n", 42L);
        m.put("d", 2.5);
        m.put("b", true);
        m.put("bad", 99L);
        m.put("tuple", new com.shinoaki.wowsreplay.shipdata.pickle.Tuple(List.of("x", 1L)));

        assertEquals("abc", f.str(m, "s"));
        assertEquals(42L, f.l64(m, "n"));
        assertEquals(2.5, f.f64(m, "d"));
        assertEquals(true, f.bool(m, "b", false));
        assertEquals(List.of("x"), f.strList(m, "tuple"));
        assertEquals(1, warns.size(), warns.toString());

        assertNull(f.str(m, "bad"));
        assertTrue(warns.getLast().contains("bad") && warns.getLast().contains("str"));
        assertEquals(7L, f.l64(m, "missing", 7L));
        assertNull(f.map(m, "missing"));
        assertNull(f.list(m, "missing"));
    }

    @Test
    void rawParamMapperHandlesUnknownTypeAndNoiseFields() throws GameParamsFormatException {
        var raw = new RawObject("GPData");
        raw.fields().put("id", 123L);
        raw.fields().put("index", "XXXX");
        raw.fields().put("name", "XXXX_Name");
        raw.fields().put("Cameras", "noise");
        raw.fields().put("DockCamera", "noise");
        raw.fields().put("UnderwaterCamera", "noise");
        raw.fields().put("damageDistribution", List.of());
        raw.fields().put("salvoParams", List.of());
        var ti = new RawObject("TypeInfo");
        ti.fields().put("type", "Nonsense");
        ti.fields().put("species", "?");
        ti.fields().put("nation", "?");
        raw.fields().put("typeinfo", ti);

        var warns = new ArrayList<String>();
        var f = new Fields(warns);
        Param p = RawParamMapper.toParam("XXXX_Name", raw, f);
        assertEquals(123L, p.id());
        assertEquals("XXXX", p.index());
        assertEquals("XXXX_Name", p.name());
        assertEquals(ParamType.OTHER, p.type());
        assertEquals("?", p.species());
        for (String noise : RawParamMapper.NOISE_FIELDS) {
            assertFalse(p.fields().containsKey(noise), "noise kept: " + noise);
        }
        assertTrue(p.fields().containsKey("typeinfo"));
        assertTrue(warns.isEmpty(), warns.toString());

        var base = new LinkedHashMap<String, Object>();
        base.put("XXXX_Name", raw);
        var index = GameParamsIndex.build(base, warns);
        assertEquals(1, index.size());
        assertNotNull(index.byId(123L));
        assertNotNull(index.byIndex("XXXX"));
        assertNotNull(index.byName("XXXX_Name"));
        assertEquals(Map.of("Nonsense", 1), index.typeCounts());
        assertEquals(Map.of("Nonsense", 1), index.unmappedTypeCounts());

        assertThrowsFormat(raw);
    }

    private void assertThrowsFormat(Object raw) {
        var f = new Fields(new ArrayList<>());
        org.junit.jupiter.api.Assertions.assertThrows(GameParamsFormatException.class,
                () -> RawParamMapper.toParam("bad", "not a dict", f));
    }

    @Test
    void idsKeysFollowDocRules() {
        assertEquals("@IDS_PZSC719", IdsKeys.ship("PZSC719"));
        assertEquals("@IDS_PZUH819_HULL_TIANJIN", IdsKeys.unit("PZUH819_Hull_Tianjin"));
        assertEquals("@IDS_TITLE_PCM086_AUTONOMY_MOD_II",
                IdsKeys.modernizationName("PCM086_Autonomy_Mod_II"));
        assertEquals("@IDS_DESC_PCM086_AUTONOMY_MOD_II",
                IdsKeys.modernizationDesc("PCM086_Autonomy_Mod_II"));
        assertEquals("@IDS_DOCK_CONSUME_TITLE_PCY001", IdsKeys.consumableName("PCY001"));
        assertEquals("@IDS_DOCK_CONSUME_DESCRIPTION_PCY001", IdsKeys.consumableDesc("PCY001"));
        assertEquals("@IDS_SKILL_HE_FIRE_PROBABILITY", IdsKeys.skillName("HeFireProbability"));
        assertEquals("@IDS_SKILL_HEFIREPROBABILITY", IdsKeys.skillNameAlt("HeFireProbability"));
        assertEquals("@IDS_SKILL_DESC_HE_FIRE_PROBABILITY", IdsKeys.skillDesc("HeFireProbability"));
        assertEquals("HE_FIRE_PROBABILITY", IdsKeys.upperSnake("HeFireProbability"));
        assertEquals("AA_DAMAGE_CONSTANT_BONUS", IdsKeys.upperSnake("AaDamageConstantBonus"));
    }
}
