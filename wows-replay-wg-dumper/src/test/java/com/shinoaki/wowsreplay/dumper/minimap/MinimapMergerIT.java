package com.shinoaki.wowsreplay.dumper.minimap;

import com.shinoaki.wowsreplay.core.JsonMapper;
import com.shinoaki.wowsreplay.core.ReplayFile;
import com.shinoaki.wowsreplay.core.data.WowsInfo;
import com.shinoaki.wowsreplay.core.spec.GameDataCache;
import com.shinoaki.wowsreplay.core.spi.EntitySpecProvider;
import com.shinoaki.wowsreplay.core.spi.GameConstantsProvider;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 双回放 minimap 移动数据合并集成测试：wg_15.6/热点 双方全员 18 视角。
 * frames 只用主/副两份（各提本方、敌我 side 相对主视角），其余流全量用户去重。
 */
@Slf4j
class MinimapMergerIT {

    private static final String WOWS_DATA_PATH = "temp/wows-data";
    private static final String MULTI_VIEW_DIR = "temp/wg_15.6/热点";

    private static EntitySpecProvider specProvider;
    private static GameConstantsProvider constants;
    private static WowsInfo wowsInfo;
    private static List<Path> files;

    @BeforeAll
    static void setUp() throws Exception {
        files = multiViewFiles();
        var first = ReplayFile.fromFile(files.get(0), resolve(WOWS_DATA_PATH));
        assertNotNull(GameDataCache.resolveGameDataDir(first), "游戏数据未找到");
        var cache = GameDataCache.withMaxSize(4);
        var gd = cache.gameData(first);
        specProvider = gd.entitySpecs();
        constants = gd.constants();
        wowsInfo = gd.wowsInfo();
    }

    private static Path resolve(String path) {
        return Path.of(System.getProperty("user.dir")).getParent().resolve(path);
    }

    private static List<Path> multiViewFiles() throws IOException {
        return Files.list(resolve(MULTI_VIEW_DIR))
            .filter(p -> p.toString().endsWith(".wowsreplay"))
            .sorted()
            .toList();
    }

    @Test
    @DisplayName("主副时钟起点差约 26 秒时，敌方船位仍与主视角亲眼看到的位置一致，齐射不重复")
    void enemyPositionsFollowPrimaryClock() throws Exception {
        var primary = ReplayFile.fromFile(files.get(16));
        var secondary = ReplayFile.fromFile(files.get(4));

        // 主视角自己看到的敌船位置：metaId → 时钟 → 位置
        var seen = new HashMap<Long, Map<Float, MinimapOutput.MinimapEntity>>();
        for (var f : new MinimapExtractor(specProvider, constants, primary).extractCompressed().frames()) {
            for (var e : f.entities()) {
                if (e.visible()) seen.computeIfAbsent(e.metaId(), k -> new HashMap<>()).put(f.clock(), e);
            }
        }

        var out = new MinimapMerger(specProvider, constants, List.of(primary, secondary), wowsInfo).merge();
        var distances = new ArrayList<Double>();
        for (var f : out.frames()) {
            for (var e : f.entities()) {
                var own = e.side() == 2 ? seen.getOrDefault(e.metaId(), Map.of()).get(f.clock()) : null;
                if (own != null) distances.add(Math.hypot(own.x() - e.x(), own.y() - e.y()));
            }
        }
        distances.sort(null);
        assertTrue(distances.size() > 1000, "对照点太少: " + distances.size());
        // 坐标是地图比例；不对齐时钟时中位数约 0.042
        double p99 = distances.get(distances.size() * 99 / 100);
        assertTrue(p99 < 0.01, "敌方船位偏差 p99=" + p99);

        // 合并后的齐射：每发只出现一次
        var firing = out.firingEvents();
        assertEquals(firing.stream().mapToInt(e -> e.shots().size()).sum(), firing.stream()
            .flatMap(e -> e.shots().stream().map(shot -> e.ownerMetaId() + "|" + shot.shotId())).distinct().count());
    }

    @Test
    @DisplayName("双回放 minimap 合并：帧含敌我双方 side，其余流全量去重")
    void mergeMinimapFriendlyPerSide() throws Exception {
        var replays = files.stream().map(p -> {
            try {
                return ReplayFile.fromFile(p);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).toList();

        var out = new MinimapMerger(specProvider, constants, replays).merge();

        assertNotNull(out, "应有合并输出");
        assertFalse(out.frames().isEmpty(), "应有合并帧");

        boolean hasFriendly = false;
        boolean hasEnemy = false;
        int entities = 0;
        for (var f : out.frames()) {
            for (var e : f.entities()) {
                entities++;
                if (e.side() == 0 || e.side() == 1) hasFriendly = true;
                if (e.side() == 2) hasEnemy = true;
            }
        }
        assertTrue(entities > 0, "帧里应有船位");
        assertTrue(hasFriendly, "应有本方（side 0/1）移动数据");
        assertTrue(hasEnemy, "应有敌方（side 2）移动数据");

        // 其余流来自全量用户去重
        log.info("合并 minimap: frames={} entities={} firing={} damage={} shot_hits={} dead_ships={}",
            out.frames().size(), entities, out.firingEvents().size(), out.damageEvents().size(),
            out.shotHits().size(), out.deadShips().size());
        assertFalse(out.damageEvents().isEmpty(), "应有全量去重的伤害事件");
        assertNotNull(JsonMapper.toJson(out), "Merged minimap 应可序列化");
    }
}
