package com.shinoaki.wowsreplay.merge;

import com.shinoaki.wowsreplay.core.decode.DecodedPayload;
import com.shinoaki.wowsreplay.core.model.EntityId;
import com.shinoaki.wowsreplay.core.model.Version;
import com.shinoaki.wowsreplay.ingest.ArtillerySalvo;
import com.shinoaki.wowsreplay.ingest.RibbonEvent;
import com.shinoaki.wowsreplay.ingest.ShotHitRecord;
import com.shinoaki.wowsreplay.ingest.TorpedoRecord;
import com.shinoaki.wowsreplay.ingest.mapped.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 结果级合并去重单元测试（构造已归一的 {@link NormalizedReplay} 视角数据，不依赖回放文件）。
 */
class ReplayMergerTest {

    private static final Version VERSION = new Version(15, 6, 0, 0);

    @Test
    @DisplayName("广播状态取主视角，其余事件流跨视角去重")
    void mergeDeduplicates() {
        var a = view(1, VERSION,
            List.of(player(1, 101, "Alice"), player(2, 102, "Bob")),
            List.of(kill(5, 1, 2, "Bob"), kill(9, 1, 3, "Carol")),
            List.of(chat(2, 1, "Alice", "hello")),
            List.of(damage(5, 1, 2, 500f)),
            List.of(consumable(3, 1, "Alice", 50)));
        var b = view(1, VERSION,
            List.of(player(1, 101, "Alice"), player(3, 103, "Carol")),
            List.of(kill(5, 1, 2, "Bob"), kill(9, 2, 4, "Dora")),
            List.of(chat(2, 1, "Alice", "hello"), chat(4, 2, "Bob", "hi")),
            List.of(damage(5, 1, 2, 500f), damage(9, 1, 2, 300f)),
            List.of(consumable(3, 1, "Alice", 50), consumable(7, 2, "Bob", 60)));

        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a, b));

        assertEquals(2, merged.replayCount());
        // 广播状态取主视角 A：玩家 [Alice, Bob]、击杀 [victim2@5, victim3@9]
        assertEquals(2, merged.replay().players().size(), "玩家取主视角");
        assertEquals(2, merged.replay().killLog().size(), "击杀取主视角");
        assertEquals(2, merged.replay().chatLog().size(), "聊天去重");
        assertEquals(2, merged.replay().damageEvents().size(), "伤害去重");
        assertEquals(2, merged.replay().consumableLog().size(), "消耗品去重");

        assertEquals(0, merged.dedupStats().get("players"), "广播状态不计去重");
        assertEquals(0, merged.dedupStats().get("kills"), "广播状态不计去重");
        assertEquals(1, merged.dedupStats().get("chat"));
        assertEquals(1, merged.dedupStats().get("damage"));
        assertEquals(1, merged.dedupStats().get("consumables"));

        // 时间线按 clock 升序
        for (int i = 1; i < merged.replay().killLog().size(); i++) {
            assertTrue(merged.replay().killLog().get(i - 1).clock() <= merged.replay().killLog().get(i).clock(),
                "kill_log 应按 clock 升序");
        }
    }

    @Test
    @DisplayName("版本不一致 → MergeException")
    void versionMismatchThrows() {
        var a = view(1, VERSION, List.of(), List.of(), List.of(), List.of(), List.of());
        var b = view(1, new Version(16, 0, 0, 0), List.of(), List.of(), List.of(), List.of(), List.of());
        assertThrows(MergeException.class, () -> new ReplayMerger(null, null).mergeNormalized(List.of(a, b)),
            "不同版本的 replay 不能合并");
    }

    @Test
    @DisplayName("竞技场不一致 → MergeException")
    void arenaMismatchThrows() {
        var a = view(1, VERSION, List.of(), List.of(), List.of(), List.of(), List.of());
        var b = view(2, VERSION, List.of(), List.of(), List.of(), List.of(), List.of());
        assertThrows(MergeException.class, () -> new ReplayMerger(null, null).mergeNormalized(List.of(a, b)),
            "不同场次的 replay 不能合并");
    }

    @Test
    @DisplayName("master_meta_id = 主视角 self(relation==0) 玩家 meta_id")
    void masterMetaIdFromPrimarySelf() {
        var a = view(1, VERSION,
            List.of(player(1, 101, "Alice", 0), player(2, 102, "Bob", 1)),
            List.of(), List.of(), List.of(), List.of());
        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a));
        assertEquals(1, merged.masterMetaId(), "master_meta_id 应为主视角 self 玩家 meta_id");
    }

    @Test
    @DisplayName("命中/鱼雷按 ownerId+shotId 去重：不同射击者的同号炮弹都保留，同一发只留一份")
    void shotIdIsScopedByShooter() {
        // 两个视角都看到 11 号的 #1；12 号的 #1 只在 A，13 号的 #1 只在 B
        var a = shotView(List.of(hit(5, 11, 1), hit(6, 12, 1)), List.of(torpedo(3, 11, 7), torpedo(4, 12, 7)));
        var b = shotView(List.of(hit(5.5f, 11, 1), hit(7, 13, 1)), List.of(torpedo(3.5f, 11, 7), torpedo(8, 13, 7)));

        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a, b));

        assertEquals(List.of(11, 12, 13), merged.replay().shotHits().stream()
            .map(h -> h.hit().ownerId().value()).toList(), "三个射击者的 #1 命中都应保留");
        assertEquals(List.of(11, 12, 13), merged.replay().torpedoes().stream()
            .map(t -> t.data().ownerId().value()).toList(), "三个射击者的 #7 鱼雷都应保留");
        assertEquals(1, merged.dedupStats().get("shotHits"));
        assertEquals(1, merged.dedupStats().get("torpedoes"));
    }

    @Test
    @DisplayName("两个视角的时钟起点不同：同一事件不重复，独有事件换算到主视角时钟")
    void clockOffsetDoesNotDuplicateEvents() {
        // B 比 A 早 24.7 秒开始录制，同一事件在 B 里的时钟大 24.7
        float late = 24.7f;
        var a = view(1, VERSION, List.of(),
            List.of(kill(100, 1, 2, "Bob"), kill(200, 1, 3, "Carol")),
            List.of(chat(40, 1, "Alice", "hello")),
            List.of(damage(60, 1, 2, 500f)),
            List.of(consumable(50, 1, "Alice", 50)));
        var b = view(1, VERSION, List.of(),
            List.of(kill(100 + late, 1, 2, "Bob"), kill(200 + late, 1, 3, "Carol")),
            List.of(chat(40 + late, 1, "Alice", "hello"), chat(90 + late, 4, "Dora", "hi")),
            List.of(damage(60.8f + late, 1, 2, 500f), damage(150 + late, 4, 1, 700f)),
            List.of(consumable(50 + late, 1, "Alice", 50), consumable(70 + late, 4, "Dora", 50)));

        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a, b)).replay();

        assertEquals(2, merged.chatLog().size(), "聊天");
        assertEquals(90, merged.chatLog().getLast().clock(), 0.01);
        assertEquals(2, merged.damageEvents().size(), "伤害");
        assertEquals(60, merged.damageEvents().getFirst().clock(), 0.01, "共同事件用主视角的时刻");
        assertEquals(150, merged.damageEvents().getLast().clock(), 0.01);
        assertEquals(2, merged.consumableLog().size(), "消耗品");
        assertEquals(70, merged.consumableLog().getLast().clock(), 0.01);
    }

    @Test
    @DisplayName("同一视角里数值相同的多次伤害都保留：同一时刻的多发、每秒一跳的火灾")
    void repeatedEqualDamageIsKept() {
        var kills = List.of(kill(5, 1, 9, "Zed"));
        var a = view(1, VERSION, List.of(), kills, List.of(),
            List.of(damage(10, 1, 2, 500f), damage(10, 1, 2, 500f), damage(11, 1, 2, 500f), damage(12, 1, 2, 500f)),
            List.of());
        var b = view(1, VERSION, List.of(), kills, List.of(),
            List.of(damage(10.4f, 1, 2, 500f), damage(10.4f, 1, 2, 500f), damage(11.4f, 1, 2, 500f),
                damage(12.4f, 1, 2, 500f), damage(40, 1, 2, 500f)),
            List.of());

        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a, b));

        assertEquals(List.of(10f, 10f, 11f, 12f, 40f),
            merged.replay().damageEvents().stream().map(NormalizedDamage::clock).toList());
        assertEquals(4, merged.dedupStats().get("damage"));
    }

    @Test
    @DisplayName("齐射逐发去重：同一 salvoId 的多条记录都保留，别的视角多看到的炮弹补进来")
    void salvosAreMergedPerShell() {
        // 11 号的 #7 齐射分两条记录，之后编号被复用；B 看到第二条里 A 漏掉的一发 #5
        var a = salvoView(List.of(salvo(10, 11, 7, 1, 2), salvo(10.2f, 11, 7, 3, 4), salvo(200, 11, 7, 90)));
        var b = salvoView(List.of(salvo(10.2f, 11, 7, 3, 4, 5), salvo(200, 11, 7, 90), salvo(10, 12, 7, 1)));

        var merged = new ReplayMerger(null, null).mergeNormalized(List.of(a, b));

        assertEquals(List.of("11:1", "11:2", "11:3", "11:4", "11:5", "11:90", "12:1"),
            merged.replay().firedSalvos().stream()
                .flatMap(s -> s.salvo().shots().stream().map(shot -> s.salvo().ownerId().value() + ":" + shot.shotId()))
                .sorted().toList(), "每一发恰好出现一次");
        assertEquals(1, merged.dedupStats().get("salvos"), "只有 #90 那条整条重复");
    }

    @Test
    @DisplayName("勋带只属于录制者：不同视角相近的同类勋带都保留，同一份录像传两次才去重")
    void ribbonsBelongToTheRecorder() {
        var a = ribbonView(List.of(new RibbonEvent(10, 3, null), new RibbonEvent(10, 3, null)));
        var b = ribbonView(List.of(new RibbonEvent(10.5f, 3, null)));

        var merger = new ReplayMerger(null, null);
        assertEquals(3, merger.mergeNormalized(List.of(a, b)).replay().ribbonLog().size());
        assertEquals(2, merger.mergeNormalized(List.of(a, a)).replay().ribbonLog().size());
    }

    @Test
    @DisplayName("时钟差取共同事件的中位数；没有共同事件时用开战时刻")
    void viewClockOffset() {
        var a = view(1, VERSION, List.of(), List.of(kill(100, 1, 2, "B"), kill(200, 1, 3, "C"), kill(300, 1, 4, "D")),
            List.of(), List.of(), List.of());
        var b = view(1, VERSION, List.of(), List.of(kill(110, 1, 2, "B"), kill(210, 1, 3, "C"), kill(318, 1, 4, "D")),
            List.of(), List.of(), List.of());
        assertEquals(-10, ViewClock.align(a, b).offsetSeconds(), 0.001, "个别延迟送达的包不影响结果");
        assertEquals(0, ViewClock.align(a, b).toPrimary(3), "主视角开始录制之前记为 0");

        assertEquals(-25, ViewClock.align(startedAt(30), startedAt(55)).offsetSeconds(), 0.001);
        assertEquals(0, ViewClock.align(startedAt(30), startedAt(0)).offsetSeconds(), 0.001, "未知开战时刻不参与换算");
    }

    // ── 构造辅助 ────────────────────────────────────────────────────────

    private static NormalizedReplay startedAt(float battleStartClock) {
        return events(battleStartClock, List.of(), List.of(), List.of(), List.of());
    }

    private static NormalizedReplay salvoView(List<ArtillerySalvo> salvos) {
        return events(0f, List.of(), salvos, List.of(), List.of());
    }

    private static NormalizedReplay ribbonView(List<RibbonEvent> ribbons) {
        return events(0f, ribbons, List.of(), List.of(), List.of());
    }

    private static ArtillerySalvo salvo(float clock, int ownerId, int salvoId, int... shotIds) {
        var shots = java.util.Arrays.stream(shotIds)
            .mapToObj(id -> new DecodedPayload.ArtilleryShotData(null, 0, 0, null, id, 0, 0, 0, 0))
            .toList();
        return new ArtillerySalvo(clock, new DecodedPayload.ArtillerySalvo(new EntityId(ownerId), null, salvoId, shots), 0);
    }

    private static NormalizedReplay shotView(List<ShotHitRecord> hits, List<TorpedoRecord> torpedoes) {
        return events(0f, List.of(), List.of(), torpedoes, hits);
    }

    private static NormalizedReplay events(float battleStartClock, List<RibbonEvent> ribbons, List<ArtillerySalvo> salvos,
                                           List<TorpedoRecord> torpedoes, List<ShotHitRecord> hits) {
        return new NormalizedReplay(
            1, VERSION, null, null, null, null, null, null, 0,
            battleStartClock, 0f, 0f, null,
            List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), ribbons, salvos, torpedoes, hits,
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static ShotHitRecord hit(float clock, int ownerId, int shotId) {
        return new ShotHitRecord(clock, null, new DecodedPayload.ShotHitEntry(
            new EntityId(ownerId), new DecodedPayload.HitType(0, 0, 0), shotId, null, null), null);
    }

    private static TorpedoRecord torpedo(float clock, int ownerId, int shotId) {
        return new TorpedoRecord(clock, new DecodedPayload.TorpedoData(
            new EntityId(ownerId), null, 0, 0, shotId, null, null, true));
    }

    private static NormalizedReplay view(long arenaId, Version version,
                                         List<NormalizedPlayer> players,
                                         List<NormalizedKill> kills,
                                         List<NormalizedChat> chats,
                                         List<NormalizedDamage> damages,
                                         List<NormalizedConsumable> consumables) {
        return new NormalizedReplay(
            arenaId, version, null, null, null, null, null, null, 0,
            0f, 0f, 0f, null,
            players, kills, damages, chats, consumables,
            List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of());
    }

    private static NormalizedPlayer player(long metaId, long accountId, String name) {
        return new NormalizedPlayer(metaId, accountId, name, 1, 1, false);
    }

    private static NormalizedPlayer player(long metaId, long accountId, String name, int relation) {
        return new NormalizedPlayer(metaId, accountId, name, 1, relation, false);
    }

    private static NormalizedKill kill(float clock, long killerMetaId, long victimMetaId, String victimName) {
        return new NormalizedKill(clock, killerMetaId, "Killer", victimMetaId, victimName, 1);
    }

    private static NormalizedChat chat(float clock, long metaId, String username, String message) {
        return new NormalizedChat(clock, metaId, username, "team", message);
    }

    private static NormalizedDamage damage(float clock, long aggressorMetaId, long victimMetaId, float amount) {
        return new NormalizedDamage(clock, aggressorMetaId, victimMetaId, amount);
    }

    private static NormalizedConsumable consumable(float clock, long metaId, String username, long id) {
        return new NormalizedConsumable(clock, metaId, username, id, 10f, 0, "ship");
    }
}
