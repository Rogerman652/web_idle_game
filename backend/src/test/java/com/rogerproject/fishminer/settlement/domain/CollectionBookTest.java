package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CollectionBookTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v12".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0, 5000, (seed, n, key) -> 999999);
    private final GameState state = engine.newGame(CUT);
    private final Rules r = new Rules(state, CONFIG.version("test-v12"), Draw::sample);

    private void title(String action, String name) {
        engine.execute(state, "estate/action", JSON.createObjectNode()
                .put("action", action).put("target", name).put("quantity", 1));
    }

    @Test void inventoryChangesDoNotRevokeProgressOrAllowForgedTitles() {
        var book = CollectionBook.view(r);
        assertEquals(150, book.entries().size());
        assertEquals(7, book.entries().stream().filter(e -> !"0".equals(e.count())).count());
        assertThrows(GameRejection.class, () -> title("book.wear", "初探山野"));
        assertThrows(GameRejection.class, () -> title("book.wear", "伪造称号"));
        r.give("凝血草", 3, 0, false);
        r.give("凝血草", 5, 0, false);
        r.remove(r.stack("凝血草", ""), 8);
        assertEquals(8L, state.discoveries.get("凝血草"));
        title("book.wear", "初探山野");
        assertEquals("初探山野", CollectionBook.view(r).title());
        for (String item : List.of("回血丹", "回气丹", "聚灵丹")) r.give(item, 1, 0, false);
        title("book.wear", "丹香入袖");
        assertThrows(GameRejection.class, () -> title("book.clear", "初探山野"));
        assertEquals("丹香入袖", state.title);
        title("book.clear", "丹香入袖");
        assertEquals("", state.title);
    }

    @Test void migrationCombinesKnownHoldingsAndConsumptionsOnce() {
        var old = engine.newGame(CUT - 1);
        var rules = new Rules(old, CONFIG.version("test-v11"), Draw::sample);
        old.wolfKills = 43;
        old.stageIndex = 12;
        old.temperUses.put("赤焰果", 2);
        rules.give("赤焰果", 1, 0, false);
        rules.give("铁剑", 1, 0, false);
        rules.give("铁剑", 2, 1, false);
        assertTrue(engine.estate(old).isEmpty());
        assertTrue(engine.advance(old, CUT));
        assertTrue(engine.advance(old, CUT + 1));
        assertEquals(1L, old.discoveries.get("药锄"));
        assertEquals(3L, old.discoveries.get("赤焰果"));
        assertEquals(3L, old.discoveries.get("铁剑"));
        assertEquals(1L, old.discoveries.get("凝元斗晶"));
        assertEquals(1L, old.discoveries.get("三元灵心"));
        assertEquals(43L, old.kills.get("灰狼"));
        rules = new Rules(old, CONFIG.version("test-v12"), Draw::sample);
        rules.give("炼器精华", 100, 0, false);
        var sword = rules.stack("铁剑", rules.createStack("铁剑", 0).variantKey);
        engine.execute(old, "equipment/promote", JSON.createObjectNode().put("stackId", sword.stackId.toString())
                .put("slot", "武器").put("quality", "普通").put("level", 0));
        assertEquals(3L, old.discoveries.get("铁剑"));
    }

    @Test void huntingAndSecretCountsMatchAcrossSyncBoundaries() {
        var split = engine.newGame(CUT);
        for (var s : List.of(state, split)) {
            s.stageIndex = 9;
            s.supplyCenti = 10_000_000;
            engine.execute(s, "activities/start", JSON.createObjectNode().put("type", "HUNTING").put("targetCode", "灰狼"));
            long step = s.activity.huntRound.periodMs();
            if (s == split) assertTrue(engine.advance(s, CUT + step * 3));
            assertTrue(engine.advance(s, CUT + step * 10));
            assertEquals(10L, s.kills.get("灰狼"));
            engine.execute(s, "activities/start", JSON.createObjectNode().put("type", "SECRET").put("targetCode", "赤焰地窟·外围"));
            long end = s.settledAtMs + s.activity.huntRound.periodMs();
            if (s == split) assertTrue(engine.advance(s, end - 1));
            assertTrue(engine.advance(s, end));
            assertEquals(1L, s.kills.get("赤焰地窟·外围"));
        }
        assertEquals(engine.estate(state).get("book"), engine.estate(split).get("book"));
        title("book.wear", "山中猎手");
        assertEquals("山中猎手", state.title);
    }

    @Test void invalidGoalsAreRejected() {
        ObjectNode broken = r.c.deepCopy();
        ((ObjectNode) broken.at("/book/achievements/万物通明")).put("goal", 151);
        assertThrows(IllegalStateException.class, () -> CollectionBook.validate(broken));
    }
}
