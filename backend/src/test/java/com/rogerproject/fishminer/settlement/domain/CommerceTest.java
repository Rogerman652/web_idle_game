package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommerceTest {
    static final GameConfig config = GameConfig.forTests(Path.of("../game-config"));
    static final long NOW = config.releases().entrySet().stream()
            .filter(e -> "test-v16".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    static final String ROAD = "乌坦城 → 青山镇";
    final GameEngine engine = new GameEngine(config.releases().headMap(NOW, true), () -> 0L, 5000, Draw::sample);
    final GameState s = engine.newGame(NOW);
    final Rules r = new Rules(s, config.version("test-v16"), Draw::sample);

    void start(GameState state, String road) {
        start(engine, state, road);
    }

    void start(GameEngine timeline, GameState state, String road) {
        timeline.execute(state, "activities/start", JsonNodeFactory.instance.objectNode()
                .put("type", "TRADE").put("targetCode", road));
    }

    static final long RELEASE = config.releases().entrySet().stream()
            .filter(e -> "test-v22".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    static final long ROUND = 1_800_000;
    final GameEngine current = new GameEngine(config.releases().headMap(RELEASE, true), () -> 0L, 5000, Draw::sample);

    @Test void tradeRatesAndScaleBonusInV22() {
        var state = current.newGame(RELEASE);
        var rules = new Rules(state, config.version("test-v22"), Draw::sample);
        var roads = List.of(ROAD, "青山镇 → 黑岩城", "黑岩城 → 加玛圣城", "加玛圣城 → 黑角域", "黑角域 → 迦南学院");
        long[] hourly = {3600, 5400, 7200, 9600, 12000};
        int[] principal = {100, 500, 2000, 5000, 10000};
        for (int i = 0; i < roads.size(); i++) {
            long period = ROUND << i;
            assertEquals(new Commerce.Voyage(principal[i], period, hourly[i] * period / 3_600_000, 5 << i),
                    state.commerce.plan(rules, roads.get(i)));
        }
        state.coins = 1100;
        start(current, state, ROAD);
        state.commerce.act(rules, "guild.build", "商队规模:2", 1);
        assertTrue(current.advance(state, RELEASE + ROUND));
        assertEquals(1800, state.coins);
        assertEquals(1890, state.commerce.voyage.profit());
    }

    @Test void v22KeepsInFlightProfitAndRequotesAtExactBoundary() {
        for (long offset : new long[]{0, ROUND / 2}) {
            long firstEnd = RELEASE + offset;
            var whole = current.newGame(firstEnd - ROUND);
            var split = current.newGame(firstEnd - ROUND);
            for (var state : List.of(whole, split)) {
                state.coins = 100;
                start(current, state, ROAD);
            }
            assertTrue(current.advance(split, RELEASE));
            if (offset > 0) assertEquals(150, split.commerce.voyage.profit());
            assertTrue(current.advance(split, firstEnd));
            assertEquals(150, split.coins);
            assertEquals(1800, split.commerce.voyage.profit());
            assertTrue(current.advance(split, firstEnd + ROUND));
            assertTrue(current.advance(whole, firstEnd + ROUND));
            assertEquals(1950, whole.coins);
            assertEquals(100, whole.commerce.held());
            assertEquals(10, whole.commerce.reputation);
            assertEquals(whole.coins, split.coins);
            assertEquals(whole.commerce.reputation, split.commerce.reputation);
            assertEquals(whole.commerce.ledger, split.commerce.ledger);
        }
    }

    @Test void lateV21ProcessKeepsCommittedIncomeAndLockedVoyage() {
        var previous = new GameEngine(config.releases().headMap(RELEASE, false), () -> 0L, 5000, Draw::sample);
        var state = previous.newGame(RELEASE);
        state.coins = 100;
        start(previous, state, ROAD);
        assertTrue(previous.advance(state, RELEASE + ROUND));
        assertEquals("test-v21", state.configVersion);
        assertTrue(current.advance(state, RELEASE + 2 * ROUND));
        assertEquals("test-v22", state.configVersion);
        assertEquals(300, state.coins);
        assertEquals(1800, state.commerce.voyage.profit());
    }

    @Test void settlementIsIndependentOfSyncAndRefundsOnlyOnce() {
        assertThrows(GameRejection.class, () -> start(s, ROAD));
        var other = engine.newGame(NOW);
        for (var state : List.of(s, other)) {
            state.coins = 100;
            start(state, ROAD);
            start(state, ROAD);
            assertEquals(0, state.coins);
        }
        long end = NOW + 90_123_456L;
        for (long time = NOW+782101; time < end; time += 782101) assertTrue(engine.advance(s, time));
        assertTrue(engine.advance(s, end));
        assertTrue(engine.advance(other, end));
        assertEquals(s.activity.progress, other.activity.progress);
        assertEquals(50, s.activity.roundNo);
        assertEquals(s.coins, other.coins);
        assertEquals(s.commerce.ledger, other.commerce.ledger);
        assertEquals(50, s.commerce.ledger.size());
        assertEquals(s.commerce.income, other.commerce.income);
        assertEquals(s.commerce.reputation, other.commerce.reputation);
        var stop = JsonNodeFactory.instance.objectNode().put("activityId", s.activity.activityId.toString());
        engine.execute(s, "activities/stop", stop);
        assertEquals(other.coins+100, s.coins);
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/stop", stop));
        assertNull(s.commerce.voyage);
    }

    @Test void switchAndUpgradeLockEachRound() {
        s.coins = 1500;
        start(s, ROAD);
        assertThrows(GameRejection.class, () -> start(s, "青山镇 → 黑岩城"));
        s.commerce.act(r, "guild.build", "商队规模:2", 1);
        assertThrows(GameRejection.class, () -> s.commerce.act(r, "guild.build", "商队规模:2", 1));
        assertEquals(150, s.commerce.voyage.profit());
        assertTrue(engine.advance(s, NOW+1800000));
        assertEquals(157, s.commerce.voyage.profit());
        s.stageIndex = 3;
        start(s, "青山镇 → 黑岩城");
        assertEquals(150, s.coins);
        assertEquals(500, s.commerce.held());
        assertEquals("1000", s.commerce.expense.toString());
        assertEquals("150", s.commerce.income.toString());
    }

    @Test void lateAndScheduledUpgradesPreserveLocks() {
        var old = engine.newGame(NOW-120000);
        assertEquals("test-v14", old.configVersion);
        old.coins = 100;
        start(old, ROAD);
        assertTrue(engine.advance(old, NOW-60000));
        assertEquals("test-v15", old.configVersion);
        var rules = new Rules(old, config.version("test-v15"), Draw::sample);
        var offer = new OrderBoard(rules).offers().getFirst();
        old.commerce.act(rules, "guild.accept", offer.id(), 1);
        assertTrue(engine.advance(old, NOW+1680000));
        assertEquals("test-v16", old.configVersion);
        assertEquals(150, old.coins);
        assertEquals(0, old.commerce.reputation);
        assertEquals(5, old.commerce.voyage.reputation());
        assertEquals(offer, old.commerce.accepted.get(offer.id()));
        var late = engine.newGame(NOW-180000);
        late.coins = 123;
        late.settledAtMs = NOW+1;
        assertTrue(engine.advance(late, NOW+1));
        assertEquals("test-v16", late.configVersion);
        assertEquals(123, late.coins);
    }

    @Test void offersExpireButContractsSurviveAndRespectReservation() {
        var board = new OrderBoard(r);
        assertEquals(6, board.offers().size());
        var order = board.offers().getFirst();
        var other = board.offers().getLast();
        s.commerce.act(r, "guild.accept", order.id(), 1);
        assertThrows(GameRejection.class, () -> s.commerce.act(r, "guild.accept", order.id(), 1));
        assertTrue(engine.advance(s, board.refreshAtMs()));
        assertThrows(GameRejection.class, () -> s.commerce.act(r, "guild.accept", other.id(), 1));
        r.give(order.item(), order.quantity(), 0, false);
        var recipe = r.c.path("recipes").properties().stream().filter(e -> e.getValue().path("inputs").has(order.item())).findFirst();
        if (recipe.isPresent()) {
            s.activity = new GameState.Activity();
            s.activity.type = "CRAFTING";
            s.activity.targetCode = recipe.get().getKey();
            assertThrows(GameRejection.class, () -> s.commerce.act(r, "guild.deliver", order.id(), 1));
            s.activity = null;
        }
        s.commerce.act(r, "guild.deliver", order.id(), 1);
        assertEquals(0, r.owned(order.item()));
        assertEquals(order.reward(), s.coins);
        assertEquals(order.reputation(), s.commerce.reputation);
        assertThrows(GameRejection.class, () -> s.commerce.act(r, "guild.deliver", order.id(), 1));
        s.stageIndex = 12;
        s.commerce.reputation = 10000;
        for (int i = 0; i < 100; i++) {
            var next = new OrderBoard(r);
            for (var o : next.offers()) {
                assertTrue(o.reward() > 0);
                assertTrue(o.reward() < (long) next.cost(o.item()) * o.quantity());
            }
            s.settledAtMs = next.refreshAtMs();
        }
    }

    @Test void equipmentPurchaseDoesNotAutoEnhanceAndQuotesCannotBeReused() {
        var sword = r.createStack("铁剑", 0);
        sword.quantity = 1;
        sword.slot = "武器";
        s.inventory.add(sword);
        s.coins = 300;
        String token = "ENHANCE;" + sword.stackId + ";炼器精华:5:30;150";
        Market.fill(r, token, 1);
        assertEquals(150, s.coins);
        assertEquals(5, r.owned("炼器精华"));
        assertEquals(0, s.slotEnhancements.get("武器"));
        assertThrows(GameRejection.class, () -> Market.fill(r, token, 1));
        assertEquals(150, s.coins);
    }

    @Test void maxBenefitsApplyOnlyToEligibleGoodsAndFutureVoyages() {
        s.coins = 1000000;
        start(s, ROAD);
        for (var e : r.c.at("/commerce/projects").properties()) {
            for (int step = 2; step <= e.getValue().path("values").size(); step++)
                s.commerce.act(r, "guild.build", e.getKey()+":"+step, 1);
        }
        s.commerce.earn(r, 20000);
        assertEquals(10000, s.commerce.reputation);
        assertEquals(8, s.commerce.capacity(r));
        assertEquals(9, Market.price(r, "凝血草"));
        assertEquals(30, Market.price(r, "炼器精华"));
        assertEquals(1800000, s.commerce.voyage.periodMs());
        assertTrue(engine.advance(s, NOW+1800000));
        assertEquals(1530000, s.commerce.voyage.periodMs());
        assertEquals(253, s.commerce.voyage.profit());
        assertEquals("150", s.commerce.income.toString());
        var midnight = java.time.Instant.parse("2026-12-23T16:00:00Z").toEpochMilli();
        engine.execute(s, "activities/stop", JsonNodeFactory.instance.objectNode()
                .put("activityId", s.activity.activityId.toString()));
        assertTrue(engine.advance(s, midnight));
        assertEquals("0", s.commerce.view(r).get("income"));
        Garden.act(r, "garden.plant", "1:凝血草", 1);
        assertEquals("4", s.commerce.view(r).get("expense"));
    }

    @Test void fullWalletRefundsPrincipalAndStopsAtTheLastSafeRound() {
        s.coins = Long.MAX_VALUE - 150;
        start(s, ROAD);
        r.give("凝血草", 1, 0, false);
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "凝血草", 1));
        assertEquals(1, r.owned("凝血草"));
        assertTrue(engine.advance(s, NOW+1800000));
        assertNull(s.commerce.voyage);
        assertEquals(Long.MAX_VALUE, s.coins);
    }

    @Test void fillIsAtomicAndSealNeedsFirstVictory() {
        assertEquals(71, Market.view(r).goods().size());
        s.stageIndex = 8;
        s.coins = 80000;
        String quote = "BREAK;凝元丹;赤炎精华:80:300,玄岩精华:80:300,青木精华:80:300,凝元丹:1:8000;80000";
        assertThrows(GameRejection.class, () -> Market.fill(r, quote, 1));
        s.cultivation = r.required();
        assertThrows(GameRejection.class, () -> Market.fill(r, quote+"0", 1));
        assertEquals(80000, s.coins);
        assertEquals(0, r.owned("赤炎精华"));
        Market.fill(r, quote, 1);
        assertEquals(0, s.coins);
        assertEquals(80, r.owned("青木精华"));
        assertNull(s.attempt);
        assertThrows(GameRejection.class, () -> Market.fill(r, quote, 1));
        s.stageIndex = 11;
        s.cultivation = r.required();
        s.coins = 3000;
        assertThrows(GameRejection.class, () -> Market.act(r, "market.buy", "三元试炼印记", 1));
        s.kills.put("三元试炼塔·三元守护者", 1L);
        Market.act(r, "market.buy", "三元试炼印记", 1);
        assertEquals(1, r.owned("三元试炼印记"));
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "三元试炼印记", 1));
    }
}
