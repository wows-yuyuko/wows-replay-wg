package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 各型号数值 / 弹药表（05 §3.8）：15.10 实数据；缺样本 → 整类 skip。 */
class VariantsRealDataTest {

    static final Path SAMPLE = Path.of("..", "temp", "wows-data", "data-15.10.0.0.13533378", "live", "GameParams.data");

    static GameParamsIndex index;

    @BeforeAll
    static void load() throws Exception {
        assumeTrue(Files.isRegularFile(SAMPLE), "sample missing: " + SAMPLE.toAbsolutePath());
        var decoded = GameParamsPickleReader.read(GameParamsFile.read(SAMPLE).pickle());
        index = GameParamsIndex.build(GameParamsRoot.baseDict(decoded.value()), new ArrayList<>());
    }

    private static Ship ship(Param p) {
        return ShipMapper.toShip(p, index, new Fields(new ArrayList<>()));
    }

    private static Ship byIndex(String shipIndex) {
        return index.all().stream().filter(p -> p.type() == ParamType.SHIP && shipIndex.equals(p.index()))
                .findFirst().map(VariantsRealDataTest::ship).orElseThrow();
    }

    private static ShipVo vo(String shipIndex) {
        Ship s = byIndex(shipIndex);
        var stats = Orchestrator.shipStats(s, index);
        var derived = Derived.core(s, Selection.stock(s), stats, ModifierBundle.identity(),
                Derived.StockRanges.fromStockCard(stats));
        return ShipVoAssembler.assemble(s, stats, derived, index);
    }

    /** 白板型号的数值必须和白板卡面完全相同：两处是同一套计算，不能各说各的。 */
    @Test
    void stockVariantEqualsStockCardForEveryShip() {
        int ships = 0, guns = 0, torpedoes = 0;
        var bad = new ArrayList<String>();
        for (Param p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship s = ship(p);
            ShipVo.Variants v = VariantsBuilder.build(s, index);
            if (v == null) continue;
            Selection stock = Selection.stock(s);
            ShipVo.Blueprint card = Orchestrator.shipStats(s, index).toBlueprint();
            for (var h : v.hulls()) {
                if (!h.key().equals(stock.hull())) continue;
                ships++;
                if (!Objects.equals(h.durability(), card.durability())
                        || !Objects.equals(h.visibility(), withoutMainGun(card.visibility()))
                        || !Objects.equals(h.secondaries(), card.secondaries())) bad.add(p.name() + " hull");
                for (var m : h.mobility()) {
                    if (Objects.equals(m.engine(), stock.engine()) && card.mobility() != null
                            && !Objects.equals(m.speed(), card.mobility().speed())) bad.add(p.name() + " speed");
                }
                for (var sec : h.survivability() == null ? List.<ShipVo.Section>of() : h.survivability().sections()) {
                    if (sec.hp() != null && sec.hp() > h.durability().health()) bad.add(p.name() + " " + sec.key());
                }
            }
            for (var a : v.artillery()) {
                if (!a.key().equals(stock.artillery()) || !a.hulls().contains(stock.hull())
                        || !Objects.equals(a.fireControl(), stock.fireControl())) continue;
                guns++;
                if (!Objects.equals(a.card(), card.artillery())) bad.add(p.name() + " artillery");
                // 页面的还原办法：开火隐蔽 = 水面隐蔽和当前主炮射程取较大值。
                if (Math.max(card.visibility().seaDetection(), a.card().range())
                        != card.visibility().mainGunRangeDetection()) bad.add(p.name() + " mainGunRangeDetection");
            }
            for (var t : v.torpedoes()) {
                if (!t.key().equals(stock.torpedoes()) || !t.hulls().contains(stock.hull())) continue;
                torpedoes++;
                if (!Objects.equals(t.card(), card.torpedoes())) bad.add(p.name() + " torpedoes");
            }
        }
        assertTrue(bad.isEmpty(), () -> bad.size() + " 处不一致: " + bad.subList(0, Math.min(20, bad.size())));
        assertTrue(ships > 1200 && guns > 900 && torpedoes > 500, ships + " / " + guns + " / " + torpedoes);
    }

    /** 船体型号不知道装的是哪门主炮，所以「主炮射程隐蔽」在船体里是空的。 */
    private static ShipVo.Visibility withoutMainGun(ShipVo.Visibility v) {
        return new ShipVo.Visibility(v.seaDetection(), v.seaDetectionOnFire(), v.airDetection(),
                v.airDetectionOnFire(), v.detectionInSmoke(), null, v.secondaryRangeDetection(),
                v.periscopeDepthDetection());
    }

    @Test
    void yamatoHullGunsAndShells() {
        ShipVo y = vo("PJSB018");
        var hull = y.variants().hulls().getLast();
        assertEquals(263.0, hull.hull().length());
        assertEquals(38.9, hull.hull().width());
        assertEquals(10.4, hull.hull().draft());
        assertEquals(150000.0, hull.hull().enginePower());
        assertEquals(4, hull.survivability().fire().size());
        // 核心区是「不限」的占位血量：只给回复比例，不给血量。
        var citadel = hull.survivability().sections().getFirst();
        assertEquals("citadel", citadel.key());
        assertNull(citadel.hp());
        assertEquals(0.1, citadel.regenRatio());

        var guns = y.variants().artillery().getFirst();
        assertEquals(List.of(460.0), guns.moduleHp().stream().map(ShipVo.ModuleHp::caliber).toList());
        assertEquals(10000.0, guns.moduleHp().getFirst().hp());
        assertEquals(3, guns.card().mounts().getFirst().count());

        // 弹道参数是 GameParams 原值。
        var ap = y.ammo().get("PJPA017_Shell_460mm_AP_APC_Type_91");
        assertEquals("AP", ap.ammoType());
        assertEquals(780.0, ap.speed());
        assertNull(ap.timeFactor());
        assertEquals(1460.0, ap.mass());
        assertEquals(0.292, ap.airDrag());
        assertEquals(2574.0, ap.krupp());
        assertEquals(0.033, ap.fuseTime());
        assertNull(ap.penetration(), "AP 穿深按弹道算，不给固定值");
        assertEquals(77.0, y.ammo().get("PJPA018_Shell_460mm_HE_C_Type_0").penetration());
    }

    /** timeFactor 不能乘进初速，否则按初速推弹道会整条错掉。 */
    @Test
    void timeFactorIsKeptSeparate() {
        int slowed = 0;
        for (Param p : index.all()) {
            if (p.type() != ParamType.SHIP) continue;
            Ship s = ship(p);
            ShipVo.Variants v = VariantsBuilder.build(s, index);
            var ammo = AmmoTable.build(v, null, null, index);
            if (ammo == null) continue;
            for (var e : ammo.entrySet()) {
                if (!"Artillery".equals(e.getValue().species())) continue;
                var raw = index.byName(e.getKey()).fields();
                assertEquals(((Number) raw.get("bulletSpeed")).doubleValue(), e.getValue().speed(), e.getKey());
                if (e.getValue().timeFactor() != null) slowed++;
            }
        }
        assertTrue(slowed > 0, "15.10 里应有 timeFactor 不为 1 的炮弹");
    }

    /** 战斗机：卡面字段沿用参考实现（空），完整参数在 airSupport。 */
    @Test
    void fighterParametersLiveInAirSupport() {
        var fighter = vo("PJSB018").blueprint().consumables().stream()
                .filter(c -> c.type().equals("fighter")).findFirst().orElseThrow();
        assertNull(fighter.callFightersRadius());
        assertNotNull(fighter.airSupport());
        assertTrue(fighter.airSupport().radius() > 0 && fighter.airSupport().planes() > 0);
        assertEquals("ship", fighter.group());
        assertNotNull(fighter.variant());
    }
}
