package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GardenAutomationTest {
    static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    static final long START = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v21".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey(), ROUND = 1_800_000;
    final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0L, 10000, Draw::sample);
    final GameState s = engine.newGame(START);

    private void act(GameState state, String action, String target) {
        engine.execute(state, "estate/action", JsonNodeFactory.instance.objectNode()
                .put("action", "garden." + action).put("target", target).put("quantity", "1"));
    }

    private void unlock(GameState state, long balance) {
        state.coins = balance + 1000;
        act(state, "upgrade", "灵植傀儡:1");
        act(state, "upgrade", "灵植傀儡:2");
        assertEquals(balance, state.coins);
    }

    @Test void saleIsOptionalAndManualHarvestNeverSells() {
        assertThrows(GameRejection.class, () -> act(s, "sell", "凝血草:0"));
        unlock(s, 8);
        for (String target : List.of("铁矿石:0", "赤阳花:0", "凝血草:01", "凝血草:-1", "凝血草:9223372036854775808"))
            assertThrows(GameRejection.class, () -> act(s, "sell", target));
        act(s, "sell", "凝血草:0");
        act(s, "plant", "1:凝血草");
        assertTrue(engine.advance(s, START + ROUND));
        act(s, "harvest", "1:" + START);
        act(s, "sell", "凝血草:off");
        act(s, "auto", "1:凝血草");
        assertTrue(engine.advance(s, START + 2 * ROUND));
        assertEquals(12, new Rules(s, CONFIG.version("test-v21"), Draw::sample).owned("凝血草"));
        assertEquals(0, s.coins);
    }

    @Test void oldYieldIsLockedAndNewSaleOnlyTouchesFreshStock() {
        var old = engine.newGame(START - 1);
        unlock(old, 30);
        old.skills.get("采药").level = 100;
        assertThrows(GameRejection.class, () -> act(old, "sell", "血灵芝:0"));
        act(old, "auto", "1:血灵芝");
        long ready = old.plots.get("1").readyAtMs();
        assertTrue(engine.advance(old, ready));
        assertEquals(6L, old.discoveries.get("血灵芝"));
        assertEquals(8, old.plots.get("1").quantity());
        act(old, "sell", "血灵芝:10");
        assertTrue(engine.advance(old, ready + 2700000));
        assertEquals(16, old.coins);
        act(old, "sell", "血灵芝:0");
        assertTrue(engine.advance(old, ready + 5400000));
        assertEquals(38, old.coins);
        assertEquals(10, new Rules(old, CONFIG.version("test-v21"), Draw::sample).owned("血灵芝"));
    }

    @Test void saleFinancesReplantingOfflineAndInBatches() {
        var split = engine.newGame(START);
        var batch = engine.newGame(START);
        for (var state : List.of(s, split, batch)) {
            unlock(state, 10);
            state.skills.get("采药").level = 100;
            act(state, "sell", "血灵芝:0");
            act(state, "auto", "1:血灵芝");
        }
        long end = START + 4 * 2700000;
        var limited = new GameEngine(CONFIG.releases(), () -> 0L, 1, Draw::sample);
        assertTrue(engine.advance(s, end));
        // 16:40 开始，首轮成熟之前先经过 17:23 的版本切分。
        assertFalse(limited.advance(batch, end));
        for (int i = 1; i <= 4; i++) {
            assertTrue(engine.advance(split, START + i * 2700000));
            assertEquals(i == 4, limited.advance(batch, end));
        }
        for (var state : List.of(s, split, batch)) {
            assertEquals(88, state.coins);
            assertEquals(32L, state.discoveries.get("血灵芝"));
            assertEquals(end, state.plots.get("1").plantedAtMs());
            assertEquals(s.commerce.ledger, state.commerce.ledger);
        }
    }

    @Test void goldOverflowKeepsWholeHarvestAndPauses() {
        unlock(s, 4);
        act(s, "sell", "凝血草:0");
        act(s, "auto", "1:凝血草");
        s.coins = Long.MAX_VALUE - 11;
        assertTrue(engine.advance(s, START + ROUND));
        assertEquals(6, new Rules(s, CONFIG.version("test-v21"), Draw::sample).owned("凝血草"));
        assertEquals(Long.MAX_VALUE - 11, s.coins);
        assertTrue(s.gardenAuto.get("1").paused());
        assertTrue(s.plots.isEmpty());
    }

    @Test void immediateHarvestHonorsRecipeReserve() {
        unlock(s, 4);
        act(s, "plant", "1:凝血草");
        assertTrue(engine.advance(s, START + ROUND));
        var rules = new Rules(s, CONFIG.version("test-v21"), Draw::sample);
        rules.give("凝血草", 3, 0, false);
        rules.start(new GameState.Target("CRAFTING", "回血丹"), null);
        rules.remove(rules.stack("凝血草", ""), 3);
        act(s, "sell", "凝血草:0");
        act(s, "auto", "1:harvest");
        assertEquals(3, rules.owned("凝血草"));
        assertEquals(6, s.coins);
    }

    @Test void oldPlotsAreManualUntilEnabled() {
        long release = CONFIG.releases().entrySet().stream()
                .filter(e -> e.getValue().path("version").asText().equals("test-v17")).findFirst().orElseThrow().getKey();
        var old = engine.newGame(release - 1);
        old.coins = 204;
        assertThrows(GameRejection.class, () -> act(old, "upgrade", "灵植傀儡:1"));
        act(old, "plant", "1:凝血草");
        assertTrue(engine.advance(old, release + ROUND * 10));
        assertTrue(old.gardenAuto.isEmpty());
        assertThrows(GameRejection.class, () -> act(old, "auto", "1:harvest"));
        act(old, "upgrade", "灵植傀儡:1");
        assertThrows(GameRejection.class, () -> act(old, "auto", "1:凝血草"));
        assertThrows(GameRejection.class, () -> act(old, "reserve", "0"));
        act(old, "auto", "1:harvest");
        assertEquals(6L, old.discoveries.get("凝血草"));
        assertTrue(old.plots.isEmpty());
        assertEquals(0, old.coins);
    }

    @Test void splitOfflineAndBatchedTradeAgree() {
        var split = engine.newGame(START);
        var batch = engine.newGame(START);
        for (var state : List.of(s, split, batch)) {
            unlock(state, 104);
            act(state, "auto", "1:凝血草");
            engine.execute(state, "activities/start", JsonNodeFactory.instance.objectNode()
                    .put("type", "TRADE").put("targetCode", "乌坦城 → 青山镇"));
        }
        long end = START + 16 * ROUND;
        assertTrue(engine.advance(s, end));
        for (int i = 1; i <= 48; i++) assertTrue(engine.advance(split, START + i * ROUND / 3));
        var limited = new GameEngine(CONFIG.releases(), () -> 0L, 1, Draw::sample);
        // 16 次成熟之外，17:23 切版和北京时间零点各切分一次。
        for (int i = 1; i <= 18; i++) assertEquals(i == 18, limited.advance(batch, end));
        // 前两轮在 v21 开轮，第 12 轮攒满 60 信誉，后四轮享受 1% 加成。
        assertEquals(2 * 150 + 10 * 1800 + 4 * 1818 - 16 * 4, s.coins);
        assertEquals(96L, s.discoveries.get("凝血草"));
        assertEquals(end, s.plots.get("1").plantedAtMs());
        for (var state : List.of(split, batch)) {
            assertEquals(s.plots, state.plots);
            assertEquals(s.discoveries, state.discoveries);
            assertEquals(s.coins, state.coins);
            assertEquals(s.commerce.ledger, state.commerce.ledger);
            assertEquals(s.activity.roundNo, state.activity.roundNo);
        }
    }

    @Test void reserveAndFieldOrderPauseUntilManualResume() {
        unlock(s, 202);
        act(s, "upgrade", "灵田:1");
        for (var invalid : List.of("-1", "01", "9223372036854775808"))
            assertThrows(GameRejection.class, () -> act(s, "reserve", invalid));
        for (var invalid : List.of("3:凝血草", "1:赤阳花", "1:铁矿石"))
            assertThrows(GameRejection.class, () -> act(s, "auto", invalid));
        act(s, "reserve", "10");
        act(s, "auto", "2:凝血草");
        act(s, "auto", "1:凝血草");
        assertTrue(engine.advance(s, START + ROUND));
        assertEquals(10, s.coins);
        assertEquals(12L, s.discoveries.get("凝血草"));
        assertTrue(s.gardenAuto.get("2").paused());
        act(s, "reserve", "0");
        assertTrue(engine.advance(s, START + 2 * ROUND));
        assertFalse(s.plots.containsKey("2"));
        assertEquals(6, s.coins);
        act(s, "auto", "2:凝血草");
        assertEquals(2, s.coins);
        assertFalse(s.gardenAuto.get("2").paused());
    }

    @Test void overflowPausesWithoutBlockingTimeOrLosingCrop() {
        unlock(s, 4);
        act(s, "auto", "1:凝血草");
        s.discoveries.put("凝血草", Long.MAX_VALUE);
        assertTrue(engine.advance(s, START + ROUND * 3));
        assertTrue(s.gardenAuto.get("1").paused());
        assertEquals(START, s.plots.get("1").plantedAtMs());
        assertEquals(START + ROUND * 3, s.settledAtMs);
    }

    @Test void changingModePreservesCurrentCropAndDisabledPlotsWait() {
        unlock(s, 20);
        s.skills.get("采药").level = 10;
        act(s, "auto", "1:凝血草");
        act(s, "auto", "1:聚灵草");
        assertEquals("凝血草", s.plots.get("1").item());
        assertTrue(engine.advance(s, START + ROUND));
        assertEquals("聚灵草", s.plots.get("1").item());
        act(s, "auto", "1:off");
        assertTrue(engine.advance(s, START + ROUND * 3));
        assertEquals(12, s.coins);
        assertFalse(s.discoveries.containsKey("聚灵草"));
        act(s, "auto", "1:harvest");
        assertEquals(6L, s.discoveries.get("聚灵草"));
    }
}
