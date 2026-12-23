package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MarketTest {
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long V13 = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v13".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final long CUT = CONFIG.releases().lowerKey(V13);
    private final Draw draw = (seed, number, key) -> 999999;
    private final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0, 5000, draw);
    private final GameState s = engine.newGame(CUT);
    private final Rules r = new Rules(s, CONFIG.version("test-v12"), draw);

    @Test void transactionsUseServerQuotesAndCharacterOwnership() {
        r.give("凝血草", 5, 0, false);
        Market.act(r, "market.sell", "凝血草", 5);
        assertEquals(0, r.owned("凝血草"));
        assertEquals("10", Market.view(r).coins());
        assertThrows(GameRejection.class, () -> Market.act(r, "market.buy", "凝血草", 2));
        assertThrows(GameRejection.class, () -> Market.act(r, "market.buy", "魔兽皮", 1));
        var other = new Rules(engine.newGame(CUT), r.c, draw);
        assertThrows(GameRejection.class, () -> Market.act(other, "market.buy", "凝血草", 1));
        Market.act(r, "market.buy", "凝血草", 1);
        assertEquals(1, r.owned("凝血草"));
        assertEquals(0, s.coins);
        assertEquals(0, other.owned("凝血草"));
    }

    @Test void noPartialSalesOnInvalidQuantityRestrictedItemOrOverflow() {
        r.give("凝血草", 2, 0, false);
        for (String code : new String[]{"铁剑", "药锄", "三元试炼印记", "筑基丹"}) {
            r.give(code, 1, 0, false);
            assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", code, 1));
        }
        for (long count : new long[]{-1, 0, 3, 10000, Long.MAX_VALUE})
            assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "凝血草", count));
        assertEquals(0, s.coins);
        s.coins = Long.MAX_VALUE - 1;
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "凝血草", 1));
        assertEquals(2, r.owned("凝血草"));
        r.stack("凝血草", "").quantity = Long.MAX_VALUE;
        assertThrows(GameRejection.class, () -> Market.act(r, "market.buy", "凝血草", 1));
        s.discoveries.put("聚灵草", Long.MAX_VALUE);
        assertThrows(GameRejection.class, () -> Market.act(r, "market.buy", "聚灵草", 1));
        assertEquals(0, r.owned("聚灵草"));
        assertEquals(Long.MAX_VALUE - 1, s.coins);
    }

    @Test void preserveCurrentRecipeInputs() {
        r.give("凝血草", 5, 0, false);
        r.start(new GameState.Target("CRAFTING", "回血丹"), null);
        Market.act(r, "market.sell", "凝血草", 2);
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "凝血草", 1));
        assertEquals(3, r.owned("凝血草"));
        assertEquals(4, s.coins);
        assertEquals("3", Market.view(r).goods().stream().filter(g -> g.name().equals("凝血草"))
                .findFirst().orElseThrow().reserved());
    }

    @Test void preserveLockedSupplyAfterPartialBalance() {
        r.give("回血丹", 3, 0, false);
        s.activity = new GameState.Activity();
        s.activity.type = "SECRET";
        long pill = r.item("回血丹").path("value").asLong() * 100;
        s.supplyCenti = pill - 1;
        s.activity.huntRound = new GameState.HuntRound(10000, 2 * pill, 0, Map.of(), 0, "", "");
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "回血丹", 2));
        Market.act(r, "market.sell", "回血丹", 1);
        assertEquals(2, r.owned("回血丹"));
    }

    @Test void permanentBoostPreservesFractionAndIsNotStackable() {
        s.coins = 1500;
        r.start(new GameState.Target("GATHERING", "凝血草"), null);
        engine.advance(s, CUT + 15000);
        assertEquals(new Fraction(1, 2), s.activity.progress);
        Market.act(r, "market.upgrade", "采药", 1);
        assertThrows(GameRejection.class, () -> Market.act(r, "market.upgrade", "采药", 1));
        assertThrows(GameRejection.class, () -> Market.act(r, "market.upgrade", "挖矿", 2));
        assertEquals(1000, s.coins);
        assertEquals(28572, new Production(r, s.activity).period().ceil());
        assertEquals(0, Market.speedPpm(r, "挖矿"));
        assertEquals(0, Market.speedPpm(new Rules(s, CONFIG.version("test-v11"), draw), "采药"));
        engine.advance(s, CUT + 29285);
        assertEquals(0, r.owned("凝血草"));
        engine.advance(s, CUT + 29286);
        assertEquals(1, r.owned("凝血草"));
    }

    @Test void expandedMarketChecksEveryRealmBeforeCharging() {
        var current = engine.newGame(V13);
        var rules = new Rules(current, CONFIG.version("test-v13"), draw);
        current.coins = 1000000;
        var goods = Market.view(rules).goods();
        assertEquals(59, goods.size());
        assertEquals(Map.of("百草阁", 15L, "矿石坊", 15L, "杂货铺", 18L, "丹药阁", 11L),
                goods.stream().collect(java.util.stream.Collectors.groupingBy(Market.Good::section,
                        java.util.stream.Collectors.counting())));
        for (int stage = 0; stage < 15; stage++) {
            current.stageIndex = stage;
            goods = Market.view(rules).goods();
            assertEquals(15 + 11 * (stage / 3), goods.stream().filter(Market.Good::unlocked).count());
            for (var g : goods) {
                assertTrue(g.buy() > g.sell());
                long before = current.coins;
                if (g.tier() > stage / 3 + 1) {
                    assertFalse(g.unlocked());
                    assertThrows(GameRejection.class, () -> Market.act(rules, "market.buy", g.name(), 1));
                    assertEquals(before, current.coins);
                    assertEquals(0, rules.owned(g.name()));
                } else if (stage == (g.tier() - 1) * 3) {
                    assertEquals(rules.stage().path("realm").asText(), g.requiredRealm());
                    Market.act(rules, "market.buy", g.name(), 2);
                    assertEquals(before - 2L * g.buy(), current.coins);
                    assertEquals(2, rules.owned(g.name()));
                    assertEquals(2L, current.discoveries.get(g.name()));
                }
            }
        }
        current.stageIndex = 0;
        Market.act(rules, "market.sell", "天元丹", 1);
        assertEquals(1, rules.owned("天元丹"));
        assertThrows(GameRejection.class, () -> Market.act(rules, "market.buy", "筑基丹", 1));
        assertThrows(GameRejection.class, () -> Market.act(rules, "market.buy", "铁锭", 10000));
        ObjectNode copy = rules.c.deepCopy();
        ((ObjectNode) copy.at("/market/buy")).remove("铁锭");
        assertThrows(IllegalStateException.class, () -> Market.validate(copy));
    }

    @Test void crossingMarketReleaseKeepsAssetsAndProduction() {
        long cut = V13;
        var old = engine.newGame(cut - 15000);
        var previous = new Rules(old, r.c, draw);
        old.coins = 80;
        old.purchases.add("挖矿");
        previous.start(new GameState.Target("GATHERING", "凝血草"), null);
        assertThrows(GameRejection.class, () -> Market.act(previous, "market.buy", "铁锭", 1));
        assertTrue(engine.advance(old, cut));
        assertEquals("test-v13", old.configVersion);
        assertEquals(new Fraction(1, 2), old.activity.progress);
        assertTrue(old.purchases.contains("挖矿"));
        var current = new Rules(old, CONFIG.version("test-v13"), draw);
        Market.act(current, "market.buy", "铁锭", 2);
        assertEquals(0, old.coins);
        assertTrue(engine.advance(old, cut + 15000));
        assertEquals(1, current.owned("凝血草"));
        assertEquals(2, current.owned("铁锭"));
    }

    @Test void invalidQuotesFailStartup() {
        ObjectNode root = r.c.deepCopy();
        Market.validate(root);
        ((ObjectNode) root.at("/market/buy")).put("凝血草", 2);
        assertThrows(IllegalStateException.class, () -> Market.validate(root));
        ((ObjectNode) root.at("/market/buy")).put("凝血草", 10);
        ((ObjectNode) root.at("/market/sell")).put("铁剑", 1);
        assertThrows(IllegalStateException.class, () -> Market.validate(root));
    }
}
