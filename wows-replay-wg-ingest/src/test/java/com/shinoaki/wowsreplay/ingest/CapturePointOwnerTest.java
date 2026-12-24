package com.shinoaki.wowsreplay.ingest;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.core.ReplayMeta;
import com.shinoaki.wowsreplay.core.decode.DecodedPayload;
import com.shinoaki.wowsreplay.core.decode.PropertyDecoder;
import com.shinoaki.wowsreplay.core.model.EntityId;
import com.shinoaki.wowsreplay.core.model.GameClock;
import com.shinoaki.wowsreplay.core.model.Version;
import com.shinoaki.wowsreplay.core.types.ArgValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 占领点归属随 InteractiveZone.teamId 变更更新（不依赖回放文件）。 */
class CapturePointOwnerTest {

    private final BattleWorld world = new BattleWorld(
        JsonMapper.fromJson("{}", ReplayMeta.class), new Version(15, 6, 0, 0));

    @Test
    @DisplayName("占领点易主后 teamId 同步更新，其他占领点不受影响")
    void ownerFollowsTeamIdChange() {
        var a = capturePoint(501, 0);
        var b = capturePoint(502, 1);

        changeTeam(501, 1);
        assertEquals(1, a.teamId, "A 点被 1 队占领");
        assertEquals(-1, b.teamId, "B 点仍为中立");

        changeTeam(501, 0);
        assertEquals(0, a.teamId, "A 点被 0 队夺回");
    }

    @Test
    @DisplayName("非占领点实体的 teamId 变更不影响占领点")
    void otherEntitiesDoNotTouchCapturePoints() {
        var a = capturePoint(501, 0);
        changeTeam(777, 1);
        assertEquals(-1, a.teamId);
        assertEquals(1, world.entities.get(777).teamId);
    }

    private CapturePointState capturePoint(int entityId, int index) {
        var cp = new CapturePointState();
        cp.entityId = entityId;
        cp.index = index;
        world.capturePoints.add(cp);
        return cp;
    }

    private void changeTeam(int entityId, int team) {
        world.process(new DecodedPayload.PropertyChangePayload(new PropertyDecoder.PropertyChange(
            new EntityId(entityId), "teamId", PropertyDecoder.Kind.TEAM_ID, new ArgValue.IntVal(team))),
            new GameClock(10f));
    }
}
