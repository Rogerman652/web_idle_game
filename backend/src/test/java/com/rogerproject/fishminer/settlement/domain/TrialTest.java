package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v11".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final String TOWER = "三元试炼塔·三元守护者";
    private static final String SWORD = "赤焰玄灵剑";
    private static final String VALLEY = "赤焰地窟·熔岩深谷";
    private int roll = 999999;
    private final Draw draw = (seed, number, key) -> roll;
    private final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0, 5000, draw);
    private final GameState state = engine.newGame(CUT);
    private final Rules r = new Rules(state, CONFIG.version("test-v11"), draw);

    private ObjectNode target(String name) {
        return JSON.createObjectNode().put("type", "SECRET").put("targetCode", name);
    }

    private void stage(int index) {
        state.stageIndex = index;
        state.cultivation = index % 3 == 2 ? r.required() : Fraction.ZERO;
        state.supplyCenti = 10_000_000;
        state.defaultActivity = null;
    }

    private void equip(String name, int quality) {
        r.give(name, 1, quality, false);
        var piece = r.stack(name, r.createStack(name, quality).variantKey);
        engine.execute(state, "equipment/equip", JSON.createObjectNode()
                .put("stackId", piece.stackId.toString()).put("slot", r.item(name).path("slot").asText()));
    }

    private void advance(long ms) {
        assertTrue(engine.advance(state, state.settledAtMs + ms));
    }

    private Map<String,Object> plan() {
        return engine.execute(state, "breakthrough/preview", JSON.createObjectNode());
    }

    private ObjectNode attempt() {
        return JSON.createObjectNode().put("attemptId", plan().get("attemptId").toString());
    }

    @Test void masterHasNoExtraGateAndEarlyGrandMasterCanFarmEveryPiece() {
        stage(8);
        for (String item : List.of("赤炎精华", "玄岩精华", "青木精华")) r.give(item, 80, 0, false);
        assertEquals(720000L, new Hunting(r).plan("赤焰地窟·外围").periodMs());
        assertThrows(GameRejection.class, () -> engine.execute(state, "activities/start", target(VALLEY)));
        roll = 0;
        engine.execute(state, "breakthrough/confirm", attempt());
        assertEquals(9, state.stageIndex);
        assertEquals(5350L, r.attributes().get("combatPower"));
        assertEquals(6, state.slotEnhancements.size());
        for (var zone : r.c.path("secrets").properties()) {
            if (zone.getValue().has("gear")) assertTrue(r.unlocked(new GameState.Target("SECRET", zone.getKey())));
        }
        assertFalse(r.unlocked(new GameState.Target("SECRET", "青木灵谷·核心")));
        assertFalse(r.unlocked(new GameState.Target("SECRET", TOWER)));
        for (String item : List.of("铁剑", "铁盔", "铁甲", "铁靴", "铁戒", "狼牙坠")) equip(item, 0);
        assertEquals(6943L, r.attributes().get("combatPower"));
        assertEquals(1593L, r.attributes().get("gearPower"));
    }

    @Test void ordinarySetCanEnterAtFullAndItsPaceMatchesTheSimulation() {
        stage(9);
        for (var name : r.c.at("/gearSets/三元玄灵/items")) equip(name.asText(), 0);
        assertFalse(r.unlocked(new GameState.Target("SECRET", TOWER)));
        stage(11);
        assertEquals(57, r.stat("attack"));
        assertEquals(34, r.stat("defense"));
        assertEquals(320, r.stat("maxHp"));
        assertEquals(13952L, r.attributes().get("combatPower"));
        assertTrue(r.unlocked(new GameState.Target("SECRET", TOWER)));
        var zone = r.c.path("secrets").path(TOWER);
        assertEquals(808000, r.rating().efficiency(zone));
        assertEquals(3564357L, new Hunting(r).plan(TOWER).periodMs());
    }

    @Test void wearPreviewAndTrialRecheckEvenWithHighPower() {
        stage(11);
        int count = 0;
        for (var name : r.c.at("/gearSets/三元玄灵/items")) {
            if (++count == 6) break;
            equip(name.asText(), 4);
            assertEquals(count, r.rating().count("三元玄灵"));
            if (count == 2) assertEquals(100000, r.rating().bonus("attack"));
            if (count == 4) assertEquals(150000, r.rating().bonus("defense"));
        }
        assertTrue((long) r.attributes().get("combatPower") > 12000);
        assertThrows(GameRejection.class, () -> engine.execute(state, "activities/start", target(TOWER)));
        assertThrows(GameRejection.class, () -> engine.execute(state, "activities/default",
                JSON.createObjectNode().set("defaultActivity", target(TOWER))));
        equip("青木灵坠", 0);
        assertEquals(250000L, r.rating().bonus("power"));
        roll = 0;
        engine.execute(state, "activities/start", target(TOWER));
        long period = state.activity.huntRound.periodMs();
        advance(period + period / 2);
        assertEquals(1, r.owned("三元试炼印记"));
        assertEquals(5, r.owned("炼器精华"));
        assertTrue(state.inventory.stream().anyMatch(i -> SWORD.equals(i.itemCode) && "普通".equals(i.quality)));
        var args = JSON.createObjectNode().put("stackId", r.equipped("项链").stackId.toString())
                .put("slot", "项链").put("action", "UNEQUIP");
        var preview = engine.execute(state, "equipment/preview", args);
        assertNotNull(state.activity);
        engine.execute(state, "equipment/unequip", args);
        assertEquals(preview.get("after"), r.attributes());
        assertNull(state.activity);
        assertEquals(1, r.owned("三元试炼印记"));
    }

    @Test void guaranteeDuplicatesAndSplitSettlementUseSameSequence() {
        stage(9);
        engine.execute(state, "activities/start", target(VALLEY));
        long duration = state.activity.huntRound.periodMs();
        var split = JSON.convertValue(state, GameState.class);
        advance(duration * 30 - 1);
        assertEquals(29, state.secretMisses.get(SWORD));
        advance(duration * 30 + 1);
        var batches = new GameEngine(CONFIG.releases(), () -> 0, 7, draw);
        for (long end : new long[]{CUT + 12 * duration + 1, state.settledAtMs}) {
            while (!batches.advance(split, end)) split = JSON.convertValue(split, GameState.class);
        }
        assertEquals(state.supplyCenti, split.supplyCenti);
        assertEquals(state.activity.gains, split.activity.gains);
        assertEquals(state.secretMisses, split.secretMisses);
        assertTrue(state.secretMisses.isEmpty());
        var stack = r.stack(SWORD, r.createStack(SWORD, 4).variantKey);
        assertEquals(2, stack.quantity);
        var body = JSON.createObjectNode();
        body.putArray("items").addObject().put("stackId", stack.stackId.toString()).put("quantity", "2");
        engine.execute(state, "equipment/dismantle-batch", body);
        assertEquals(300, r.owned("炼器精华"));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/dismantle-batch", body));
        assertEquals(300, r.owned("炼器精华"));
    }

    @Test void mixedQualityKeepsEnhancementAndUsesSetPrice() {
        stage(9);
        state.slotEnhancements.put("武器", 2);
        equip(SWORD, 0);
        assertEquals(44L, r.stat("attack"));
        r.give("炼器精华", 10, 0, false);
        var args = JSON.createObjectNode().put("stackId", r.equipped("武器").stackId.toString())
                .put("slot", "武器").put("level", 2).put("quality", "普通").put("action", "PROMOTE");
        var preview = engine.execute(state, "equipment/preview", args);
        assertEquals(10, r.owned("炼器精华"));
        engine.execute(state, "equipment/promote", args);
        assertEquals(0, r.owned("炼器精华"));
        assertEquals(46L, r.stat("attack"));
        assertEquals(preview.get("after"), r.attributes());
        assertEquals(2, r.enhancement(r.equipped("武器")));
    }

    @Test void sealsRequiredWithOldCrystalRetainedOnFailureAndConsumedOnce() {
        stage(11);
        r.give("三元灵心", 1, 0, false);
        assertEquals(false, plan().get("available"));
        r.give("三元试炼印记", 10, 0, false);
        assertEquals(false, engine.execute(state, "breakthrough/confirm", attempt()).get("success"));
        assertEquals(10, r.owned("三元试炼印记"));
        assertEquals(1, r.owned("三元灵心"));
        state.cultivation = r.required();
        roll = 0;
        var request = attempt();
        var result = engine.execute(state, "breakthrough/confirm", request);
        assertEquals(true, result.get("success"));
        assertEquals(result, engine.execute(state, "breakthrough/confirm", request));
        assertEquals(0, r.owned("三元试炼印记"));
        assertEquals(0, r.owned("三元灵心"));
        assertEquals(12, state.stageIndex);
    }

    @Test void migrationPreservesSlotAndFirstRoundDoesNotGainNewDrops() {
        var old = engine.newGame(CUT - 1000);
        old.stageIndex = 9;
        old.supplyCenti = 100000;
        old.slotEnhancements.put("饰品", 4);
        var oldRules = new Rules(old, CONFIG.version("test-v10"), draw);
        var piece = oldRules.createStack("狼牙坠", 0);
        piece.quantity = 1;
        piece.slot = "饰品";
        old.inventory.add(piece);
        engine.execute(old, "activities/start", target("赤焰地窟·内域"));
        long end = old.settledAtMs + old.activity.huntRound.periodMs();
        roll = 0;
        assertTrue(engine.advance(old, end));
        assertEquals("项链", piece.slot);
        assertEquals(4, old.slotEnhancements.get("项链"));
        assertFalse(old.slotEnhancements.containsKey("饰品"));
        assertTrue(old.inventory.stream().noneMatch(i -> "赤焰灵戒".equals(i.itemCode)));
        assertTrue(engine.advance(old, end + old.activity.huntRound.periodMs()));
        assertTrue(old.inventory.stream().anyMatch(i -> "赤焰灵戒".equals(i.itemCode)));
    }
}
