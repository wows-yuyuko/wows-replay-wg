package com.shinoaki.wowsreplay.merge;

import com.shinoaki.wowsreplay.ingest.mapped.NormalizedReplay;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * 视角时钟对齐：把某个视角的回放时钟换算到主视角时钟。
 *
 * <p>回放时钟从<b>各自客户端开始录制</b>时计，加载快慢不同起点就不同（实测同场 18 份最多差约 25 秒），
 * 但差值在整场内是固定的。跨视角比较或拼接任何带时钟的数据之前，都必须先经过这里换算。</p>
 *
 * @param offsetSeconds 主视角时钟 − 该视角时钟（秒）
 */
public record ViewClock(float offsetSeconds) {

    /** 主视角自己（不需要换算）。 */
    public static final ViewClock PRIMARY = new ViewClock(0f);

    /**
     * 用两个视角都看到的同一事件求差值：同一发命中（ownerId+shotId）和同一次击沉（victimMetaId）。
     * 取中位数，个别延迟送达的包不影响结果。没有共同事件时退回开战时刻之差，再没有则视为同一时钟。
     */
    public static ViewClock align(NormalizedReplay primary, NormalizedReplay view) {
        if (primary == view) return PRIMARY;

        var hitClocks = new HashMap<Long, Float>();
        for (var h : primary.shotHits()) {
            hitClocks.putIfAbsent(ReplayMerger.ownerKey(h.hit().ownerId(), h.hit().shotId()), h.clock());
        }
        var killClocks = new HashMap<Long, Float>();
        for (var k : primary.killLog()) killClocks.putIfAbsent(k.victimMetaId(), k.clock());

        var diffs = new ArrayList<Float>();
        for (var h : view.shotHits()) {
            var clock = hitClocks.get(ReplayMerger.ownerKey(h.hit().ownerId(), h.hit().shotId()));
            if (clock != null) diffs.add(clock - h.clock());
        }
        for (var k : view.killLog()) {
            var clock = killClocks.get(k.victimMetaId());
            if (clock != null) diffs.add(clock - k.clock());
        }
        if (!diffs.isEmpty()) {
            diffs.sort(null);
            return new ViewClock(diffs.get(diffs.size() / 2));
        }
        if (primary.battleStartClock() > 0 && view.battleStartClock() > 0) {
            return new ViewClock(primary.battleStartClock() - view.battleStartClock());
        }
        return PRIMARY;
    }

    /** 该视角的时钟 → 主视角时钟。主视角开始录制之前的时刻记为 0，时间线不出现负数。 */
    public float toPrimary(float clock) {
        return offsetSeconds == 0f ? clock : Math.max(0f, clock + offsetSeconds);
    }
}
