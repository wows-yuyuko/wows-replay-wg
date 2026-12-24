package com.shinoaki.wowsreplay.ingest;

import com.shinoaki.wowsreplay.core.JsonConstantsProvider;
import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.core.ReplayMeta;
import com.shinoaki.wowsreplay.core.constant.GameConstants;
import com.shinoaki.wowsreplay.core.data.BattleResultsResolver;
import com.shinoaki.wowsreplay.core.data.CommanderSkills;
import com.shinoaki.wowsreplay.core.decode.DecodedPayload;
import com.shinoaki.wowsreplay.core.decode.PlayerStateData;
import com.shinoaki.wowsreplay.core.decode.PropertyDecoder;
import com.shinoaki.wowsreplay.core.model.*;
import com.shinoaki.wowsreplay.core.packet.*;
import com.shinoaki.wowsreplay.core.spi.GameConstantsProvider;
import com.shinoaki.wowsreplay.core.types.ArgValue;
import com.shinoaki.wowsreplay.ingest.report.BattleReport;
import com.shinoaki.wowsreplay.ingest.report.DamageStatCategory;
import com.shinoaki.wowsreplay.ingest.report.DamageStatEntry;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * BattleWorld — the central state container for replay analysis.
 *
 * <p>BattleWorld + ingest dispatch. Processes
 * {@link DecodedPayload} events, maintains entity state and resources,
 * and produces a {@link BattleReport} on finish.</p>
 *
 * <p>Architecture:
 * <pre>
 *   Parser → Packet → PacketDecoder → DecodedPayload → BattleWorld.process()
 *                                                                 ├── entities (Map)
 *                                                                 └── resources (scores, kills, etc.)
 *   BattleWorld.finish() → com.wows.replay.ingest.report.BattleReport
 * </pre>
 */
@Slf4j
public class BattleWorld {

    private final ReplayMeta meta;
    private final Version version;
    private final List<MetaPlayer> metaPlayers;
    /** 游戏常量查询（消耗品/战斗阶段/模式名），无注入时兜底为空实现（§12.4.3）。 */
    private final GameConstantsProvider constants;
    /** 统一常量布局管理器（id→名称，优先本类规范表，外部 provider 兜底，见 GameConstants）。 */
    private final GameConstants gameConstants;
    /** 当前推进时钟（§12.4.4），由 process() 按规则更新。 */
    private GameClock currentClock = GameClock.ZERO;

    /** 录制者阵营缓存（>=0 才缓存；-1 时每次重算，等 arena 名册把 teamId 填齐）。 */
    private Integer selfTeamIdCache;

    // ── Entity state ───────────────────────────────────────────────────
    /** entity_id → EntityState */
    final Map<Integer, EntityState> entities = new LinkedHashMap<>();

    // ── Resources ──────────────────────────────────────────────────────
    final List<TeamScore> teamScores = new ArrayList<>();
    final List<KillRecord> killLog = new ArrayList<>();
    final List<DamageEvent> damageEvents = new ArrayList<>();
    final Map<Integer, List<DamageEvent>> damageByAggressor = new LinkedHashMap<>();
    final List<ChatEvent> chatLog = new ArrayList<>();
    final List<ConsumableEvent> consumableLog = new ArrayList<>();
    final List<CapturePointState> capturePoints = new ArrayList<>();
    /** Active buff zones (despawned on EntityLeave, ). */
    final List<BuffZoneState> buffZones = new ArrayList<>();
    /** 战斗机巡逻圈（InteractiveZone type=12，despawned on EntityLeave）。 */
    final List<FighterZoneState> fighterZones = new ArrayList<>();
    /** 军备竞赛掉落计划（state.drop.data 完整条目，含 id/zoneId/paramsId/startTime）。 */
    final List<DropEvent> dropEvents = new ArrayList<>();
    /** 掉落点坐标（entityId → {x, z}），drop.data 先于 EntityCreate 到达时暂存，输出 drop_events 用。 */
    final Map<Integer, float[]> dropZonePositions = new LinkedHashMap<>();
    final List<WeatherZoneState> weatherZones = new ArrayList<>();
    final List<BuildingState> buildings = new ArrayList<>();
    final List<DeadShipRecord> deadShips = new ArrayList<>();
    final List<CapturedBuff> capturedBuffs = new ArrayList<>();
    final Set<String> entityTypes = new LinkedHashSet<>();

    // ── Extended resources (Phase 4 ingest) ────────────────────────────
    final List<ArtillerySalvo> firedSalvos = new ArrayList<>();
    final List<TorpedoRecord> torpedoes = new ArrayList<>();
    /** 在飞鱼雷（命中时移除），ActiveTorpedoOrder */
    final Map<Long, TorpedoRecord> activeTorpedoes = new LinkedHashMap<>();
    final List<ShotHitRecord> shotHits = new ArrayList<>();
    final List<PlaneRecord> planeEvents = new ArrayList<>();
    final Map<Long, PlaneState> activePlanes = new LinkedHashMap<>();
    final Map<Long, WardState> activeWards = new LinkedHashMap<>();
    final List<VoiceLineEvent> voiceLineLog = new ArrayList<>();
    final List<RibbonEvent> ribbonLog = new ArrayList<>();

    String arenaId;
    String mapName;
    long mapArenaId;
    int gameMode;
    String matchGroup;
    /** 获胜队伍（0/1=队伍索引，-1=平局；0 亦为未知哨兵，配合 battleEndClock!=0 判"已结束"）。 */
    int winningTeam;
    String finishType;
    String matchResult;
    float maxDuration;
    float playedDuration;
    float extraDuration;
    float battleStartClock;
    float battleResultClock;
    float battleEndClock;
    /** 收到 BattleEnd 置 true（匹配 report.rs MatchState.match_finished）。 */
    boolean matchFinished;
    /** finishType 原始 int（battle.xml FINISH_TYPE id）。 */
    int finishTypeId;
    /** 0x22 BattleResults 原始 JSON 字符串。 */
    String battleResultsJson;
    /** receiveDamageStat 累积（服务端权威的自我玩家按武器伤害）。 */
    final List<DamageStatEntry> selfDamageStats = new ArrayList<>();
    /** BattleLogic timeLeft 属性（秒），minimap frame 用 */
    float timeLeft;
    /** BattleLogic battleStage 属性 id（BATTLE_STAGES：0=Waiting,1=Battle,2=Results,3=Finishing,4=Ended） */
    int battleStageId;
    /** 存活烟幕（EntityLeave 时移除），minimap frame 用 */
    final Map<Integer, EntityState> smokeScreens = new LinkedHashMap<>();
    // ── 计分规则（BattleLogic state.missions.hold，minimap scoring_rules 用）────
    long teamWinScore;
    long holdReward;
    float holdPeriod;
    final List<Integer> holdCpIndices = new ArrayList<>();

    // ── Player mapping ─────────────────────────────────────────────────
    /** entity_id → (meta_id, username) */
    final Map<Integer, PlayerLink> entityToPlayer = new LinkedHashMap<>();
    /** meta_id → PlayerInfo（战斗内 meta id，与 meta.vehicles[].id 同空间） */
    final Map<Long, PlayerInfo> players = new LinkedHashMap<>();
    /** meta_id → 竞技场名册原始状态（dumper 输出 initial_state 用） */
    final Map<Long, PlayerStateData> arenaPlayers = new LinkedHashMap<>();
    /** Vehicle entity_id → Avatar entity_id (owner) */
    final Map<Integer, Integer> vehicleToOwner = new LinkedHashMap<>();
    /** meta_id → entity_id (from arena state) */
    final Map<Long, Integer> dbToEntity = new LinkedHashMap<>();

    int cellPlayerCreateCount;
    int vehicleCreateCount;

    // ── Constructor ────────────────────────────────────────────────────

    public BattleWorld(ReplayMeta meta, Version version) {
        this(meta, version, null);
    }

    /**
     * @param constants 游戏常量查询；可为 null，内部兜底为 {@link GameConstantsProvider#empty()}
     *                 （§12.4.3：无 GameConstants 用默认实现，而不是不喂常量）。
     */
    public BattleWorld(ReplayMeta meta, Version version, GameConstantsProvider constants) {
        this.meta = meta;
        this.version = version;
        this.constants = constants != null ? constants : GameConstantsProvider.empty();
        this.gameConstants = new GameConstants(this.constants);
        this.metaPlayers = new ArrayList<>();
        this.gameMode = meta.gameMode();
        this.matchGroup = meta.matchGroup();
        this.maxDuration = (float) meta.duration();

        // Pre-seed players from replay metadata
        var vehicles = meta.vehicles();
        if (vehicles != null) {
            for (var v : vehicles) {
                // v.id() 是战斗内 meta id（= PlayerStateData.metaShipId()），不是账号 ID
                long metaId = Integer.toUnsignedLong(v.id().value());
                String name = v.name();
                metaPlayers.add(new MetaPlayer(metaId, name, v.relation(), v.shipId().value()));
                players.put(metaId, new PlayerInfo(name, 0, v.relation()));
            }
        }
        log.debug("BattleWorld: {} meta players, version={}", metaPlayers.size(), version);
    }

    // ── Process ────────────────────────────────────────────────────────

    /**
     * Process one decoded packet. This is the main entry point called
     * for each packet in the replay stream.
     *
     * <p>Equivalent to ingest::dispatch: the switch is the single
     * router, each handled variant delegates to a dedicated handler (below) so
     * the compiler keeps the exhaustive sealed-switch safety net.</p>
     */
    public void process(DecodedPayload payload, GameClock clock) {
        // 时钟推进（§12.4.4）：packet.clock > 0 || 当前 clock == 0 才更新，
        // 保证开局前 clock=0 的包不把已推进的时钟倒退回 0。
        if (clock.seconds() > 0f || currentClock.seconds() == 0f) {
            currentClock = clock;
        }
        float elapsed = currentClock.seconds();

        switch (payload) {
            // ── Arena / Player state ───────────────────────────────────
            case DecodedPayload.OnArenaStateReceivedPayload as -> handleArenaStateReceived(as, currentClock);
            case DecodedPayload.NewPlayerSpawnedInBattlePayload ns -> handleNewPlayerSpawned(ns);

            // ── Entity lifecycle ───────────────────────────────────────
            case DecodedPayload.EntityCreatePayload ec -> handleEntityCreate(ec, elapsed);
            case DecodedPayload.EntityLeavePayload el -> handleEntityLeave(el);
            case DecodedPayload.BasePlayerCreatePayload bp -> handleBasePlayerCreate(bp);
            case DecodedPayload.CellPlayerCreatePayload cp -> handleCellPlayerCreate(cp);

            // ── Entity properties / position ───────────────────────────
            case DecodedPayload.PropertyChangePayload pc -> handlePropertyChange(pc, elapsed);
            case DecodedPayload.PropertyUpdatePayload pu -> handlePropertyUpdate(pu, elapsed);
            case DecodedPayload.PositionPayload pos -> handlePosition(pos);

            // ── Map ────────────────────────────────────────────────────
            case DecodedPayload.MapPayload mp -> handleMap(mp);

            // ── Combat ─────────────────────────────────────────────────
            case DecodedPayload.DamageReceivedPayload dr -> handleDamageReceived(dr, elapsed);
            case DecodedPayload.ShipDestroyedPayload sd -> handleShipDestroyed(sd, elapsed);

            // ── Chat / Consumable ──────────────────────────────────────
            case DecodedPayload.ChatMessagePayload chat -> handleChat(chat, elapsed);
            case DecodedPayload.ConsumablePayload cons -> handleConsumable(cons, elapsed);
            case DecodedPayload.SquadronConsumablePayload cons -> handleSquadronConsumable(cons, elapsed);

            // ── Battle end / results ───────────────────────────────────
            case DecodedPayload.BattleEndPayload be -> handleBattleEnd(be, elapsed);
            case DecodedPayload.BattleResultsPayload br -> handleBattleResults(br);

            // ── Position (non-volatile, player orientation) ────────────
            case DecodedPayload.PlayerOrientationPayload po -> handlePlayerOrientation(po);
            case DecodedPayload.NonVolatilePositionPayload nvp -> handleNonVolatilePosition(nvp);

            // ── Artillery / Torpedo events ─────────────────────────────
            case DecodedPayload.ArtilleryShotsPayload asp -> handleArtilleryShots(asp, elapsed);
            case DecodedPayload.TorpedoesReceivedPayload trp -> handleTorpedoesReceived(trp, elapsed);
            case DecodedPayload.ShotKillsPayload skp -> handleShotKills(skp, elapsed);
            case DecodedPayload.TorpedoDirectionPayload tdp -> handleTorpedoDirection(tdp);

            // ── Gun sync / Ammo ────────────────────────────────────────
            case DecodedPayload.GunSyncPayload gsp -> handleGunSync(gsp);
            case DecodedPayload.SetAmmoForWeaponPayload saw -> handleSetAmmo(saw);

            // ── Aviation ───────────────────────────────────────────────
            case DecodedPayload.PlaneAddedPayload pap -> handlePlaneAdded(pap, elapsed);
            case DecodedPayload.PlaneRemovedPayload prp -> handlePlaneRemoved(prp, elapsed);
            case DecodedPayload.PlanePositionPayload ppp -> handlePlanePosition(ppp, elapsed);
            case DecodedPayload.SquadronAddedPayload sap -> handleSquadronAdded(sap);
            case DecodedPayload.SquadronHealthPayload shp -> handleSquadronHealth(shp);
            case DecodedPayload.SquadronPlanesHealthPayload sph -> handleSquadronPlanesHealth(sph);
            case DecodedPayload.WardAddedPayload wap -> handleWardAdded(wap, elapsed);
            case DecodedPayload.WardRemovedPayload wrp -> handleWardRemoved(wrp);

            // ── Self damage stats ──────────────────────────────────────
            case DecodedPayload.DamageStatPayload dsp -> handleDamageStat(dsp);

            // ── Minimap / Ribbon / Voice ───────────────────────────────
            case DecodedPayload.MinimapUpdatePayload mup -> handleMinimapUpdate(mup, elapsed);
            case DecodedPayload.RibbonPayload rp -> handleRibbon(rp, elapsed);
            case DecodedPayload.VoiceLinePayload vl -> handleVoiceLine(vl, elapsed);

            // ── Ignored by design（不入战报：EntityMethod 直通、EntityEnter/EntityControl、
            //     OnGameRoomStateChanged、Camera/Cruise/OwnShip/ServerTick/ServerTimestamp/
            //     GunMarker/PlayerNetStats/InitFlag/InitMarker/SetWeaponLock/SubController/
            //     ShotTracking/Version/Map（已处理）/Unknown/Invalid）──────────
            default -> { /* pass-through for unhandled variants */ }
        }
    }

    // ── 分发 handlers（ingest::dispatch 各 handler 模块）──────────

    private void handleArenaStateReceived(DecodedPayload.OnArenaStateReceivedPayload as, GameClock clock) {
        // 保留首个 arena id（onWorldStateReceived 等后续包 arenaId=0，不覆盖）
        if (arenaId == null && as.arenaId() != 0) {
            arenaId = String.valueOf(as.arenaId());
        }
        ingestArenaPlayers(as.playerStates(), as.botStates(), clock);
    }

    private void handleNewPlayerSpawned(DecodedPayload.NewPlayerSpawnedInBattlePayload ns) {
        ingestNewPlayers(ns.playerStates(), ns.botStates());
    }

    private void handleEntityCreate(DecodedPayload.EntityCreatePayload ec, float elapsed) {
        entityTypes.add(ec.packet().entityType());
        ingestEntityCreate(ec.packet(), elapsed);
    }

    private void handleEntityLeave(DecodedPayload.EntityLeavePayload el) {
        int eid = el.packet().entityId().value();
        var es = entities.get(eid);
        if (es != null) es.isAlive = false;
        // Despawn smoke screens and buff zones (
        // buff zones are removed from the active set on EntityLeave)
        boolean removedBuffZone = buffZones.removeIf(b -> b.entityId() == eid);
        boolean removedFighterZone = fighterZones.removeIf(fz -> fz.entityId() == eid);
        if (smokeScreens.remove(eid) != null || removedBuffZone || removedFighterZone
            || "SmokeScreen".equals(es != null ? es.type : null)) {
            entities.remove(eid);
        }
    }

    private void handleBasePlayerCreate(DecodedPayload.BasePlayerCreatePayload bp) {
        entityTypes.add(bp.packet().entityType());
        ingestBasePlayerCreate(bp.packet());
    }

    private void handleCellPlayerCreate(DecodedPayload.CellPlayerCreatePayload cp) {
        entityTypes.add(cp.packet().entityType());
        ingestCellPlayerCreate(cp.packet());
    }

    private void handlePropertyChange(DecodedPayload.PropertyChangePayload pc, float elapsed) {
        ingestPropertyChange(pc.change(), elapsed);
    }

    private void handlePropertyUpdate(DecodedPayload.PropertyUpdatePayload pu, float elapsed) {
        ingestPropertyUpdate(pu.packet(), elapsed);
    }

    private void handlePosition(DecodedPayload.PositionPayload pos) {
        ingestPosition(pos.packet());
    }

    private void handleMap(DecodedPayload.MapPayload mp) {
        mapName = mp.packet().mapName();
        mapArenaId = mp.packet().arenaId();
    }

    private void handleDamageReceived(DecodedPayload.DamageReceivedPayload dr, float elapsed) {
        for (var a : dr.aggressors()) {
            // 直接用原始 aggressor 实体 id（damage_ledger）
            int agg = a.aggressor().value();
            var ev = new DamageEvent(elapsed, agg, dr.victim().value(), a.damage());
            damageEvents.add(ev);
            damageByAggressor.computeIfAbsent(agg, k -> new ArrayList<>()).add(ev);
        }
    }

    private void handleShipDestroyed(DecodedPayload.ShipDestroyedPayload sd, float elapsed) {
        // 直接用原始实体 id（KillRecord，不再经 vehicleToOwner 翻译）
        int victimEid = sd.victim().value();
        int killerEid = sd.killer().value();
        var kl = entityToPlayer.get(killerEid);
        var vl = entityToPlayer.get(victimEid);
        killLog.add(new KillRecord(elapsed, killerEid, victimEid,
                kl != null ? kl.metaId() : 0, kl != null ? kl.username() : "",
                vl != null ? vl.metaId() : 0, vl != null ? vl.username() : "",
                sd.cause()));
        var es = entities.get(sd.victim().value());
        if (es != null) es.isAlive = false;
        deadShips.add(new DeadShipRecord(elapsed, sd.victim().value(),
                es != null ? es.x : 0, es != null ? es.z : 0));
    }

    private void handleChat(DecodedPayload.ChatMessagePayload chat, float elapsed) {
        // 发送者是 args[0] 的账号 ID（与 meta/arena 的 id 字段同空间 = 战斗内 meta id），
        // 不能用接收方 entity_id（即 replay 主视角 Avatar）来归属消息。
        long senderMetaId = Integer.toUnsignedLong(chat.senderId().value());
        // System messages carry sender_id 0 and are dropped .
        if (senderMetaId == 0) return;
        var pl = players.get(senderMetaId);
        chatLog.add(new ChatEvent(elapsed, chat.entityId().value(),
                senderMetaId,
                pl != null ? pl.username : "account " + senderMetaId,
                chat.audience(), chat.message()));
    }

    private void handleConsumable(DecodedPayload.ConsumablePayload cons, float elapsed) {
        var pl = entityToPlayer.get(cons.entity().value());
        consumableLog.add(new ConsumableEvent(elapsed, cons.entity().value(),
                pl != null ? pl.metaId() : 0, pl != null ? pl.username() : "",
                cons.consumableId(), cons.duration(), DecodedPayload.ConsumableKind.SHIP));
    }

    /** CV 飞机（中队）消耗品：entity 是母舰 Avatar，消耗品归母舰玩家，类型标记为 PLANE。 */
    private void handleSquadronConsumable(DecodedPayload.SquadronConsumablePayload cons, float elapsed) {
        var pl = entityToPlayer.get(cons.entity().value());
        consumableLog.add(new ConsumableEvent(elapsed, cons.entity().value(),
                pl != null ? pl.metaId() : 0, pl != null ? pl.username() : "",
                cons.consumableId(), cons.duration(), DecodedPayload.ConsumableKind.PLANE));
    }

    private void handleBattleEnd(DecodedPayload.BattleEndPayload be, float elapsed) {
        if (be.winningTeam() != null) winningTeam = be.winningTeam();
        if (be.finishType() != 0) {
            finishType = String.valueOf(be.finishType());
            finishTypeId = be.finishType();
        }
        battleEndClock = elapsed;
        matchFinished = true;
    }

    private void handleBattleResults(DecodedPayload.BattleResultsPayload br) {
        battleResultsJson = br.json();
        try {
            JsonNode node = JsonMapper.readTree(br.json());
            // 原始 0x22 载荷是紧凑位置数组（commonList=[...]），字段名需经 constants.json 解析
            // （BattleResultsResolver）。若直接按具名读会落空——这里先解析成具名对象再取字段。
            if (constants instanceof JsonConstantsProvider jcp) {
                node = BattleResultsResolver.resolve(node, jcp.root());
            }
            if (node.has("matchResult")) matchResult = node.get("matchResult").asString();
            if (node.has("finishReason") && finishType == null)
                finishType = node.get("finishReason").asString();

            // 15.8+ 回放中 onBattleEnd / BattleLogic.battleResult 可能完全缺失（实测 15.8.1），
            // 此时整局只有 battleStage 属性，胜负无从判定。0x22 BattleResults 是服务端权威结算，
            // 从已解析的 commonList 兜底取 winner_team_id（0/1=队伍，-1=平局）与 win_type_id（FINISH_REASONS）。
            if (!matchFinished && node.has("commonList")) {
                var common = node.get("commonList");
                if (common.has("winner_team_id") && common.get("winner_team_id").isIntegralNumber()) {
                    int wt = common.get("winner_team_id").intValue();
                    if (wt >= -1) {
                        winningTeam = wt;
                        matchFinished = true;
                        if (battleResultClock == 0f && battleEndClock != 0f) battleResultClock = battleEndClock;
                    }
                }
                if (finishTypeId == 0 && common.has("win_type_id")
                    && common.get("win_type_id").isIntegralNumber()) {
                    int id = common.get("win_type_id").intValue();
                    if (id > 0) {
                        finishTypeId = id;
                        finishType = gameConstants.finishTypeName(id, version);
                    }
                }
                // 无 onBattleEnd / battleResult 时，battleEndClock/battleResultClock 恒 0，
                // 时长会退化为 0。用服务端结算的 duration_sec 兜底作正赛结束时钟（战斗起点为 0）。
                if (battleResultClock == 0f && battleEndClock == 0f
                    && common.has("duration_sec") && common.get("duration_sec").isIntegralNumber()) {
                    long dur = common.get("duration_sec").longValue();
                    if (dur > 0) battleResultClock = (float) dur;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void handlePlayerOrientation(DecodedPayload.PlayerOrientationPayload po) {
        int eid = po.packet().entityId().value();
        var es = getOrCreateEntity(eid, null);
        es.x = po.packet().position().x();
        es.y = po.packet().position().y();
        es.z = po.packet().position().z();
    }

    private void handleNonVolatilePosition(DecodedPayload.NonVolatilePositionPayload nvp) {
        int eid = nvp.packet().entityId().value();
        var es = getOrCreateEntity(eid, null);
        es.x = nvp.packet().position().x();
        es.y = nvp.packet().position().y();
        es.z = nvp.packet().position().z();
    }

    private void handleArtilleryShots(DecodedPayload.ArtilleryShotsPayload asp, float elapsed) {
        for (var salvo : asp.salvos()) {
            firedSalvos.add(new ArtillerySalvo(elapsed, salvo, asp.avatarId().value()));
        }
        var ownerEid = asp.avatarId().value();
        var es = entities.get(ownerEid);
        if (es != null) es.shotsFired += asp.salvos().stream().mapToLong(s -> s.shots().size()).sum();
    }

    private void handleTorpedoesReceived(DecodedPayload.TorpedoesReceivedPayload trp, float elapsed) {
        for (var td : trp.torpedoes()) {
            var rec = new TorpedoRecord(elapsed, td);
            torpedoes.add(rec);
            activeTorpedoes.put(torpedoKey(td.ownerId().value(), td.shotId()), rec);
        }
    }

    private void handleShotKills(DecodedPayload.ShotKillsPayload skp, float elapsed) {
        // 命中包到达瞬间快照被命中船（victim）的位置：比时钟边界处理时再查 world.entities()
        // 更接近命中时刻（边界内位置已被后续 Position 包更新）。打海水/空射不产生 receiveShotKills。
        var victimEs = entities.get(skp.avatarId().value());
        Vec3 victimPosition = victimEs != null
                ? new Vec3(victimEs.x, victimEs.y, victimEs.z) : null;
        for (var hit : skp.hits()) {
            shotHits.add(new ShotHitRecord(elapsed, skp.avatarId(), hit, victimPosition));
            // 命中即移除对应在飞鱼雷（remove_matching_torpedo）
            activeTorpedoes.remove(torpedoKey(hit.ownerId().value(), hit.shotId()));
        }
    }

    private void handleTorpedoDirection(DecodedPayload.TorpedoDirectionPayload tdp) {
        // Update matching torpedo's maneuver flag
        for (var t : torpedoes) {
            if (t.data().shotId() == tdp.shotId() && t.data().ownerId().value() == tdp.ownerId().value()) {
                torpedoes.set(torpedoes.indexOf(t), t.withManeuver(tdp.targetYaw(), tdp.speedCoef()));
                break;
            }
        }
    }

    private void handleGunSync(DecodedPayload.GunSyncPayload gsp) {
        var es = entities.get(gsp.entityId().value());
        if (es != null) es.turrets.put(gsp.gunId(), new float[]{gsp.yaw(), gsp.pitch()});
    }

    private void handleSetAmmo(DecodedPayload.SetAmmoForWeaponPayload saw) {
        var es = entities.get(saw.entityId().value());
        if (es != null) es.ammoByWeapon.put(saw.weaponType(), saw.ammoParamId().value());
    }

    private void handlePlaneAdded(DecodedPayload.PlaneAddedPayload pap, float elapsed) {
        // 拥有者实体 id 编码在 planeId（u64）低 32 位：planeId = (中队序号 << 32) | ownerEntityId。
        int ownerEntityId = (int) (pap.planeId() & 0xFFFFFFFFL);
        var ps = new PlaneState(pap.planeId(), ownerEntityId, pap.teamId(),
                pap.paramsId(), pap.x(), pap.z(), elapsed, elapsed, null);
        activePlanes.put(pap.planeId(), ps);
        planeEvents.add(new PlaneRecord(elapsed, "added", pap.planeId(), ps));
    }

    private void handlePlaneRemoved(DecodedPayload.PlaneRemovedPayload prp, float elapsed) {
        var ps = activePlanes.remove(prp.planeId());
        planeEvents.add(new PlaneRecord(elapsed, "removed", prp.planeId(), ps));
    }

    private void handlePlanePosition(DecodedPayload.PlanePositionPayload ppp, float elapsed) {
        var ps = activePlanes.get(ppp.planeId());
        if (ps != null) {
            activePlanes.put(ppp.planeId(), ps.withPosition(ppp.x(), ppp.z(), elapsed));
        }
    }

    /** 完整中队血量/状态：按 squadronState.planeID 关联到已存在的 minimap 中队。 */
    private void handleSquadronAdded(DecodedPayload.SquadronAddedPayload sap) {
        var ps = activePlanes.get(sap.state().planeId());
        if (ps != null) {
            activePlanes.put(ps.planeId(), ps.withSquadronState(sap.state()));
        }
    }

    private void handleSquadronHealth(DecodedPayload.SquadronHealthPayload shp) {
        var ps = activePlanes.get(shp.planeId());
        if (ps != null) {
            activePlanes.put(ps.planeId(), ps.withHealthPart(shp.healthPart()));
        }
    }

    private void handleSquadronPlanesHealth(DecodedPayload.SquadronPlanesHealthPayload sph) {
        var ps = activePlanes.get(sph.planeId());
        if (ps != null) {
            activePlanes.put(ps.planeId(), ps.withPlaneHealth(sph.planeHealth()));
        }
    }

    private void handleWardAdded(DecodedPayload.WardAddedPayload wap, float elapsed) {
        activeWards.put(wap.planeId(), new WardState(wap.planeId(), wap.entityId(), wap.ownerId(),
                wap.position(), wap.radius(), elapsed));
    }

    private void handleWardRemoved(DecodedPayload.WardRemovedPayload wrp) {
        activeWards.remove(wrp.planeId());
    }

    private void handleDamageStat(DecodedPayload.DamageStatPayload dsp) {
        // receiveDamageStat 是服务端权威的自我玩家伤害统计（服务端覆盖 AoI 外持续伤害）。
        // 累积到 world.selfDamageStats（SelfStats.damage_stats）。
        for (var e : dsp.entries()) {
            selfDamageStats.add(new DamageStatEntry(
                    e.weaponId(),
                    DamageStatCategory.fromRaw(e.categoryId(), gameConstants, version),
                    e.count(), e.total()));
        }
    }

    private void handleMinimapUpdate(DecodedPayload.MinimapUpdatePayload mup, float elapsed) {
        for (var entry : mup.updates()) {
            var es = getOrCreateEntity(entry.entityId().value(), null);
            // 小地图可见 = 非哨兵 && 非一次性 ping（水听）。。
            es.visible = entry.visible();
            es.lastUpdated = elapsed;
            // 不可见 / 哨兵 / 一次性 ping 时保留上次位置与朝向（MinimapPlacement 保留逻辑）
            if (entry.visible()) {
                es.minimapX = entry.x();
                es.minimapZ = entry.z();
                es.minimapHeading = entry.heading();
            }
        }
    }

    private void handleRibbon(DecodedPayload.RibbonPayload rp, float elapsed) {
        ribbonLog.add(new RibbonEvent(elapsed, rp.ribbonId(), ribbonName(rp.ribbonId())));
    }

    /** 勋带 id → 枚举名（constants.json RIBBONS 表；未知 id 回退 "ribbon_" + id）。 */
    private String ribbonName(int id) {
        var names = constants.ribbonNames();
        if (id >= 0 && id < names.size() && names.get(id) != null) return names.get(id);
        return "ribbon_" + id;
    }

    private void handleVoiceLine(DecodedPayload.VoiceLinePayload vl, float elapsed) {
        voiceLineLog.add(new VoiceLineEvent(elapsed, vl.senderId(), vl.isGlobal(), vl.voiceLine()));
    }

    // ── Ingest: Arena players ──────────────────────────────────────────

    private void ingestArenaPlayers(List<PlayerStateData> playerStates,
                                    List<PlayerStateData> botStates,
                                    GameClock clock) {
        for (var psd : playerStates) {
            ingestOneArenaPlayer(psd, false);
        }
        for (var psd : botStates) {
            ingestOneArenaPlayer(psd, true);
        }
        log.debug("ArenaState: {} players + {} bots → {} entity→player mappings, {} players",
                playerStates.size(), botStates.size(), entityToPlayer.size(), players.size());
    }

    private void ingestOneArenaPlayer(PlayerStateData psd, boolean isBot) {
        int entityId = psd.entityId();
        long metaId = psd.metaShipId();
        if (entityId <= 0 || metaId <= 0) return;

        // Map entity → player (players 表按战斗内 meta id 索引，与 meta.vehicles[].id 同空间)
        entityToPlayer.put(entityId, new PlayerLink(metaId, psd.username()));

        int teamId = (int) psd.teamId();
        // relation 只有 meta 名册（录制者视角）里有；arena/spawn 名册没有该字段。
        // 人机（PVE/PVP 的所有 bot）不再硬编码为 0——0 是"录制者自己"的哨兵值，
        // 一律填 0 会让全部人机误判成主视角（友军人机还会被 minimap 兜底成敌方），
        // 故按 teamId 相对录制者阵营推导：0=自己, 1=友军, 2=敌方。
        int relation = relationForTeam(teamId, metaId);

        // Update or create player info
        var existing = players.get(metaId);
        if (existing != null) {
            existing.entityId = entityId;
            existing.teamId = teamId;
            existing.accountId = psd.dbId();
            // meta 预置的玩家 relation 已正确，但若此前被推导过（理论上不会）以推导值为准会破坏 self，
            // 故这里只在 relation 未知（<0）时回填。
            if (existing.relation < 0) existing.relation = relation;
        } else {
            var pi = new PlayerInfo(psd.username(), entityId, relation);
            pi.teamId = teamId;
            pi.accountId = psd.dbId();
            players.put(metaId, pi);
        }
        dbToEntity.put(metaId, entityId);
        arenaPlayers.put(metaId, psd);

        // Create entity components from arena state
        var es = getOrCreateEntity(entityId, "Avatar");
        es.maxHealth = psd.maxHealth();
        es.health = psd.maxHealth(); // seed full HP from arena state
        es.teamId = teamId;
        es.isBot = isBot;
        es.metaId = metaId;
        es.playerName = psd.username();

        // Match meta player by metaShipId → get relation
        for (var mp : metaPlayers) {
            if (mp.metaId == metaId) {
                es.relation = mp.relation;
                mp.accountId = psd.dbId();
                mp.entityId = entityId;
                break;
            }
        }
        // 名册里没有的战舰（人机/剧情增援）走推导值，避免 es.relation 恒 -1
        // 被 MinimapExtractor 的 `relation >= 0 ? relation : 2` 一律兜成敌方。
        if (es.relation < 0) es.relation = relation;
    }

    /**
     * 录制者自己所在阵营（用于给人机推导 relation）。
     *
     * <p>优先取 meta 名册里 relation==0（录制者）的 teamId；名册缺失时回退到
     * 已知玩家（非人机）中出现最多的 teamId。都拿不到返回 -1。</p>
     */
    private int selfTeamId() {
        Integer cached = selfTeamIdCache;
        if (cached != null) return cached;
        int team = -1;
        for (var mp : metaPlayers) {
            if (mp.relation == 0) {
                var pi = players.get(mp.metaId);
                if (pi != null && pi.teamId >= 0) { team = pi.teamId; break; }
            }
        }
        if (team < 0) {
            // 回退：真人玩家中出现最多的 teamId（PVE 里人机 teamId 常与真人不同空间）
            var counts = new LinkedHashMap<Integer, Integer>();
            for (var pi : players.values()) {
                if (pi.teamId >= 0) counts.merge(pi.teamId, 1, Integer::sum);
            }
            int best = -1;
            for (var e : counts.entrySet()) {
                if (e.getValue() > best) { best = e.getValue(); team = e.getKey(); }
            }
        }
        if (team >= 0) selfTeamIdCache = team; // -1 不缓存：等后续 arena 名册补 teamId 后重算
        return team;
    }

    /**
     * 按阵营推导 relation：录制者自己所在阵营的成员为友军（1），其余为敌方（2）。
     * meta 名册里已有 relation 的玩家（7 个真人）走原值，只有名册外的人机/增援走这里。
     */
    private int relationForTeam(int teamId, long metaId) {
        // 已知 relation 的玩家（meta 名册成员）保持原值
        for (var mp : metaPlayers) {
            if (mp.metaId == metaId) return mp.relation;
        }
        if (teamId < 0) return -1;
        int selfTeam = selfTeamId();
        if (selfTeam < 0) return -1;
        return teamId == selfTeam ? 1 : 2;
    }

    /**
     * 全量重算 relation（finish 时调用）。
     *
     * <p>meta 名册成员保持原值；名册外的玩家（人机、剧情增援）按 teamId 相对
     * 录制者阵营分类。同时回写对应 entity 的 relation，使 minimap 的 side
     * 分类（{@code relation >= 0 ? relation : 2}）不再把人机一律兜成敌方。</p>
     */
    private void reconcileRelations() {
        selfTeamIdCache = null; // 重算前失效，避免早期 -1/半成品结果残留
        Set<Long> rosterMetaIds = new HashSet<>();
        for (var mp : metaPlayers) rosterMetaIds.add(mp.metaId);

        for (var e : players.entrySet()) {
            long metaId = e.getKey();
            var pi = e.getValue();
            if (!rosterMetaIds.contains(metaId)) {
                int rel = relationForTeam(pi.teamId, metaId);
                if (rel >= 0) pi.relation = rel;
            }
            var es = entities.get(pi.entityId);
            if (es != null) {
                if (rosterMetaIds.contains(metaId)) {
                    for (var mp : metaPlayers) {
                        if (mp.metaId == metaId) { es.relation = mp.relation; break; }
                    }
                } else if (pi.relation >= 0) {
                    es.relation = pi.relation;
                }
            }
        }
    }

    private void ingestNewPlayers(List<PlayerStateData> players, List<PlayerStateData> bots) {
        for (var psd : players) ingestOneArenaPlayer(psd, false);
        for (var psd : bots) ingestOneArenaPlayer(psd, true);
    }

    // ── Ingest: EntityCreate ───────────────────────────────────────────

    private void ingestEntityCreate(EntityCreatePacket ec, float elapsed) {
        int eid = ec.entityId().value();
        String type = ec.entityType();
        var es = getOrCreateEntity(eid, type);
        es.kind = type; // created kind; a player's Vehicle reuses the Avatar id, so kind is the authoritative marker
        es.vehicleId = ec.vehicleId();
        if (ec.position() != null) {
            es.x = ec.position().x();
            es.y = ec.position().y();
            es.z = ec.position().z();
        }

        var props = ec.props();
        if (props == null) return;

        switch (type) {
            case "Vehicle" -> {
                vehicleCreateCount++;
                // Vehicle owner → Avatar mapping
                if (props.get("owner") instanceof ArgValue.IntVal(long value)) {
                    int ownerEid = (int) value;
                    vehicleToOwner.put(eid, ownerEid);
                    getOrCreateEntity(ownerEid, "Avatar");
                }
                extractHealth(props, eid);
                extractTeam(props, eid);
                // Extract shipConfig if present
                if (props.get("shipConfig") instanceof ArgValue.BlobVal(byte[] value)) {
                    es.shipConfig = value;
                }
                // Captain: crewModifiersCompactParams.paramsId（EntityCreate 时冻结，永不刷新）
                if (props.get("crewModifiersCompactParams") instanceof ArgValue.DictVal(Map<String, ArgValue> cmcp)) {
                    if (cmcp.get("paramsId") instanceof ArgValue.IntVal(long value)) {
                        es.captainParamsId = value;
                    }
                    es.captainSkills = parseLearnedSkills(cmcp.get("learnedSkills"));
                }
            }
            case "Avatar" -> {
                extractHealth(props, eid);
                extractTeam(props, eid);
                // Link to player by meta id if present。注意：15.x 的 accountDBID prop 是账号空间，
                // 与 players 表（按 meta id 索引）不同，只有值恰好是已知 meta id 才关联（兜底，通常不命中）。
                if (props.get("accountDBID") instanceof ArgValue.IntVal(long value)
                    && players.containsKey(value)) {
                    es.metaId = value;
                    es.playerName = players.get(value).username;
                    entityToPlayer.putIfAbsent(eid, new PlayerLink(value, es.playerName));
                    var pi = players.get(value);
                    if (pi != null) pi.entityId = eid;
                }
            }
            case "BattleLogic" -> {
                ingestBattleLogic(props);
            }
            case "InteractiveZone" -> {
                ingestInteractiveZone(eid, props, ec.position(), elapsed);
            }
            case "Building" -> {
                float bx = posX(ec.position());
                float bz = posZ(ec.position());
                int teamId = getIntProp(props, "teamId");
                long paramsId = getLongProp(props, "paramsId");
                boolean alive = getBoolProp(props, "isAlive", true);
                buildings.add(new BuildingState(eid, bx, bz, teamId, paramsId, alive));
            }
            case "SmokeScreen" -> {
                es.smokeRadius = getFloatProp(props, "radius");
                es.smokePoints = new ArrayList<>(List.of(new Vec3(es.x, es.y, es.z)));
                es.activePointIndex = props.containsKey("activePointIndex") ? getIntProp(props, "activePointIndex") : -1;
                smokeScreens.put(eid, es);
            }
            case "WeatherZone", "LocalWeatherZone" -> {
                float wx = posX(ec.position());
                float wz = posZ(ec.position());
                float wr = getFloatProp(props, "radius");
                long wparams = getLongProp(props, "paramsId");
                // Decode name from byte array
                String wname = decodeName(props.get("name"));
                weatherZones.add(new WeatherZoneState(wname, wx, wz, wr, wparams, eid));
            }
            case "BuffZone" -> {
                float bfx = posX(ec.position());
                float bfz = posZ(ec.position());
                float bfr = getFloatProp(props, "radius");
                int bfTeam = getIntProp(props, "teamId");
                boolean bfActive = getBoolProp(props, "isActive", true);
                dropZonePositions.put(eid, new float[]{bfx, bfz});
                buffZones.add(new BuffZoneState(eid, bfx, bfz, bfr, bfTeam, bfActive, elapsed));
            }
        }
    }

    private void ingestBattleLogic(Map<String, ArgValue> props) {
        ArgValue state = props.get("state");
        if (!(state instanceof ArgValue.DictVal(Map<String, ArgValue> entries))) return;

        // Team scores
        ArgValue missions = entries.get("missions");
        if (missions instanceof ArgValue.DictVal(Map<String, ArgValue> entries1)) {
            ArgValue ts = entries1.get("teamsScore");
            if (ts instanceof ArgValue.ArrayVal(List<ArgValue> elements)) {
                for (int i = 0; i < elements.size(); i++) {
                    ArgValue entry = elements.get(i);
                    if (entry instanceof ArgValue.DictVal(Map<String, ArgValue> entries2)) {
                        ArgValue score = entries2.get("score");
                        if (score instanceof ArgValue.IntVal(long value)) {
                            ensureTeamScore(i);
                            teamScores.set(i, new TeamScore(i, value));
                        }
                    }
                }
            }

            // Scoring rules
            teamWinScore = entries1.get("teamWinScore") instanceof ArgValue.IntVal(long value) ? value : 1000;

            // hold: [{ reward, period, cpIndices }] → scoring_rules
            if (entries1.get("hold") instanceof ArgValue.ArrayVal(List<ArgValue> holdElements)
                && !holdElements.isEmpty()) {
                if (holdElements.getFirst() instanceof ArgValue.DictVal(Map<String, ArgValue> hd)) {
                    if (hd.get("reward") instanceof ArgValue.IntVal(long value)) holdReward = value;
                    if (hd.get("period") instanceof ArgValue.FloatVal(double value)) holdPeriod = (float) value;
                    else if (hd.get("period") instanceof ArgValue.IntVal(long value)) holdPeriod = value;
                    if (hd.get("cpIndices") instanceof ArgValue.ArrayVal(List<ArgValue> cpIndices)) {
                        holdCpIndices.clear();
                        for (ArgValue e : cpIndices) {
                            if (e instanceof ArgValue.IntVal(long value)) holdCpIndices.add((int) value);
                        }
                    }
                }
            }
        }

        // Weather zones seeded from BattleLogic state
        if (entries.get("weather") instanceof ArgValue.DictVal(Map<String, ArgValue> wd)) {
            if (wd.get("localWeather") instanceof ArgValue.ArrayVal(List<ArgValue> lwElements)) {
                for (var lwVal : lwElements) {
                    if (lwVal instanceof ArgValue.DictVal(Map<String, ArgValue> lw)) {
                        String name = decodeName(lw.get("name"));
                        float wx = 0, wz = 0, wr = 0;
                        if (lw.get("position") instanceof ArgValue.Vec2Val(float x, float y)) {
                            wx = x;
                            wz = y;
                        } else if (lw.get("position") instanceof ArgValue.ArrayVal(List<ArgValue> pa) && pa.size() >= 2) {
                            wx = floatFromArg(pa.get(0));
                            wz = floatFromArg(pa.get(1));
                        }
                        if (lw.get("radius") instanceof ArgValue.FloatVal(double value)) wr = (float) value;
                        long paramsId = lw.get("paramsId") instanceof ArgValue.IntVal(long value) ? value : 0;
                        weatherZones.add(new WeatherZoneState(name, wx, wz, wr, paramsId, null));
                    }
                }
            }
        }
    }

    private void ingestInteractiveZone(int eid, Map<String, ArgValue> props, Vec3 position, float elapsed) {
        float px = posX(position);
        float pz = posZ(position);
        float radius = getFloatProp(props, "radius");
        int teamId = getIntProp(props, "teamId");
        int type = getIntProp(props, "type");

        // 占领点：componentsState.controlPoint 为 DictVal
        if (props.get("componentsState") instanceof ArgValue.DictVal(Map<String, ArgValue> csd)
            && csd.get("controlPoint") instanceof ArgValue.DictVal(Map<String, ArgValue> d)) {
            int idx = d.get("index") instanceof ArgValue.IntVal(long value) ? (int) value : capturePoints.size();
            var cpState = new CapturePointState();
            cpState.entityId = eid;
            cpState.index = idx;
            cpState.teamId = teamId;
            cpState.position = new float[]{px, pz};
            cpState.radius = radius;

            if (csd.get("captureLogic") instanceof ArgValue.DictVal(Map<String, ArgValue> cld)) {
                applyCpDict(cpState, cld);
            }
            ensureCpIndex(idx);
            capturePoints.set(idx, cpState);
        } else if (type == 12) {
            // 战斗机巡逻圈：单独输出，不再混入 buff_zones
            int ownerId = (int) longOfArg(props.get("ownerId"));
            float leftTime = 0f;
            if (props.get("effectState") instanceof ArgValue.DictVal(Map<String, ArgValue> es)) {
                leftTime = es.get("leftTime") != null ? floatFromArg(es.get("leftTime")) : 0f;
            }
            fighterZones.add(new FighterZoneState(eid, px, pz, radius, teamId, ownerId, leftTime, elapsed));
        } else {
            // buff 掉落点（type=6）
            boolean active = getBoolProp(props, "isActive", true);
            dropZonePositions.put(eid, new float[]{px, pz});
            buffZones.add(new BuffZoneState(eid, px, pz, radius, teamId, active, elapsed));
        }
    }

    private int bpCount;

    private void ingestBasePlayerCreate(BasePlayerCreatePacket bp) {
        int eid = bp.entityId().value();
        getOrCreateEntity(eid, bp.entityType());

        var props = bp.props();
        if (props != null) {
            // Log first BasePlayerCreate to see actual prop names and componentData
            if (bpCount++ == 0) {
                log.debug("First BasePlayerCreate eid={} type={} props={} componentData={}bytes",
                        eid, bp.entityType(),
                        props.keySet(),
                        bp.componentData() != null ? bp.componentData().length : 0);
            }

            // Try to link to player by meta id（prop 值需恰为已知 meta id 才关联）
            for (String key : props.keySet()) {
                if (key.toLowerCase().contains("dbid") || key.toLowerCase().contains("account")
                    || key.toLowerCase().contains("playerid")) {
                    if (props.get(key) instanceof ArgValue.IntVal(long value)) {
                        // Find player name from meta
                        for (var mp : metaPlayers) {
                            if (mp.metaId == value) {
                                var es = getOrCreateEntity(eid, null);
                                es.metaId = value;
                                es.playerName = mp.name;
                                es.relation = mp.relation;
                                entityToPlayer.put(eid, new PlayerLink(value, mp.name));
                                var pi = players.get(value);
                                if (pi != null) pi.entityId = eid;
                                mp.entityId = eid;
                                break;
                            }
                        }
                        break;
                    }
                }
            }
        }
    }

    private void ingestCellPlayerCreate(CellPlayerCreatePacket cp) {
        int eid = cp.entityId().value();
        getOrCreateEntity(eid, cp.entityType());
        var es = entities.get(eid);
        if (es != null) es.vehicleId = cp.vehicleId();

        String type = cp.entityType();
        if ("Avatar".equals(type)) {
            cellPlayerCreateCount++;
            // Match to recording player (relation=0)
            for (var mp : metaPlayers) {
                if (mp.relation == 0 && !entityToPlayer.containsKey(eid)) {
                    entityToPlayer.put(eid, new PlayerLink(mp.metaId, mp.name));
                    var pi = players.get(mp.metaId);
                    if (pi != null) pi.entityId = eid;
                    if (es != null) {
                        es.metaId = mp.metaId;
                        es.playerName = mp.name;
                        es.relation = 0;
                    }
                    mp.entityId = eid;
                    break;
                }
            }
        }

        // Extract health/team from internal properties
        extractHealth(cp.props(), eid);
        extractTeam(cp.props(), eid);
    }

    private void ingestPropertyChange(PropertyDecoder.PropertyChange pc, float elapsed) {
        int eid = pc.entityId().value();
        ArgValue val = pc.value();

        switch (pc.kind()) {
            case HEALTH -> {
                var es = getOrCreateEntity(eid, null);
                es.health = floatFromArg(val);
            }
            case MAX_HEALTH -> {
                var es = getOrCreateEntity(eid, null);
                es.maxHealth = floatFromArg(val);
            }
            case TEAM_ID -> {
                int tid = intFromArg(val);
                getOrCreateEntity(eid, null).teamId = tid;
                var pl = entityToPlayer.get(eid);
                if (pl != null) {
                    var pi = players.get(pl.metaId());
                    if (pi != null) pi.teamId = tid;
                }
                // 占领点易主：InteractiveZone 的 teamId 变更要同步到控制点状态，否则一直停在开局归属
                var cp = capturePointOf(eid);
                if (cp != null) cp.teamId = tid;
            }
            case IS_ALIVE -> getOrCreateEntity(eid, null).isAlive = intFromArg(val) != 0;
            case IS_INVISIBLE -> getOrCreateEntity(eid, null).isInvisible = intFromArg(val) != 0;
            case MAX_DURATION -> {
                if (val instanceof ArgValue.FloatVal(double value)) maxDuration = (float) value;
            }
            case PLAYED_DURATION -> {
                if (val instanceof ArgValue.FloatVal(double value)) playedDuration = (float) value;
            }
            case EXTRA_DURATION -> {
                if (val instanceof ArgValue.FloatVal(double value)) extraDuration = (float) value;
            }
            case FINISH_TYPE -> {
                if (val instanceof ArgValue.StrVal(String value)) finishType = value;
            }
            case MATCH_RESULT -> {
                if (val instanceof ArgValue.StrVal(String value)) matchResult = value;
            }
            // 15.x: onBattleEnd carries no args; win/finish arrive via BattleLogic
            // `battleResult` property: { winnerTeamId, finishReason }.
            case BATTLE_RESULT -> {
                if (val instanceof ArgValue.DictVal(Map<String, ArgValue> d)) {
                    if (d.get("winnerTeamId") instanceof ArgValue.IntVal(long value)) {
                        if (value >= -1) {
                            winningTeam = (int) value;
                            battleResultClock = elapsed;
                        }
                    }
                    if (d.get("finishReason") instanceof ArgValue.IntVal(long value) && value > 0) {
                        finishType = gameConstants.finishTypeName((int) value, version);
                        finishTypeId = (int) value;
                    }
                }
            }
            case BATTLE_STAGE -> {
                // BATTLE_STAGES: 0=Waiting, 1=Battle, 2=Results, 3=Finishing, 4=Ended.
                if (val instanceof ArgValue.IntVal(long value)) {
                    battleStageId = (int) value;
                    if (value == 0 && battleStartClock == 0f) {
                        battleStartClock = elapsed;
                    }
                }
            }
            case TIME_LEFT -> {
                if (val instanceof ArgValue.IntVal(long value)) timeLeft = (float) value;
                else if (val instanceof ArgValue.FloatVal(double value)) timeLeft = (float) value;
            }
            case VISIBILITY_FLAGS -> {
                var es = getOrCreateEntity(eid, null);
                es.visibilityFlags = intFromArg(val);
            }
            case ACTIVE_POINT_INDEX -> {
                var es = smokeScreens.get(eid);
                if (es != null) es.activePointIndex = intFromArg(val);
            }
            case STATE -> traverseStateDict(eid, val, elapsed);
            case SHIP_CONFIG -> {
                // shipConfig 二进制 blob：EntityCreate 已捕获，属性更新时再刷新
                if (val instanceof ArgValue.BlobVal(byte[] value)) {
                    getOrCreateEntity(eid, null).shipConfig = value;
                }
            }
            case VEHICLE_ID -> {
                if (val instanceof ArgValue.IntVal(long value)) {
                    getOrCreateEntity(eid, null).vehicleId = new GameParamId((int) value);
                }
            }
            case OWNER_ID, OTHER -> { /* recorded but not yet handled */ }
        }
    }

    /** Traverse nested state dict for team scores, control points, weather updates. */
    private void traverseStateDict(int eid, ArgValue val, float elapsed) {
        if (!(val instanceof ArgValue.DictVal(Map<String, ArgValue> sd))) return;

        // state.missions.teamsScore
        if (sd.get("missions") instanceof ArgValue.DictVal(Map<String, ArgValue> md)) {
            if (md.get("teamsScore") instanceof ArgValue.ArrayVal(List<ArgValue> tsElements)) {
                for (int i = 0; i < tsElements.size(); i++) {
                    ArgValue entry = tsElements.get(i);
                    if (entry instanceof ArgValue.DictVal(Map<String, ArgValue> ed)) {
                        if (ed.get("score") instanceof ArgValue.IntVal(long value)) {
                            ensureTeamScore(i);
                            teamScores.set(i, new TeamScore(i, value));
                        }
                    }
                }
            }
        }

        // state.controlPoints
        if (sd.get("controlPoints") instanceof ArgValue.ArrayVal(List<ArgValue> cpElements)) {
            for (int i = 0; i < cpElements.size(); i++) {
                ensureCpIndex(i);
                var cp = capturePoints.get(i);
                if (cpElements.get(i) instanceof ArgValue.DictVal(Map<String, ArgValue> cpd)) {
                    applyCpDict(cp, cpd);
                }
            }
        }

        // state.weather.localWeather
        if (sd.get("weather") instanceof ArgValue.DictVal(Map<String, ArgValue> wd)) {
            if (wd.get("localWeather") instanceof ArgValue.ArrayVal(List<ArgValue> lwElements)) {
                for (int i = 0; i < lwElements.size(); i++) {
                    if (lwElements.get(i) instanceof ArgValue.DictVal(Map<String, ArgValue> lw)) {
                        String name = decodeName(lw.get("name"));
                        float wx = 0, wz = 0, wr = 0;
                        if (lw.get("position") instanceof ArgValue.Vec2Val(float x, float y)) {
                            wx = x;
                            wz = y;
                        } else if (lw.get("position") instanceof ArgValue.ArrayVal(List<ArgValue> pa) && pa.size() >= 2) {
                            wx = floatFromArg(pa.get(0));
                            wz = floatFromArg(pa.get(1));
                        }
                        if (lw.get("radius") instanceof ArgValue.FloatVal(double value)) wr = (float) value;
                        long paramsId = lw.get("paramsId") instanceof ArgValue.IntVal(long value) ? value : 0;
                        while (weatherZones.size() <= i) {
                            weatherZones.add(new WeatherZoneState("", 0, 0, 0, 0, null));
                        }
                        weatherZones.set(i, new WeatherZoneState(name, wx, wz, wr, paramsId, null));
                    }
                }
            }
        }
    }

    private void ingestPosition(PositionPacket pos) {
        int eid = pos.entityId().value();
        var es = getOrCreateEntity(eid, null);
        es.x = pos.position().x();
        es.y = pos.position().y();
        es.z = pos.position().z();
        es.heading = pos.rotation().yaw();
    }

    // ── Ingest: PropertyUpdate ─────────────────────────────────────────

    private void ingestPropertyUpdate(PropertyUpdatePacket pu, float elapsed) {
        // 载荷非 pickle：Parser 已解出「位流路径 + 类型化叶子值」（capture-point-audit.md §3），
        // 这里按解码后的 path/action 直接应用。
        NestedUpdate u = pu.update();
        if (u == null) {
            log.debug("PropertyUpdate: entity={} property={} 无解码结果", pu.entityId(), pu.property());
            return;
        }
        String prop = pu.property();
        int eid = pu.entityId().value();
        switch (prop) {
            case "state" -> ingestStatePropertyUpdate(eid, pu.path(), u, elapsed);
            case "componentsState" -> ingestComponentsStateUpdate(eid, pu.path(), u);
            case "points" -> applySmokePoints(eid, u);
            default -> log.debug("PropertyUpdate: entity={} property={} path={} update={}", eid, prop, pu.path(), u);
        }
    }

    /** 烟雾 points 属性更新（apply_smoke_points_update，）。 */
    private void applySmokePoints(int eid, NestedUpdate u) {
        var es = smokeScreens.get(eid);
        if (es == null) return;
        if (u instanceof NestedUpdate.SetRange sr) {
            if (es.smokePoints == null) es.smokePoints = new ArrayList<>();
            while (es.smokePoints.size() < sr.start() + sr.values().size()) {
                es.smokePoints.add(Vec3.ZERO);
            }
            for (int i = 0; i < sr.values().size(); i++) {
                Vec3 pos = smokePoint(sr.values().get(i));
                if (pos != null) es.smokePoints.set(sr.start() + i, pos);
            }
        } else if (u instanceof NestedUpdate.RemoveRange rr) {
            if (es.smokePoints == null) return;
            int end = Math.min(rr.stop(), es.smokePoints.size());
            if (rr.start() < end) es.smokePoints.subList(rr.start(), end).clear();
        }
    }

    /** 单个烟团位置（Vector3/Vector2/Array[2]），无法解析返回 null。 */
    private static Vec3 smokePoint(ArgValue v) {
        if (v instanceof ArgValue.Vec3Val(float x, float y, float z)) return new Vec3(x, y, z);
        if (v instanceof ArgValue.Vec2Val(float x, float z)) return new Vec3(x, 0f, z);
        if (v instanceof ArgValue.ArrayVal(List<ArgValue> arr) && arr.size() >= 2) {
            return new Vec3(floatFromArg(arr.get(0)), 0f, floatFromArg(arr.get(1)));
        }
        return null;
    }

    /** 按解码后的 path/action 直接应用 state 的子字段更新（BattleLogic 与 Vehicle.state 共用）。 */
    private void ingestStatePropertyUpdate(int eid, List<String> path, NestedUpdate u, float elapsed) {
        var keys = new ArrayList<String>();
        var indexes = new ArrayList<Integer>();
        for (var seg : path) {
            if (seg.startsWith("[") && seg.endsWith("]")) {
                indexes.add(Integer.parseInt(seg.substring(1, seg.length() - 1)));
            } else {
                keys.add(seg);
            }
        }
        boolean handled = false;

        // state.missions.teamsScore = [..]（全量数组 SetKey）
        if (keys.size() == 1 && keys.get(0).equals("missions")
            && u instanceof NestedUpdate.SetKey(String key, ArgValue value1) && key.equals("teamsScore")
            && value1 instanceof ArgValue.ArrayVal(List<ArgValue> arr)) {
            for (int i = 0; i < arr.size(); i++) {
                ensureTeamScore(i);
                teamScores.set(i, new TeamScore(i, scoreOf(arr.get(i))));
            }
            handled = true;
        }
        // state.missions.teamsScore[N].score = v（元素 SetKey 标量叶子）
        if (keys.size() == 2 && keys.get(0).equals("missions") && keys.get(1).equals("teamsScore")
            && !indexes.isEmpty() && u instanceof NestedUpdate.SetKey(String key, ArgValue value1) && key.equals("score")
            && value1 instanceof ArgValue.IntVal(long value)) {
            int idx = indexes.getLast();
            ensureTeamScore(idx);
            teamScores.set(idx, new TeamScore(idx, value));
            handled = true;
        }
        // state.missions.teamsScore[N] = {teamId, score}（数组 SetElement 整元素）
        if (keys.size() == 1 && keys.get(0).equals("missions") && indexes.size() == 1
            && u instanceof NestedUpdate.SetElement se) {
            int idx = indexes.getFirst();
            ensureTeamScore(idx);
            teamScores.set(idx, new TeamScore(idx, scoreOf(se.value())));
            handled = true;
        }
        // state.weather.localWeather[N].{position/radius/paramsId}（SetKey 标量叶子 / SetElement）
        if (keys.size() == 2 && keys.get(0).equals("weather") && keys.get(1).equals("localWeather")
            && !indexes.isEmpty()) {
            int idx = indexes.getLast();
            while (weatherZones.size() <= idx) {
                weatherZones.add(new WeatherZoneState("", 0, 0, 0, 0, null));
            }
            var wz = weatherZones.get(idx);
            if (u instanceof NestedUpdate.SetKey(String key, ArgValue value)) {
                switch (key) {
                    case "position" -> {
                        Float x = null, z = null;
                        if (value instanceof ArgValue.Vec2Val(float vx, float vz)) {
                            x = vx;
                            z = vz;
                        } else if (value instanceof ArgValue.ArrayVal(List<ArgValue> av) && av.size() >= 2) {
                            x = floatFromArg(av.get(0));
                            z = floatFromArg(av.get(1));
                        }
                        if (x != null) {
                            weatherZones.set(idx, new WeatherZoneState(wz.name(), x, z, wz.radius(), wz.paramsId(), wz.entityId()));
                        }
                    }
                    case "radius" -> weatherZones.set(idx, new WeatherZoneState(
                            wz.name(), wz.x(), wz.z(), floatFromArg(value), wz.paramsId(), wz.entityId()));
                    case "paramsId" -> weatherZones.set(idx, new WeatherZoneState(
                            wz.name(), wz.x(), wz.z(), wz.radius(), longOfArg(value), wz.entityId()));
                    default -> log.debug("weather.localWeather 更新未处理: key={}", key);
                }
                handled = true;
            } else if (u instanceof NestedUpdate.SetElement se
                       && se.value() instanceof ArgValue.DictVal(Map<String, ArgValue> d)) {
                String name = d.get("name") instanceof ArgValue.BlobVal(byte[] b)
                        ? new String(b, java.nio.charset.StandardCharsets.UTF_8)
                        : wz.name();
                float x = wz.x(), z = wz.z();
                if (d.get("position") instanceof ArgValue.Vec2Val(float vx, float vz)) {
                    x = vx;
                    z = vz;
                } else if (d.get("position") instanceof ArgValue.ArrayVal(List<ArgValue> av) && av.size() >= 2) {
                    x = floatFromArg(av.get(0));
                    z = floatFromArg(av.get(1));
                }
                float r = d.get("radius") != null ? floatFromArg(d.get("radius")) : wz.radius();
                long pid = d.get("paramsId") != null ? longOfArg(d.get("paramsId")) : wz.paramsId();
                weatherZones.set(idx, new WeatherZoneState(name, x, z, r, pid, wz.entityId()));
                handled = true;
            }
        }

        // state.drop.data = SetRange[{zoneId, paramsId, ...}]（掉落区将掉落的 Buff paramsId，）
        if (keys.size() == 2 && keys.get(0).equals("drop") && keys.get(1).equals("data")
            && u instanceof NestedUpdate.SetRange sr) {
            for (ArgValue v : sr.values()) {
                if (v instanceof ArgValue.DictVal(Map<String, ArgValue> d)) {
                    long id = d.get("id") != null ? longOfArg(d.get("id")) : 0;
                    int zoneId = d.get("zoneId") != null ? (int) longOfArg(d.get("zoneId")) : 0;
                    long paramsId = d.get("paramsId") != null ? longOfArg(d.get("paramsId")) : 0;
                    boolean isContested = getBoolProp(d, "isContested", false);
                    float startTime = d.get("startTime") != null ? floatFromArg(d.get("startTime")) : 0f;
                    if (zoneId != 0) {
                        dropEvents.add(new DropEvent(id, zoneId, paramsId, isContested, startTime, elapsed));
                    }
                }
            }
            handled = true;
        }

        // state.drop.picked = SetRange[{paramsId, owners: [...]}]（已捕获 Buff，队伍捕获，）
        if (keys.size() == 2 && keys.get(0).equals("drop") && keys.get(1).equals("picked")
            && u instanceof NestedUpdate.SetRange sr) {
            for (ArgValue v : sr.values()) {
                if (v instanceof ArgValue.DictVal(Map<String, ArgValue> d)) {
                    long paramsId = d.get("paramsId") != null ? longOfArg(d.get("paramsId")) : 0;
                    if (d.get("owners") instanceof ArgValue.ArrayVal(List<ArgValue> owners) && !owners.isEmpty()) {
                        int ownerEid = (int) longOfArg(owners.getFirst());
                        var link = entityToPlayer.get(ownerEid);
                        if (link != null) {
                            var pi = players.get(link.metaId());
                            if (pi != null && pi.teamId >= 0) {
                                capturedBuffs.add(new CapturedBuff(paramsId, pi.teamId, elapsed));
                            }
                        }
                    }
                }
            }
            handled = true;
        }

        // ── Vehicle.state 子字段（识别并应用，不再当未识别丢弃）────────────────
        // state.battery.energy = v（主炮能量，FloatVal）
        if (keys.size() == 1 && keys.getFirst().equals("battery")
            && u instanceof NestedUpdate.SetKey(String key, ArgValue value) && key.equals("energy")
            && value instanceof ArgValue.FloatVal(double energy)) {
            getOrCreateEntity(eid, null).batteryEnergy = (float) energy;
            handled = true;
        }
        // state.atba.atbaTargets = [..]（全量数组 SetKey）
        if (keys.size() == 1 && keys.getFirst().equals("atba")
            && u instanceof NestedUpdate.SetKey(String key, ArgValue value) && key.equals("atbaTargets")
            && value instanceof ArgValue.ArrayVal(List<ArgValue> targets)) {
            var es = getOrCreateEntity(eid, null);
            es.atbaTargets = new ArrayList<>(targets.size());
            for (ArgValue t : targets) es.atbaTargets.add(longOfArg(t));
            handled = true;
        }
        // state.atba.atbaTargets[N] = v（数组元素 SetElement / SetRange）
        if (keys.size() == 2 && keys.getFirst().equals("atba") && keys.get(1).equals("atbaTargets")
            && !indexes.isEmpty()) {
            var es = getOrCreateEntity(eid, null);
            if (es.atbaTargets == null) es.atbaTargets = new ArrayList<>();
            if (u instanceof NestedUpdate.SetElement se) {
                int idx = indexes.getLast();
                while (es.atbaTargets.size() <= idx) es.atbaTargets.add(0L);
                es.atbaTargets.set(idx, longOfArg(se.value()));
                handled = true;
            } else if (u instanceof NestedUpdate.SetRange(int start, int stop, List<ArgValue> values)) {
                while (es.atbaTargets.size() <= stop) es.atbaTargets.add(0L);
                for (int i = 0; i < values.size() && start + i <= stop; i++) {
                    es.atbaTargets.set(start + i, longOfArg(values.get(i)));
                }
                handled = true;
            }
        }
        // state.decals.shotDecals[N] = {id, decal}（命中弹痕，外观数据仅计数）
        if (keys.size() == 2 && keys.getFirst().equals("decals") && keys.get(1).equals("shotDecals")) {
            var es = getOrCreateEntity(eid, null);
            if (u instanceof NestedUpdate.SetElement se) {
                es.shotDecals = Math.max(es.shotDecals, indexes.getLast() + 1);
            } else if (u instanceof NestedUpdate.SetRange sr) {
                es.shotDecals = Math.max(es.shotDecals, sr.stop() + 1);
            }
            handled = true;
        }
        // state.weather.globalWeather = {item}（全局天气切换事件，未建模，识别即止）
        if (keys.size() == 2 && keys.getFirst().equals("weather") && keys.get(1).equals("globalWeather")) {
            handled = true;
        }

        if (!handled) {
            log.debug("state 更新未识别: path={} update={}", path, u);
        }
    }

    private void ingestComponentsStateUpdate(int entityId, List<String> path, NestedUpdate u) {
        // componentsState.captureLogic.{field} = v
        if (path.size() == 1 && path.getFirst().equals("captureLogic")
            && u instanceof NestedUpdate.SetKey(String key, ArgValue value)) {
            CapturePointState target = capturePointOf(entityId);
            if (target == null) {
                log.debug("componentsState 更新找不到对应占领点: entity={} key={}", entityId, key);
                return;
            }
            switch (key) {
                case "hasInvaders" -> target.hasInvaders = longOfArg(value) != 0;
                case "invaderTeam" -> target.invaderTeam = longOfArg(value);
                case "progress" -> target.progress = progressOfArg(value);
                case "bothInside" -> target.bothInside = longOfArg(value) != 0;
                case "isEnabled" -> target.isEnabled = longOfArg(value) != 0;
                case "captureSpeed" -> target.captureSpeed = floatFromArg(value);
                default -> log.debug("componentsState captureLogic 更新未处理: key={} value={}", key, value);
            }
        } else {
            log.debug("componentsState 更新未识别: entity={} path={} update={}", entityId, path, u);
        }
    }

    /** TEAM_SCORE 元素/字段取 score 值。 */
    private static long scoreOf(ArgValue v) {
        if (v instanceof ArgValue.IntVal(long value)) return value;
        if (v instanceof ArgValue.FloatVal(double value)) return value > 0 ? (long) value : 0;
        if (v instanceof ArgValue.DictVal(Map<String, ArgValue> d)
            && d.get("score") instanceof ArgValue.IntVal(long value)) return value;
        return 0;
    }

    /** 占领点 progress 是 FLOAT（旧 def 可能为 (value, pointsPerSecond) 二元组），取第一项。 */
    private static float progressOfArg(ArgValue v) {
        return switch (v) {
            case ArgValue.FloatVal(double value) -> (float) value;
            case ArgValue.IntVal(long value) -> (float) value;
            case ArgValue.ArrayVal(List<ArgValue> elements) when !elements.isEmpty() -> floatFromArg(elements.getFirst());
            case ArgValue.TupleVal(List<ArgValue> elements) when !elements.isEmpty() -> floatFromArg(elements.getFirst());
            case ArgValue.DictVal(Map<String, ArgValue> d) when d.get("progress") != null -> progressOfArg(d.get("progress"));
            default -> 0f;
        };
    }

    /** ArgValue → long。 */
    private static long longOfArg(ArgValue v) {
        return switch (v) {
            case ArgValue.IntVal iv -> iv.value();
            case ArgValue.FloatVal fv -> (long) fv.value();
            case ArgValue.BoolVal bv -> bv.value() ? 1 : 0;
            default -> 0;
        };
    }

    // ── Finish ─────────────────────────────────────────────────────────

    /** Called after all packets have been processed. */
    public void finish() {
        // 终局补算 relation：人机/增援可能在 arena 名册（携带 teamId）之前就 spawn，
        // 当时 selfTeamId 还推不出来，relation 会停在 -1（或旧逻辑的 0）。
        // 这里在全部包处理完后统一按 teamId 相对录制者阵营重算一次，
        // 保证 players 表与 minimap 的 side 分类都正确。
        reconcileRelations();

        // Played/extra duration, rs: battle start (BattleStage
        // → Waiting) through match end (battleResult clock, else BattleEnd clock).
        // 0 作为"未设置"哨兵（战斗开始/结束时钟实际都远大于 0）。
        if (battleStartClock != 0f) {
            float matchEnd = battleResultClock != 0f ? battleResultClock : battleEndClock;
            if (matchEnd != 0f) playedDuration = matchEnd - battleStartClock;
        }
        if (battleResultClock != 0f && battleEndClock != 0f && battleEndClock > battleResultClock) {
            extraDuration = battleEndClock - battleResultClock;
        }

        // Match result (Win/Loss/Draw) from winning team vs the recording player's team.
        // 触发条件用 matchFinished（onBattleEnd / BattleLogic.battleResult / 0x22 兜底三选一），
        // 而非 battleEndClock——15.8 实测无 onBattleEnd 包，battleEndClock 恒 0，仅靠 clock 会漏判。
        if (matchResult == null && matchFinished) {
            int selfTeam = -1;
            for (var pi : players.values()) {
                if (pi.relation == 0) {
                    selfTeam = pi.teamId;
                    break;
                }
            }
            if (selfTeam >= 0) {
                if (winningTeam == -1) matchResult = "Draw";
                else if (winningTeam == selfTeam) matchResult = "Win";
                else matchResult = "Loss";
            }
        }

        log.info("BattleWorld finish: {} entities, {} players, {} kills, {} damage, {} chat, {} consumables",
                entities.size(), players.size(), killLog.size(),
                damageEvents.size(), chatLog.size(), consumableLog.size());
        log.debug("  Vehicle Creates: {}, CellPlayer Creates: {}", vehicleCreateCount, cellPlayerCreateCount);
        log.debug("  Entity types: {}", entityTypes);
        log.debug("  Capture points: {}, Buff zones: {}, Weather zones: {}, Buildings: {}",
                capturePoints.size(), buffZones.size(), weatherZones.size(), buildings.size());
        log.debug("  Salvos: {}, Torpedoes: {}, Shot hits: {}, Planes: {}, Wards: {}, Ribbons: {}, Voice lines: {}",
                firedSalvos.size(), torpedoes.size(), shotHits.size(),
                planeEvents.size(), activeWards.size(), ribbonLog.size(), voiceLineLog.size());
    }

    // ── Helpers: Entity management ─────────────────────────────────────

    /**
     * 消费当前状态，产出一个可序列化的终局快照（
     * {@code BattleWorld::into_report()}）。应在 {@link #finish()} 之后调用。
     */
    public BattleSnapshot intoReport() {
        var playerSnapshots = new ArrayList<BattleSnapshot.Player>();
        for (var e : players.entrySet()) {
            var pi = e.getValue();
            var es = entities.get(pi.entityId);
            boolean dead = es != null && !es.isAlive;
            // 伤害按 aggressor 实体 id（Vehicle）记账，玩家查询需反查其战舰实体，
            // 否则独立战舰实体与 Avatar 分离时伤害会漏算（对齐 BattleReportBuilder）。
            int vehicleEid = resolveVehicleEid(pi.entityId);
            double damage = damageByAggressor.getOrDefault(vehicleEid, List.of())
                    .stream().mapToDouble(DamageEvent::amount).sum();
            playerSnapshots.add(new BattleSnapshot.Player(
                    accountIdOf(e.getKey()), pi.username, pi.entityId, pi.teamId, pi.relation,
                    es != null && es.isBot, dead, damage));
        }
        playerSnapshots.sort(Comparator.comparingLong(BattleSnapshot.Player::dbId));

        var killSnapshots = killLog.stream()
                .map(k -> new BattleSnapshot.Kill(k.clock(), k.killerEid(), k.killerName(),
                        k.victimEid(), k.victimName(), k.cause()))
                .toList();
        var chatSnapshots = chatLog.stream()
                .map(c -> new BattleSnapshot.Chat(c.clock(), accountIdOf(c.metaId()), c.senderName(), c.channel(), c.message()))
                .toList();
        var cpSnapshots = capturePoints.stream()
                .map(cp -> new BattleSnapshot.CapturePoint(cp.index, cp.teamId, cp.invaderTeam,
                        cp.progress, cp.isEnabled,
                        cp.position != null && cp.position.length >= 2 ? cp.position[0] : 0,
                        cp.position != null && cp.position.length >= 2 ? cp.position[1] : 0))
                .toList();
        var deadShipSnapshots = deadShips.stream()
                .map(ds -> new BattleSnapshot.DeadShip(ds.clock(), ds.victimId(), ds.x(), ds.z()))
                .toList();

        long arenaIdLong = 0;
        if (arenaId != null) {
            try {
                arenaIdLong = Long.parseLong(arenaId);
            } catch (NumberFormatException ignored) {
            }
        }

        return new BattleSnapshot(
                version.toString(),
                mapName,
                arenaIdLong,
                gameMode,
                meta.gameType(),
                matchGroup,
                winningTeam,
                finishType,
                matchResult,
                maxDuration,
                playedDuration,
                extraDuration,
                battleStartClock,
                playerSnapshots,
                killSnapshots,
                chatSnapshots,
                damageEvents.size(),
                consumableLog.size(),
                ribbonLog.size(),
                voiceLineLog.size(),
                firedSalvos.size(),
                torpedoes.size(),
                shotHits.size(),
                planeEvents.size(),
                activeWards.size(),
                cpSnapshots,
                buffZones.size(),
                weatherZones.size(),
                buildings.size(),
                deadShipSnapshots
        );
    }

    /** 反查 vehicleToOwner 得到玩家战舰实体 id；玩家船复用 Avatar id 时就是它自己。 */
    public int resolveVehicleEid(int playerEntityId) {
        for (var e : vehicleToOwner.entrySet()) {
            if (e.getValue() == playerEntityId) return e.getKey();
        }
        return playerEntityId;
    }

    // ── Dumper 公开访问器（BattleWorld read API）─────────────

    public GameClock currentClock() {
        return currentClock;
    }

    /** meta 花名册（从 ReplayMeta.vehicles[] 预种子，arena 名册到达后回填 accountId/entityId）。 */
    public List<MetaPlayer> metaPlayers() {
        return metaPlayers;
    }

    public GameConstantsProvider constants() {
        return constants;
    }

    /** 回放版本（常量布局按版本解析）。 */
    public Version version() {
        return version;
    }

    /** 统一常量布局管理器（id→名称），见 {@link GameConstants}。 */
    public GameConstants gameConstants() {
        return gameConstants;
    }

    public String arenaId() {
        return arenaId;
    }

    public String mapName() {
        return mapName;
    }

    public long mapArenaId() {
        return mapArenaId;
    }

    public int gameMode() {
        return gameMode;
    }

    public String matchGroup() {
        return matchGroup;
    }

    public int winningTeam() {
        return winningTeam;
    }

    public String finishType() {
        return finishType;
    }

    public String matchResult() {
        return matchResult;
    }

    public float maxDuration() {
        return maxDuration;
    }

    public float playedDuration() {
        return playedDuration;
    }

    public float extraDuration() {
        return extraDuration;
    }

    public float battleStartClock() {
        return battleStartClock;
    }

    public float battleResultClock() {
        return battleResultClock;
    }

    public float battleEndClock() {
        return battleEndClock;
    }

    public boolean matchFinished() {
        return matchFinished;
    }

    public int finishTypeId() {
        return finishTypeId;
    }

    public String battleResultsJson() {
        return battleResultsJson;
    }

    public List<DamageStatEntry> selfDamageStats() {
        return selfDamageStats;
    }

    public float timeLeft() {
        return timeLeft;
    }

    public Map<Integer, EntityState> entities() {
        return entities;
    }

    public Map<Long, PlayerInfo> players() {
        return players;
    }

    /**
     * 战斗内 meta id → 账号 ID（accountDBID）。
     * 未知时回退为 meta id 本身（保证输出非 0，且与传入值同空间一致）。
     */
    public long accountIdOf(long metaId) {
        var pi = players.get(metaId);
        if (pi != null && pi.accountId != 0) return pi.accountId;
        var arena = arenaPlayers.get(metaId);
        return arena != null && arena.dbId() != 0 ? arena.dbId() : metaId;
    }

    public Map<Integer, PlayerLink> entityToPlayer() {
        return entityToPlayer;
    }

    public Map<Integer, Integer> vehicleToOwner() {
        return vehicleToOwner;
    }

    public Map<Long, PlayerStateData> arenaPlayers() {
        return arenaPlayers;
    }

    public List<TeamScore> teamScores() {
        return teamScores;
    }

    public List<KillRecord> killLog() {
        return killLog;
    }

    public List<DamageEvent> damageEvents() {
        return damageEvents;
    }

    public Map<Integer, List<DamageEvent>> damageByAggressor() {
        return damageByAggressor;
    }

    public List<ChatEvent> chatLog() {
        return chatLog;
    }

    public List<ConsumableEvent> consumableLog() {
        return consumableLog;
    }

    public List<CapturePointState> capturePoints() {
        return capturePoints;
    }

    public List<BuffZoneState> buffZones() {
        return buffZones;
    }

    public List<FighterZoneState> fighterZones() {
        return fighterZones;
    }

    public List<DropEvent> dropEvents() {
        return dropEvents;
    }

    public Map<Integer, float[]> dropZonePositions() {
        return dropZonePositions;
    }

    public List<WeatherZoneState> weatherZones() {
        return weatherZones;
    }

    public List<BuildingState> buildings() {
        return buildings;
    }

    public List<DeadShipRecord> deadShips() {
        return deadShips;
    }

    public List<CapturedBuff> capturedBuffs() {
        return capturedBuffs;
    }

    public List<ArtillerySalvo> firedSalvos() {
        return firedSalvos;
    }

    public List<TorpedoRecord> torpedoes() {
        return torpedoes;
    }

    public Map<Long, TorpedoRecord> activeTorpedoes() {
        return activeTorpedoes;
    }

    private static long torpedoKey(int ownerId, int shotId) {
        return ((long) ownerId << 32) | (shotId & 0xFFFFFFFFL);
    }

    public List<ShotHitRecord> shotHits() {
        return shotHits;
    }

    public List<PlaneRecord> planeEvents() {
        return planeEvents;
    }

    public Map<Long, PlaneState> activePlanes() {
        return activePlanes;
    }

    public Map<Long, WardState> activeWards() {
        return activeWards;
    }

    public List<VoiceLineEvent> voiceLineLog() {
        return voiceLineLog;
    }

    public List<RibbonEvent> ribbonLog() {
        return ribbonLog;
    }

    public Set<String> entityTypes() {
        return entityTypes;
    }

    public Map<Integer, EntityState> smokeScreens() {
        return smokeScreens;
    }

    public int battleStageId() {
        return battleStageId;
    }

    public long teamWinScore() {
        return teamWinScore;
    }

    public long holdReward() {
        return holdReward;
    }

    public float holdPeriod() {
        return holdPeriod;
    }

    public List<Integer> holdCpIndices() {
        return holdCpIndices;
    }

    /**
     * 存活实体按 kind 统计，对应 entity_kinds：只数携带
     * Vehicle/Building/SmokeScreen 类型组件且仍存活的实体。玩家船复用 Avatar id，
     * 故以 EntityCreate 时记录的 {@code kind} 为准。
     */
    public int entityKinds() {
        return (int) entities.values().stream()
                .filter(es -> es.kind != null)
                .filter(es -> switch (es.kind) {
                    case "Vehicle", "Building", "SmokeScreen" -> true;
                    default -> false;
                })
                .count();
    }

    EntityState getOrCreateEntity(int eid, String type) {
        var e = entities.get(eid);
        if (e == null) {
            e = new EntityState(new EntityId(eid));
            e.type = (type != null ? type : "Unknown");
            entities.put(eid, e);
        } else if (type != null && "Unknown".equals(e.type)) {
            e.type = type;
        }
        return e;
    }

    // ── Helpers: Resources ─────────────────────────────────────────────

    private void ensureTeamScore(int index) {
        while (teamScores.size() <= index) {
            teamScores.add(new TeamScore(teamScores.size(), 0));
        }
    }

    /** 按 InteractiveZone 实体 id 找控制点；不是控制点返回 null。 */
    private CapturePointState capturePointOf(int entityId) {
        for (var cp : capturePoints) {
            if (cp.entityId == entityId) return cp;
        }
        return null;
    }

    private void ensureCpIndex(int index) {
        while (capturePoints.size() <= index) {
            capturePoints.add(new CapturePointState());
        }
    }

    // ── Helpers: Property extraction ───────────────────────────────────

    private void extractHealth(Map<String, ArgValue> props, int eid) {
        var es = getOrCreateEntity(eid, null);
        ArgValue h = props.get("health");
        if (h instanceof ArgValue.FloatVal(double value3)) es.health = (float) value3;
        else if (h instanceof ArgValue.IntVal(long value)) es.health = (float) value;

        ArgValue mh = props.get("maxHealth");
        if (mh instanceof ArgValue.FloatVal(double value2)) es.maxHealth = (float) value2;
        else if (mh instanceof ArgValue.IntVal(long value)) es.maxHealth = (float) value;

        ArgValue alive = props.get("isAlive");
        if (alive instanceof ArgValue.IntVal(long value1)) es.isAlive = value1 != 0;
        else if (alive instanceof ArgValue.BoolVal(boolean value)) es.isAlive = value;
    }

    private void extractTeam(Map<String, ArgValue> props, int eid) {
        ArgValue t = props.get("teamId");
        if (t instanceof ArgValue.IntVal(long value)) {
            getOrCreateEntity(eid, null).teamId = (int) value;
        }
    }

    /**
     * 解析 {@code crewModifiersCompactParams.learnedSkills}：0.10.0+ 为 6 舰种 skill-type id 数组，
     * 0.9.x 前为 u64 位掩码（位 i → skill type i+1，应用到全部舰种）。无法解析返回 null。
     */
    private static CommanderSkills parseLearnedSkills(ArgValue learnedSkills) {
        if (learnedSkills instanceof ArgValue.ArrayVal(List<ArgValue> species) && species.size() >= 6) {
            return new CommanderSkills(
                    skillTypeIds(species.get(0)), skillTypeIds(species.get(1)), skillTypeIds(species.get(2)),
                    skillTypeIds(species.get(3)), skillTypeIds(species.get(4)), skillTypeIds(species.get(5)));
        }
        if (learnedSkills instanceof ArgValue.IntVal(long mask)) {
            var ids = new ArrayList<Integer>();
            for (int i = 0; i < 64; i++) {
                if ((mask & (1L << i)) != 0) ids.add(i + 1);
            }
            return new CommanderSkills(ids, ids, ids, ids, ids, ids);
        }
        return null;
    }

    private static List<Integer> skillTypeIds(ArgValue arr) {
        if (!(arr instanceof ArgValue.ArrayVal(List<ArgValue> elements))) return List.of();
        var out = new ArrayList<Integer>(elements.size());
        for (var e : elements) {
            if (e instanceof ArgValue.IntVal(long v)) out.add((int) v);
        }
        return out;
    }

    private void applyCpDict(CapturePointState s, Map<String, ArgValue> dict) {
        ArgValue v;
        v = dict.get("hasInvaders");
        if (v != null) s.hasInvaders = longOfArg(v) != 0;
        v = dict.get("invaderTeam");
        if (v != null) s.invaderTeam = longOfArg(v);
        v = dict.get("progress");
        if (v instanceof ArgValue.FloatVal(double value2)) s.progress = (float) value2;
        else if (v instanceof ArgValue.ArrayVal(List<ArgValue> elements) && elements.size() >= 2) {
            s.progress = floatFromArg(elements.getFirst());
        }
        v = dict.get("bothInside");
        if (v != null) s.bothInside = longOfArg(v) != 0;
        v = dict.get("isEnabled");
        if (v != null) s.isEnabled = longOfArg(v) != 0;
    }

    // ── Static helpers ─────────────────────────────────────────────────

    /** 位置 x，null 安全（无位置视为 0）。 */
    static float posX(Vec3 p) {
        return p != null ? p.x() : 0f;
    }

    /** 位置 z，null 安全（无位置视为 0）。 */
    static float posZ(Vec3 p) {
        return p != null ? p.z() : 0f;
    }

    static int intFromArg(ArgValue v) {
        return switch (v) {
            case ArgValue.IntVal iv -> (int) iv.value();
            case ArgValue.FloatVal fv -> (int) fv.value();
            case ArgValue.BoolVal bv -> bv.value() ? 1 : 0;
            case null, default -> 0;
        };
    }

    static float floatFromArg(ArgValue v) {
        return switch (v) {
            case ArgValue.FloatVal fv -> (float) fv.value();
            case ArgValue.IntVal iv -> (float) iv.value();
            case null, default -> 0f;
        };
    }

    static int getIntProp(Map<String, ArgValue> props, String key) {
        ArgValue v = props.get(key);
        return v != null ? intFromArg(v) : 0;
    }

    static long getLongProp(Map<String, ArgValue> props, String key) {
        ArgValue v = props.get(key);
        return v instanceof ArgValue.IntVal(long value) ? value : 0;
    }

    static float getFloatProp(Map<String, ArgValue> props, String key) {
        ArgValue v = props.get(key);
        return v != null ? floatFromArg(v) : 0f;
    }

    static boolean getBoolProp(Map<String, ArgValue> props, String key, boolean def) {
        ArgValue v = props.get(key);
        if (v instanceof ArgValue.BoolVal(boolean value1)) return value1;
        if (v instanceof ArgValue.IntVal(long value)) return value != 0;
        return def;
    }

    static String decodeName(ArgValue val) {
        return switch (val) {
            case ArgValue.ArrayVal arr -> {
                byte[] bytes = new byte[arr.elements().size()];
                for (int i = 0; i < arr.elements().size(); i++) {
                    bytes[i] = (byte) intFromArg(arr.elements().get(i));
                }
                yield new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            }
            case ArgValue.StrVal sv -> sv.value();
            case null, default -> "";
        };
    }
}
