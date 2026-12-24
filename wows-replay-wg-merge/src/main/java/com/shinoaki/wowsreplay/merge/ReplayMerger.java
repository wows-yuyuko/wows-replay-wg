package com.shinoaki.wowsreplay.merge;

import com.shinoaki.wowsreplay.core.ReplayFile;
import com.shinoaki.wowsreplay.core.decode.DecodedPayload;
import com.shinoaki.wowsreplay.core.decode.PacketDecoder;
import com.shinoaki.wowsreplay.core.model.EntityId;
import com.shinoaki.wowsreplay.core.packet.Packet;
import com.shinoaki.wowsreplay.core.packet.Parser;
import com.shinoaki.wowsreplay.core.spi.EntitySpecProvider;
import com.shinoaki.wowsreplay.core.spi.GameConstantsProvider;
import com.shinoaki.wowsreplay.ingest.*;
import com.shinoaki.wowsreplay.ingest.mapped.*;
import com.shinoaki.wowsreplay.ingest.report.BattleReportBuilder;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/**
 * 同场次多视角回放的结果级合并去重器（docs/replay-parser-call-chain.md §10 的结果级部分）。
 *
 * <p>流程：每份 replay 各自走完整管线（{@link Parser} → {@link PacketDecoder} →
 * {@link BattleWorld} → {@link BattleReportBuilder}）解析成 {@link ParsedReplay}，
 * 再经映射层 {@link ReplayMapper} 归一为 {@link NormalizedReplay}（实体 id → 全局一致的
 * {@code metaId}），最后跨视角合并。</p>
 *
 * <p><b>合并策略</b>：<b>广播状态直接取主视角</b>（各视角一致，主视角为权威，不做并集/去重）：
 * 玩家、击杀、队伍比分、控制点、buff 掉落区、天气区域。其余事件流（聊天/伤害/消耗品/沉船/
 * 语音/勋带/齐射/鱼雷/命中/已捕获 Buff）<b>跨视角并集 + 按事件身份去重</b>。</p>
 *
 * <p><b>时钟</b>：各视角的时钟起点不同，先由 {@link ViewClock} 换算到主视角时钟再比较；输出的事件时钟
 * 全部是主视角时钟。</p>
 *
 * <p><b>自带编号的事件</b>按编号去重：击杀/沉船=victimMetaId；鱼雷、命中=ownerId+shotId；齐射<b>逐发</b>按
 * ownerId+shotId（shotId 是每射击者自己的计数器，不带射击者会跨玩家撞号；一个 salvoId 对应多条记录，
 * 且后续会复用，不能当去重键）。</p>
 *
 * <p><b>没有编号的事件</b>按"内容相同 + 时刻相近"<b>一对一</b>配对（{@link #matchEvents}）：
 * 聊天=metaId+channel+message；伤害=aggressorMetaId+victimMetaId+amount；消耗品=metaId+consumableId；
 * 语音=senderId+message；已捕获 Buff=paramsId+teamId。同一视角内的重复（一轮齐射多发同伤害、火灾每秒
 * 一跳）是真实发生的多次事件，不会互相合并。勋带只发给录制者本人，不跨视角合并。</p>
 *
 * <p>校验：所有回放必须同版本（{@link MergeException#versionMismatch}）且同竞技场
 * （{@link MergeException#arenaMismatch}），否则无法合并。</p>
 *
 * <p>流式合并（{@link MergedSession}）为后续预留；本类的归一与去重逻辑复用于流式收尾。</p>
 */
public final class ReplayMerger {

    /**
     * 对齐时钟后，同一事件在两个视角里允许的时刻差（秒）。伤害按批下发，各客户端收到的时刻会差 1 秒多。
     * 实测 18 视角合并：2~5 秒结果一致，且没有玩家的伤害高于战报；1.5 秒以下开始重复计算。
     */
    private static final float MATCH_TOLERANCE_SECONDS = 3f;

    private final EntitySpecProvider specProvider;
    private final GameConstantsProvider constants;

    /** @param specProvider 实体 schema（解析所需，见 {@link #parse}） */
    public ReplayMerger(EntitySpecProvider specProvider, GameConstantsProvider constants) {
        this.specProvider = specProvider;
        this.constants = constants;
    }

    /** 便捷工厂。 */
    public static ReplayMerger of(EntitySpecProvider specProvider, GameConstantsProvider constants) {
        return new ReplayMerger(specProvider, constants);
    }

    // ── 解析 ─────────────────────────────────────────────────────────────

    /**
     * 解析单份回放为 {@link ParsedReplay}（等价 {@link BattleReportBuilder} 的装配产物）。
     *
     * @throws IllegalArgumentException 未注入 {@link EntitySpecProvider}
     */
    public ParsedReplay parse(ReplayFile replay) {
        if (replay == null) throw new IllegalArgumentException("replay 不能为 null");
        if (specProvider == null) {
            throw new IllegalArgumentException("解析需要 EntitySpecProvider（先经 ReplayMerger(specProvider, ...) 构造）");
        }
        var version = replay.version();
        var parser = new Parser(specProvider, version);
        var decoder = new PacketDecoder(version, constants);
        var world = new BattleWorld(replay.meta(), version, constants);
        var iter = replay.packetIterator();
        while (iter.hasNext()) {
            var raw = iter.next();
            var packet = parser.parse(raw);
            if (packet == null || packet.payload() instanceof Packet.InvalidPayload) continue;
            if (packet.packetType() == null) continue;
            world.process(decoder.decode(packet), raw.clock());
        }
        world.finish();
        var report = new BattleReportBuilder(world, replay.meta()).build();
        return new ParsedReplay(replay, world, report);
    }

    // ── 合并入口 ─────────────────────────────────────────────────────────

    /** 便捷：解析主视角 + alt 视角并合并（主视角在前）。 */
    public MergedResult merge(ReplayFile primary, List<ReplayFile> alts) {
        var parsed = new ArrayList<ParsedReplay>(1 + (alts == null ? 0 : alts.size()));
        parsed.add(parse(primary));
        if (alts != null) {
            for (var a : alts) parsed.add(parse(a));
        }
        return merge(parsed);
    }

    /**
     * 核心入口：解析级合并。先把各 {@link ParsedReplay} 经映射层归一，再调用
     * {@link #mergeNormalized} 做合并去重。
     *
     * @param replays 同场次回放，非空；第 0 项为主视角
     * @throws MergeException 版本或竞技场不一致
     */
    public MergedResult merge(List<ParsedReplay> replays) {
        if (replays == null || replays.isEmpty()) {
            throw new IllegalArgumentException("至少需要一份回放");
        }
        // 映射层：每个 ParsedReplay → NormalizedReplay（实体 id → 全局一致 metaId）
        var views = new ArrayList<NormalizedReplay>(replays.size());
        for (var p : replays) views.add(ReplayMapper.map(p.world(), p.report()));
        return mergeNormalized(views);
    }

    /**
     * 对已归一（映射层 {@link ReplayMapper}）的多视角数据做结果级合并 + 去重。
     *
     * <p>{@code views.get(0)} 为主视角：广播状态（玩家/击杀/比分/控制点/buff 区/天气区）与
     * 顶层元数据（胜负/结束方式/战报 JSON）直接取主视角；其余事件流跨视角并集 + 去重。
     * 流式合并（{@link MergedSession}）收尾同样复用本入口。</p>
     *
     * @throws MergeException 版本或竞技场不一致（同场次校验）
     */
    public MergedResult mergeNormalized(List<NormalizedReplay> views) {
        if (views == null || views.isEmpty()) {
            throw new IllegalArgumentException("至少需要一份已归一回放");
        }
        var primary = views.getFirst();
        validateSameBattle(views);
        // 主视角用户 meta_id：主 replay 的 self(relation==0) 玩家
        long masterMetaId = primary.players().stream()
            .filter(p -> p.relation() == 0)
            .map(NormalizedPlayer::metaId)
            .findFirst().orElse(0L);

        var dedup = new LinkedHashMap<String, Integer>();

        // ── 广播状态：直接取主视角（各视角一致，主视角为权威）──
        // 玩家（名册）、击杀（广播）、队伍比分、控制点、buff 掉落区、天气区域
        var players = primary.players();
        dedup.put("players", 0);
        var killLog = new ArrayList<>(primary.killLog());
        dedup.put("kills", 0);

        // ── 事件流（先对齐到主视角时钟，再跨视角并集 + 去重，键全为全局一致 id）──
        var aligned = new ArrayList<View>(views.size());
        for (var v : views) aligned.add(new View(v, ViewClock.align(primary, v)));

        var chatLog = matchEvents(aligned, NormalizedReplay::chatLog, NormalizedChat::clock,
            (c, clock) -> new NormalizedChat(clock, c.metaId(), c.username(), c.channel(), c.message()),
            c -> c.metaId() + "|" + c.channel() + "|" + c.message());
        dedup.put("chat", total(views, v -> v.chatLog().size()) - chatLog.size());

        var damageEvents = matchEvents(aligned, NormalizedReplay::damageEvents, NormalizedDamage::clock,
            (d, clock) -> new NormalizedDamage(clock, d.aggressorMetaId(), d.victimMetaId(), d.amount()),
            d -> d.aggressorMetaId() + "|" + d.victimMetaId() + "|" + d.amount());
        dedup.put("damage", total(views, v -> v.damageEvents().size()) - damageEvents.size());

        var consumableLog = matchEvents(aligned, NormalizedReplay::consumableLog, NormalizedConsumable::clock,
            (c, clock) -> new NormalizedConsumable(clock, c.metaId(), c.username(), c.consumableId(),
                c.duration(), c.entityId(), c.type()),
            c -> c.metaId() + "|" + c.consumableId());
        dedup.put("consumables", total(views, v -> v.consumableLog().size()) - consumableLog.size());

        var deadShips = firstByKey(aligned, NormalizedReplay::deadShips, NormalizedDeadShip::victimMetaId,
            (d, clock) -> new NormalizedDeadShip(clock.toPrimary(d.clock()), d.victimMetaId(), d.x(), d.z()));
        dedup.put("deadShips", total(views, v -> v.deadShips().size()) - deadShips.size());

        var voiceLineLog = matchEvents(aligned, NormalizedReplay::voiceLineLog, VoiceLineEvent::clock,
            (vl, clock) -> new VoiceLineEvent(clock, vl.senderId(), vl.isGlobal(), vl.voiceLine()),
            vl -> vl.senderId().value() + "|" + vl.voiceLine());
        dedup.put("voiceLines", total(views, v -> v.voiceLineLog().size()) - voiceLineLog.size());

        // 勋带只发给录制者本人且不带玩家 id：不同视角里相近的同类勋带是不同玩家各自得的，不能配对。
        // 只有同一份录像被传入两次时（同一玩家，时钟完全相同）才是重复。
        var ribbonLog = new ArrayList<RibbonEvent>();
        for (int i = 0; i < aligned.size(); i++) {
            var ribbons = views.get(i).ribbonLog();
            if (views.subList(0, i).stream().anyMatch(v -> v.ribbonLog().equals(ribbons))) continue;
            var clock = aligned.get(i).clock();
            for (var rb : ribbons) {
                ribbonLog.add(new RibbonEvent(clock.toPrimary(rb.clock()), rb.ribbonId(), rb.name()));
            }
        }
        dedup.put("ribbons", total(views, v -> v.ribbonLog().size()) - ribbonLog.size());

        // 齐射逐发去重：一个 (ownerId, salvoId) 对应多条记录（各炮塔先后开火，且编号整场会复用），
        // 按它去重会丢掉一半多的炮弹（实测两视角并集约 8000 发只剩约 3400）。
        // 某视角只看到一轮里的部分炮弹时，其余的从别的视角补成单独一条记录。
        var salvos = new ArrayList<ArtillerySalvo>();
        var shellSeen = new HashSet<Long>();
        for (var v : aligned) {
            for (var s : v.replay().firedSalvos()) {
                var salvo = s.salvo();
                var newShots = salvo.shots().stream()
                    .filter(shot -> shellSeen.add(ownerKey(salvo.ownerId(), shot.shotId())))
                    .toList();
                if (newShots.isEmpty()) continue;
                salvos.add(new ArtillerySalvo(v.clock().toPrimary(s.clock()),
                    new DecodedPayload.ArtillerySalvo(salvo.ownerId(), salvo.paramsId(), salvo.salvoId(), newShots),
                    s.avatarId()));
            }
        }
        dedup.put("salvos", total(views, v -> v.firedSalvos().size()) - salvos.size());

        // 鱼雷/命中用 (ownerId, shotId)：shotId 是每射击者计数器，只按 shotId 会把不同玩家的
        // 同号炮弹并成一发（实测两视角 3199+3280 条命中，正确并集 3334，只按 shotId 只剩 905）。
        var torpedoes = firstByKey(aligned, NormalizedReplay::torpedoes,
            t -> ownerKey(t.data().ownerId(), t.data().shotId()),
            (t, clock) -> new TorpedoRecord(clock.toPrimary(t.clock()), t.data(),
                t.hasManeuver(), t.targetYaw(), t.speedCoef()));
        dedup.put("torpedoes", total(views, v -> v.torpedoes().size()) - torpedoes.size());

        var shotHits = firstByKey(aligned, NormalizedReplay::shotHits,
            h -> ownerKey(h.hit().ownerId(), h.hit().shotId()),
            (h, clock) -> new ShotHitRecord(clock.toPrimary(h.clock()), h.avatarId(), h.hit(), h.victimPosition()));
        dedup.put("shotHits", total(views, v -> v.shotHits().size()) - shotHits.size());

        // ── 广播状态：直接取主视角 ──
        var teamScores = new ArrayList<>(primary.teamScores());
        dedup.put("teamScores", 0);
        var capturePoints = new ArrayList<>(primary.capturePoints());
        dedup.put("capturePoints", 0);
        var buffZones = new ArrayList<>(primary.buffZones());
        dedup.put("buffZones", 0);
        var weatherZones = new ArrayList<>(primary.weatherZones());
        dedup.put("weatherZones", 0);

        var capturedBuffs = matchEvents(aligned, NormalizedReplay::capturedBuffs, CapturedBuff::clock,
            (c, clock) -> new CapturedBuff(c.paramsId(), c.teamId(), clock),
            c -> c.paramsId() + "|" + c.teamId());
        dedup.put("capturedBuffs", total(views, v -> v.capturedBuffs().size()) - capturedBuffs.size());

        var bdById = new LinkedHashMap<Integer, BuildingState>();
        for (var v : views) for (var b : v.buildings()) bdById.putIfAbsent(b.entityId(), b);
        var buildings = new ArrayList<BuildingState>(bdById.values());
        dedup.put("buildings", total(views, v -> v.buildings().size()) - buildings.size());

        // ── 排序（时间线确定性：clock 升序；状态集按索引/队伍序）──
        killLog.sort(Comparator.comparingDouble(NormalizedKill::clock));
        chatLog.sort(Comparator.comparingDouble(NormalizedChat::clock));
        damageEvents.sort(Comparator.comparingDouble(NormalizedDamage::clock));
        consumableLog.sort(Comparator.comparingDouble(NormalizedConsumable::clock));
        deadShips.sort(Comparator.comparingDouble(NormalizedDeadShip::clock));
        voiceLineLog.sort(Comparator.comparingDouble(VoiceLineEvent::clock));
        ribbonLog.sort(Comparator.comparingDouble(RibbonEvent::clock));
        salvos.sort(Comparator.comparingDouble(ArtillerySalvo::clock));
        torpedoes.sort(Comparator.comparingDouble(TorpedoRecord::clock));
        shotHits.sort(Comparator.comparingDouble(ShotHitRecord::clock));
        teamScores.sort(Comparator.comparingInt(TeamScore::teamIndex));
        capturePoints.sort(Comparator.comparingInt(c -> c.index));

        var merged = new NormalizedReplay(
            primary.arenaId(), primary.version(), primary.mapName(), primary.gameMode(), primary.gameType(),
            primary.matchGroup(), primary.matchResult(), primary.finishType(), primary.winningTeam(),
            primary.battleStartClock(), primary.battleResultClock(), primary.battleEndClock(),
            primary.battleResultsJson(),
            new ArrayList<>(players), killLog, damageEvents, chatLog, consumableLog, deadShips,
            voiceLineLog, ribbonLog, salvos, torpedoes, shotHits,
            teamScores, capturePoints, buffZones, capturedBuffs, weatherZones, buildings);

        return new MergedResult(views.size(), masterMetaId, merged, dedup);
    }

    // ── 校验 ─────────────────────────────────────────────────────────────

    /** 同场次校验（基于已归一数据的 version/arenaId）：版本一致 + 竞技场一致（双方非 0 才比较）。 */
    private static void validateSameBattle(List<NormalizedReplay> views) {
        var primary = views.getFirst();
        for (int i = 1; i < views.size(); i++) {
            var v = views.get(i);
            var pv = primary.version();
            var rv = v.version();
            if (pv != null && rv != null && !pv.equals(rv)) {
                throw MergeException.versionMismatch(pv.toString(), rv.toString());
            }
            long pa = primary.arenaId();
            long ra = v.arenaId();
            if (pa != ra && pa != 0 && ra != 0) {
                throw MergeException.arenaMismatch(String.valueOf(pa), String.valueOf(ra));
            }
        }
    }

    // ── 去重辅助 ─────────────────────────────────────────────────────────

    /** 一个视角及其时钟换算。 */
    private record View(NormalizedReplay replay, ViewClock clock) {}

    /** 射击者 + 其自增编号（shotId）拼成的去重键。 */
    static long ownerKey(EntityId ownerId, int counter) {
        return ((long) ownerId.value() << 32) | (counter & 0xFFFFFFFFL);
    }

    /** 自带编号的事件：同一编号只留第一个视角看到的那条。 */
    private static <T> ArrayList<T> firstByKey(List<View> views, Function<NormalizedReplay, List<T>> stream,
                                               Function<T, Long> key, BiFunction<T, ViewClock, T> toPrimary) {
        var out = new ArrayList<T>();
        var seen = new HashSet<Long>();
        for (var v : views) {
            for (var e : stream.apply(v.replay())) {
                if (seen.add(key.apply(e))) out.add(toPrimary.apply(e, v.clock()));
            }
        }
        return out;
    }

    /**
     * 没有编号的事件：内容相同、时刻相差不超过 {@link #MATCH_TOLERANCE_SECONDS} 的视为同一事件。
     *
     * <p>每个视角按时间顺序与已合并的事件<b>一对一</b>配对，配不上的才追加。因此一个视角自己的 N 条相同
     * 事件至少保留 N 条，两个视角各看到其中一部分时也不会重复计算。</p>
     *
     * @param withClock 换成主视角时钟后的事件副本
     * @param content   事件内容（不含时钟）
     */
    private static <T> ArrayList<T> matchEvents(List<View> views, Function<NormalizedReplay, List<T>> stream,
                                                ToDoubleFunction<T> clock, BiFunction<T, Float, T> withClock,
                                                Function<T, String> content) {
        var byClock = Comparator.comparingDouble(clock);
        var out = new ArrayList<T>();
        var known = new HashMap<String, List<T>>();
        for (var v : views) {
            var incoming = new LinkedHashMap<String, List<T>>();
            for (var e : stream.apply(v.replay())) {
                incoming.computeIfAbsent(content.apply(e), k -> new ArrayList<>())
                    .add(withClock.apply(e, v.clock().toPrimary((float) clock.applyAsDouble(e))));
            }
            incoming.forEach((k, events) -> {
                events.sort(byClock);
                var same = known.computeIfAbsent(k, x -> new ArrayList<>());
                var added = new ArrayList<T>();
                int next = 0;
                for (var e : events) {
                    double at = clock.applyAsDouble(e);
                    while (next < same.size() && clock.applyAsDouble(same.get(next)) < at - MATCH_TOLERANCE_SECONDS) next++;
                    if (next < same.size() && clock.applyAsDouble(same.get(next)) <= at + MATCH_TOLERANCE_SECONDS) {
                        next++;
                    } else {
                        added.add(e);
                    }
                }
                same.addAll(added);
                same.sort(byClock);
                out.addAll(added);
            });
        }
        return out;
    }

    // ── 统计辅助 ─────────────────────────────────────────────────────────

    private static int total(List<NormalizedReplay> views, ToIntFunction<NormalizedReplay> fn) {
        int n = 0;
        for (var v : views) n += fn.applyAsInt(v);
        return n;
    }
}
