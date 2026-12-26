package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class PillUseTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode V25 = GameConfig.forTests(Path.of("../game-config")).version("test-v25");
    private static final Draw NO_BONUS = (seed, n, key) -> 999_999;
    private static final NavigableMap<Long,JsonNode> RELEASE = new TreeMap<>(Map.of(0L, V25));
    private final GameEngine engine = new GameEngine(RELEASE, () -> 0L, 10_000, NO_BONUS);
    private final GameState s = engine.newGame(0);
    private final Rules r = new Rules(s, V25, NO_BONUS);

    private ObjectNode args(String item, long count) {
        return JSON.createObjectNode().put("stackId", r.stack(item, "").stackId.toString())
                .put("quantity", Long.toString(count));
    }

    private JsonNode preview(String item, long count) {
        var before = JSON.valueToTree(s);
        JsonNode result = JSON.valueToTree(engine.execute(s, "inventory/use-preview", args(item, count)));
        assertEquals(before, JSON.valueToTree(s));
        return result;
    }

    private void take(String item, long count) {
        engine.execute(s, "inventory/use", args(item, count));
    }

    private void denied(String item, long count, long max) {
        JsonNode quote = preview(item, count);
        assertFalse(quote.path("available").asBoolean());
        assertEquals(Long.toString(max), quote.path("maxUsable").asText());
        var before = JSON.valueToTree(s);
        var refusal = assertThrows(GameRejection.class, () -> take(item, count));
        assertEquals(quote.path("maxUsable").asText(), refusal.data.get("maxUsable"));
        assertEquals(before, JSON.valueToTree(s));
    }

    private ObjectNode wolf() {
        return JSON.createObjectNode().put("type", "HUNTING").put("targetCode", "灰狼");
    }

    @Test void powerAndDetoxRespectFractionalResidueAndEveryPreDoseLimit() {
        r.give("聚灵丹", 10, 0, false);
        r.give("澄脉丹", 8, 0, false);
        s.toxicity = new Fraction(65);
        denied("聚灵丹", 3, 2);
        var power = preview("聚灵丹", 2);
        assertEquals("1000", power.at("/changes/0/after").asText());
        assertEquals("95", power.at("/changes/1/after").asText());
        assertEquals("25%", power.at("/changes/2/after").asText());
        take("聚灵丹", 2);
        denied("聚灵丹", 1, 0);
        var quote = preview("澄脉丹", 1);
        assertEquals("75", quote.at("/changes/0/after").asText());
        assertEquals("50%", quote.at("/changes/1/after").asText());
        take("澄脉丹", 1);
        assertEquals(new Fraction(1000), s.power);
        assertEquals(new Fraction(75), s.toxicity);
        s.toxicity = new Fraction(401, 20);
        denied("澄脉丹", 3, 2);
        take("澄脉丹", 1);
        assertEquals(new Fraction(1, 20), s.toxicity);
        take("澄脉丹", 1);
        assertEquals(Fraction.ZERO, s.toxicity);
        denied("澄脉丹", 1, 0);
        s.power = new Fraction(3001, 2);
        denied("聚灵丹", 1, 0);
    }

    @ParameterizedTest
    @CsvSource({"玉髓丹,maxHp,3,6", "开窍丹,maxQi,2,3"})
    void temperingTracksEachLimitAndShowsActualPostBonusValue(String name, String stat, int limit, int gain) {
        s.talents.put("根骨", 16);
        long before = r.stat(stat);
        long hp = s.hp, qi = s.qi;
        r.give(name, limit + 1, 0, false);
        denied(name, limit + 1, limit);
        String next = preview(name, limit).at("/changes/0/after").asText();
        take(name, limit);
        assertEquals(next, Long.toString(r.stat(stat)));
        assertTrue(r.stat(stat) >= before + (long) limit * gain);
        assertEquals(hp, s.hp);
        assertEquals(qi, s.qi);
        assertEquals(Map.of(name, limit), s.temperUses);
        denied(name, 1, 0);
    }

    @Test void legacyRecoveryBuffSupplyAndBreakthroughRemainDistinct() {
        for (String name : List.of("回血丹", "回气丹", "凝神丹", "聚气散", "回春丹")) r.give(name, 3, 0, false);
        denied("回血丹", 1, 0);
        s.hp = s.qi = 1;
        denied("回血丹", 2, 1);
        assertEquals("100", preview("回血丹", 1).at("/changes/0/after").asText());
        take("回血丹", 1);
        assertEquals(100, s.hp);
        denied("回气丹", 1, 0);
        assertTrue(engine.advance(s, s.potionReadyAtMs));
        take("回气丹", 1);
        assertEquals(51, s.qi);
        denied("聚气散", 1, 0);
        take("凝神丹", 1);
        assertEquals("180", preview("凝神丹", 2).at("/changes/0/after").asText());
        take("凝神丹", 2);
        assertEquals(10_800_000, s.buffUntilMs - s.settledAtMs);
        assertEquals("800", preview("回春丹", 2).at("/changes/0/after").asText());
        take("回春丹", 2);
        assertEquals(80_000, s.supplyCenti);
        assertEquals(1, r.owned("回春丹"));
    }

    @Test void takingTheLastRequiredPillEndsCraftingWithoutChargingTheOtherIngredients() {
        s.skills.get("炼丹").level = 10;
        for (var name : List.of("回血丹", "灵玉粉", "清心液", "血灵芝")) r.give(name, 1, 0, false);
        s.hp = 1;
        engine.execute(s, "activities/start", JSON.createObjectNode().put("type", "CRAFTING").put("targetCode", "回春丹·进阶"));
        assertTrue(engine.advance(s, 45000));
        take("回血丹", 1);
        assertEquals("CULTIVATION", s.activity.type);
        assertEquals(0, r.owned("回春丹"));
        assertEquals(1, r.owned("灵玉粉"));
        assertEquals(1, r.owned("血灵芝"));
    }

    @Test void openingShieldLocksAtStartAndOnlyFinishedFightsSpendOneCharge() {
        r.give("护心丹", 11, 0, false);
        denied("护心丹", 11, 10);
        s.supplyCenti = 10_000;
        engine.execute(s, "activities/start", wolf());
        var locked = s.activity.huntRound;
        assertEquals(0, locked.duel().openingShield());
        take("护心丹", 1);
        denied("护心丹", 10, 9);
        assertSame(locked, s.activity.huntRound);
        var before = JSON.valueToTree(s);
        JsonNode trial = JSON.valueToTree(engine.execute(s, "combat/preview", wolf().set("rotation", JSON.createArrayNode())));
        assertEquals(6, trial.at("/battle/duel/openingShield").intValue());
        assertEquals(before, JSON.valueToTree(s));
        assertTrue(engine.advance(s, 20_000));
        assertEquals(9335, s.supplyCenti);
        assertEquals(12, s.guardRounds);
        assertEquals(6, s.activity.huntRound.duel().turns().getFirst().blocked());
        assertEquals(100, s.activity.huntRound.costCenti());
        assertTrue(engine.advance(s, 40_000));
        assertEquals(11, s.guardRounds);
        assertEquals(9235, s.supplyCenti);
        assertEquals(6, s.lastBattle.duel().openingShield());
        engine.execute(s, "activities/stop", JSON.createObjectNode().put("activityId", s.activity.activityId.toString()));
        assertEquals(11, s.guardRounds);
        assertNull(s.activity);
    }

    @Test void aLockedLastChargeCannotCoverAnotherWolfAndEnduranceIncludesTheUnprotectedPrice() {
        s.supplyCenti = 1430;
        s.guardRounds = 1;
        var estimate = engine.hunt(s);
        assertEquals(1, estimate.afterGuard().guardedRounds());
        assertEquals(665, estimate.afterGuard().costCenti());
        assertEquals("3", engine.execute(s, "activities/preview", wolf()).get("maxRounds"));
        engine.execute(s, "activities/start", wolf());
        assertEquals(6, s.activity.huntRound.duel().openingShield());
        assertEquals(0, engine.hunt(s).duel().openingShield());
        assertEquals("3", engine.execute(s, "activities/preview", wolf()).get("maxRounds"));
        assertTrue(engine.advance(s, 20_000));
        assertEquals(0, s.guardRounds);
        assertEquals(665, s.activity.huntRound.costCenti());
        assertTrue(engine.advance(s, 60_000));
        assertEquals(0, s.supplyCenti);
        assertEquals(3, s.wolfKills);
        assertEquals("CULTIVATION", s.activity.type);
    }

    @Test void shieldWorksBeforeAFirstStrikeAndAlsoInSecrets() {
        var altered = (ObjectNode) V25.deepCopy();
        ((ObjectNode) altered.at("/duel/opponents/灰狼")).withArray("pattern").set(0, "抢攻");
        s.guardRounds = 2;
        var first = new Hunting(new Rules(s, altered, NO_BONUS)).plan("灰狼").duel().turns().getFirst();
        assertTrue(first.enemyFirst());
        assertTrue(first.blocked() > 0);
        s.supplyCenti = 100_000;
        s.stageIndex = 11;
        s.cultivation = r.required();
        var zone = JSON.createObjectNode().put("targetCode", "青木灵谷·外围").put("type", "SECRET");
        engine.execute(s, "activities/start", zone);
        var locked = s.activity.huntRound;
        assertEquals(6, locked.duel().openingShield());
        assertTrue(engine.advance(s, locked.periodMs()));
        assertEquals(1, s.guardRounds);
        assertEquals(1, s.kills.get("青木灵谷·外围"));
    }

    @Test void shieldExpiringDuringOfflineHuntingMatchesSmallSyncsAndRecovery() {
        var batch = new GameEngine(RELEASE, () -> 0L, 1, NO_BONUS);
        var split = engine.newGame(0);
        var partial = engine.newGame(0);
        for (var state : List.of(s, split, partial)) {
            state.supplyCenti = 10_000;
            state.guardRounds = 3;
            engine.execute(state, "activities/start", wolf());
        }
        assertTrue(engine.advance(s, 110_001));
        for (long t : List.of(10_000L, 20_000L, 40_130L, 60_000L, 110_001L)) assertTrue(engine.advance(split, t));
        for (int i = 0; i < 10 && partial.settledAtMs < 110_001; i++) batch.advance(partial, 110_001);
        for (var state : List.of(s, split, partial)) {
            assertEquals(8370, state.supplyCenti);
            assertEquals(5, state.wolfKills);
            assertEquals(0, state.guardRounds);
            assertEquals(s.activity.progress, state.activity.progress);
            assertEquals(s.activity.huntRound, state.activity.huntRound);
            assertEquals(s.activity.gains, state.activity.gains);
            assertEquals(s.lastBattle, state.lastBattle);
        }
    }
}
