package com.shinoaki.wowsreplay.shipdata.view;

import com.shinoaki.wowsreplay.shipdata.MiniGameParams;
import com.shinoaki.wowsreplay.shipdata.emit.View;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 展示层的单位、精度和「越大越好」方向。 */
class ViewBuilderTest {

    static final Map<String, View.Row> ROWS = new LinkedHashMap<>();

    @BeforeAll
    static void build() {
        GameParamsIndex index = MiniGameParams.index();
        View view = ViewBuilder.build(Orchestrator.shipStats(MiniGameParams.ship(index), index), null);
        for (var section : view.sections()) {
            for (var block : section.blocks()) {
                for (var row : block.rows()) ROWS.put(row.key(), row);
            }
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            // 公里值不能按整数米显示：0.45 会变成 "0 m"
            "ConsumableSmokeRadius.smokeGenerator, 0.45, km2, km, true",
            // 0.005 = 每秒 0.5% 最大血量
            "ConsumableRegenerationHpSpeed.regenCrew, 0.5, dec2, %/s, true",
            // 计时型消耗品的容量是秒，不是米
            "ConsumableMaxCapacity.subsEnergyFreeze, 65, sec1, s, true",
            "ConsumableDetectionRadius.rls, 9000, m0, m, true",
            "ConsumableFightersCount.fighter, 3, int, null, true",
            "ConsumableReloadTime.rls, 100, sec1, s, false",
            "ConsumablePreparationTime.rls, 20, sec1, s, false",
            "ConsumableWorkTime.rls, 30, sec1, s, true",
            "ConsumableSmokeLifetime.smokeGenerator, 80, sec1, s, true",
            "GunCaliber, 152, mm0, mm, null",
    })
    void row(String key, double value, String format, String unit, Boolean positive) {
        View.Row row = ROWS.get(key);
        assertNotNull(row, () -> key + " not in " + ROWS.keySet());
        assertEquals(value, ((Number) row.value()).doubleValue(), 1e-6, key);
        assertEquals(format, row.format(), key);
        assertEquals(unit, row.unit(), key);
        assertEquals(positive, row.positive(), key);
    }

    /** 射程越远越好，被发现距离越近越好。 */
    @Test
    void torpedoRangeAndVisibilityPointInOppositeDirections() {
        assertEquals(true, only("TorpedoRange").positive());
        assertEquals(false, only("TorpedoVisibility").positive());
    }

    private static View.Row only(String stat) {
        var rows = ROWS.values().stream().filter(r -> r.key().equals(stat) || r.key().startsWith(stat + ".")).toList();
        assertTrue(rows.size() == 1, () -> stat + ": " + rows);
        return rows.getFirst();
    }
}
