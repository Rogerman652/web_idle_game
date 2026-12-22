package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MarketTest {
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long CUT = CONFIG.releases().lastKey();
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
