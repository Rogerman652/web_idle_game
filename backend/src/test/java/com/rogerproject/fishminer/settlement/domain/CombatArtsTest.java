package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CombatArtsTest {
    static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    static final long START = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v20".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    final Draw draw = (seed, event, key) -> 999999;
    final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0L, 10000, draw);
    final GameState s = engine.newGame(START);
    final Rules r = new Rules(s, CONFIG.version("test-v20"), draw);

    void command(GameState state, String action, String name) {
        var body = JsonNodeFactory.instance.objectNode().put("targetCode", name);
        if (action.equals("activities/start")) body.put("type", "HUNTING");
        engine.execute(state, action, body);
    }

    @Test void firstUpgradeAndLockedRound() {
        r.give("魔兽皮", 2, 0, false);
        r.give("回血丹", 1, 0, false);
        command(s, "arts/learn", "猛虎拳");
        assertThrows(GameRejection.class, () -> command(s, "arts/learn", "猛虎拳"));
        assertEquals(1, r.owned("魔兽皮"));
        command(s, "activities/start", "灰狼");
        assertEquals(20000, s.activity.huntRound.periodMs());
        command(s, "arts/equip", "猛虎拳");
        assertEquals("碎石掌", s.activity.huntRound.skillCode());
        assertTrue(engine.advance(s, START + 20000));
        assertEquals(new Fraction(1,30), s.arts.get("碎石掌").xp);
        assertEquals(Fraction.ZERO, s.arts.get("猛虎拳").xp);
        assertEquals(18750, s.activity.huntRound.periodMs());
    }

    @Test void newBooksInheritTheirOwnCurveAndCapsAreIndependent() {
        s.stageIndex = 12;
        s.arts.put("烈焰诀", new GameState.Progress());
        s.arts.get("烈焰诀").level = 10;
        r.give("一阶魔核", 10, 0, false);
        r.give("聚灵丹", 10, 0, false);
        command(s, "arts/learn", "焚火诀");
        assertEquals(5, s.arts.get("焚火诀").level);
        assertEquals(new Fraction(70), s.arts.get("焚火诀").xp);
        for (var art : r.c.path("arts").properties()) {
            if (art.getValue().has("slot")) s.arts.computeIfAbsent(art.getKey(), k -> new GameState.Progress()).level = 10;
        }
        assertEquals(70000, new Rules(s, r.c, draw).insight("attack"));
        assertEquals(100000, new Rules(s, r.c, draw).insight("practicePpm"));
    }

    @Test void firstSecretDropsPagesOnlyOnNewRounds() {
        var old = engine.newGame(START - 1);
        old.stageIndex = 9;
        var zone = "赤焰地窟·外围";
        var prior = new Rules(old, CONFIG.version("test-v19"), draw);
        prior.give("回血丹", 30, 0, false);
        engine.execute(old, "activities/start", JsonNodeFactory.instance.objectNode()
                .put("type", "SECRET").put("targetCode", zone));
        long first = START - 1 + old.activity.huntRound.periodMs();
        assertTrue(engine.advance(old, first));
        assertEquals(0, prior.owned("爆炎掌残页"));
        assertTrue(old.activity.huntRound.pages().containsKey("爆炎掌残页"));
        assertTrue(engine.advance(old, first + old.activity.huntRound.periodMs()));
        assertEquals(1, prior.owned("爆炎掌残页"));
        assertEquals(Fraction.ZERO, old.arts.get("碎石掌").xp);
    }

    @Test void allSlotsAndPagesAreSplitInvariant() {
        var split = engine.newGame(START);
        for (var state : List.of(s, split)) {
            state.stageIndex = 9;
            for (var name : List.of("猛虎拳", "铁布衫", "轻身术", "凝神术"))
                state.arts.put(name, new GameState.Progress());
            command(state, "arts/equip", "搭配|纳气诀|猛虎拳|铁布衫|轻身术|凝神术");
            assertThrows(GameRejection.class, () -> command(state, "arts/equip", "搭配|纳气诀|铁布衫|||"));
            new Rules(state, r.c, draw).give("回血丹", 50, 0, false);
            command(state, "activities/start", "噬铁兽");
        }
        for (int i = 1; i <= 60; i++) assertTrue(engine.advance(split, START + i * 10000L));
        assertTrue(engine.advance(s, START + 600000));
        assertEquals(split.kills, s.kills);
        assertEquals(s.kills.get("噬铁兽") / 10, r.owned("玄铁重拳残页"));
        assertTrue(r.owned("玄铁重拳残页") > 0);
        assertEquals(r.owned("玄铁重拳残页"), new Rules(split, r.c, draw).owned("玄铁重拳残页"));
        for (var code : s.equippedSkills.values()) {
            assertEquals(s.arts.get(code).xp, split.arts.get(code).xp);
            assertTrue(s.arts.get(code).xp.compareTo(Fraction.ZERO) > 0);
        }
        assertEquals(s.supplyCenti, split.supplyCenti);
        assertEquals(s.activity.huntRound, split.activity.huntRound);
    }
}
