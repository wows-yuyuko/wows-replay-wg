package com.shinoaki.wowsreplay.core.data;

import com.shinoaki.wowsreplay.core.model.Version;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * shipConfig blob 布局回归：
 * <ul>
 *   <li>15.10 起 ModernizationSlots 改为「按槽位分组」（slotCount + 每槽 [selectedId, optionCount, options...]），
 *       并且 color_schemes 后多 1 个 u32；15.9 及以前仍是扁平 id 列表。</li>
 *   <li>脏/错位 blob 里 count 被读成 40 亿时，解析必须按剩余字节夹紧，不能无限循环（曾导致 OOM）。</li>
 * </ul>
 */
class ShipConfigTest {

    private static final Version V15_7 = new Version(15, 7, 0, 13015811);
    private static final Version V15_10 = new Version(15, 10, 0, 13533378);

    /** 15.10：按槽位分组的 modernization，只输出 selectedId（0 = 空槽）。 */
    @Test
    void groupedModernizationParsesSelectedIds() {
        var u = new ArrayList<Long>();
        header(u, 15);
        u.add(0L);            // applied_external
        u.add(2L);            // slotCount
        u.add(111L); u.add(2L); u.add(111L); u.add(222L); // slot 1: selected 111, options [111,222]
        u.add(0L);   u.add(1L); u.add(333L);              // slot 2: empty, options [333]
        section(u, 444L);     // exteriors
        u.add(0L);            // supply_state
        u.add(0L);            // color_schemes count
        u.add(0L);            // 15.10 新增 u32
        section(u, 555L, 0L); // abilities
        section(u);           // ensigns
        section(u);           // ecoboosts
        u.add(0L);            // naval_flag
        u.add(1L);            // is_owned
        u.add(0L);            // exp
        u.add(777L);          // last_boarded_crew

        var cfg = ShipConfig.parse(bytes(u), V15_10);

        assertNotNull(cfg);
        assertEquals(0xABCDEF01L, cfg.shipParamsId());
        assertEquals(List.of(111L), cfg.modernization(), "只保留已装备的 selectedId");
        assertEquals(List.of(555L, 0L), cfg.abilities());
        assertEquals(777L, cfg.lastBoardedCrew());
    }

    /** 15.7：扁平 modernization 列表，行为必须保持不变。 */
    @Test
    void legacyModernizationStillParses() {
        var u = new ArrayList<Long>();
        header(u, 14);
        u.add(0L);                    // applied_external
        section(u, 111L, 222L);       // modernization（扁平）
        section(u, 444L);             // exteriors
        u.add(0L);                    // supply_state
        u.add(0L);                    // color_schemes count
        section(u, 555L, 0L);         // abilities
        section(u);                   // ensigns
        section(u);                   // ecoboosts
        u.add(0L); u.add(1L); u.add(0L); u.add(777L);

        var cfg = ShipConfig.parse(bytes(u), V15_7);

        assertNotNull(cfg);
        assertEquals(List.of(111L, 222L), cfg.modernization());
        assertEquals(List.of(555L, 0L), cfg.abilities());
        assertEquals(777L, cfg.lastBoardedCrew());
    }

    /** 错位 blob：配色方案 count 是天文数字时不得死循环/撑爆堆。 */
    @Test
    void hugeColorSchemeCountIsBounded() {
        var u = new ArrayList<Long>();
        header(u, 15);
        u.add(0L);          // applied_external
        u.add(0L);          // slotCount
        section(u);         // exteriors
        u.add(0L);          // supply_state
        u.add(0xFFFFFFF0L); // color_schemes count（错位后被读成 40 亿）
        u.add(0L);          // 只剩 4 字节，凑不出一对

        var cfg = assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> ShipConfig.parse(bytes(u), V15_10));
        assertNotNull(cfg);
        assertEquals(0, cfg.colorSchemes().size(), "不足 8 字节的对子必须忽略");
    }

    @Test
    void nullBlobReturnsNull() {
        assertNull(ShipConfig.parse(null, V15_10));
    }

    // ── helpers ────────────────────────────────────────────────────────────

    /** version/ship_params_id/element_count/unit_count/units；element_count 由 {@link #bytes} 回填。 */
    private static void header(List<Long> u, int unitCount) {
        u.add(1L);              // blob version
        u.add(0xABCDEF01L);     // ship_params_id
        u.add(0L);              // element_count 占位
        u.add((long) unitCount);
        for (int i = 0; i < unitCount; i++) u.add(i == 0 ? 0x1000L + i : 0L);
    }

    private static void section(List<Long> u, Long... ids) {
        u.add((long) ids.length);
        for (var id : ids) u.add(id);
    }

    private static byte[] bytes(List<Long> u) {
        u.set(2, (long) (u.size() - 3)); // element_count = 总 u32 数 − 3
        var out = new ByteArrayOutputStream(u.size() * 4);
        for (long v : u) {
            out.write((int) (v & 0xFF));
            out.write((int) ((v >>> 8) & 0xFF));
            out.write((int) ((v >>> 16) & 0xFF));
            out.write((int) ((v >>> 24) & 0xFF));
        }
        return out.toByteArray();
    }
}
