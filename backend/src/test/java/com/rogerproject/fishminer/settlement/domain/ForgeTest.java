package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ForgeTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v5".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0L, 10000, Draw::sample);
    final GameState state = engine.newGame(CUT);
    final Rules r = new Rules(state, CONFIG.version("test-v5"), Draw::sample);

    private ObjectNode request(Stack item) {
        return JSON.createObjectNode().put("stackId", item.stackId.toString())
                .put("slot", r.item(item.itemCode).path("slot").asText())
                .put("quality", item.quality).put("level", r.enhancement(item));
    }

    private Stack give(String code, int quality, int count) {
        r.give(code, count, quality, false);
        return r.stack(code, r.createStack(code, quality).variantKey);
    }

    private Stack wear(Stack st) {
        var args = request(st);
        engine.execute(state, "equipment/equip", args);
        return r.equipped(args.path("slot").asText());
    }

    @Test void cardsAndDetailsUseTheSameBonusesWithoutSpendingMaterials() {
        give("铁锭", 0, 5);
        state.mastery.computeIfAbsent("铁剑", key -> new GameState.Progress()).level = 75;
        var card = engine.productionSummary(state, new GameState.Target("CRAFTING", "铁剑"));
        var target = JSON.createObjectNode().put("type", "CRAFTING").put("targetCode", "铁剑");
        var detail = JSON.valueToTree(engine.execute(state, "activities/preview", target));
        assertEquals("2", card.get("maxRounds"));
        assertEquals(52174L, card.get("actualPeriodMs"));
        assertEquals(card.get("actualPeriodMs"), detail.path("periodMs").asLong());
        assertEquals(150000, detail.path("masterySpeedPpm").asInt());
        assertEquals(6, detail.path("masteryRewards").size());
        assertEquals(90, detail.at("/masteryRewards/4/level").asInt());
        assertEquals(12, detail.at("/qualityDetails/传说/value").asInt());
        assertEquals(100, detail.at("/qualityDetails/传说/essence").asInt());
        assertEquals(5, r.owned("铁锭"));
        assertNull(state.activity);
    }

    @Test void allRecipesSpendTwoBarsAndEarnSeparateMastery() {
        give("铁锭", 0, 6);
        for (var code : List.of("铁剑", "铁甲", "狼牙坠")) {
            var target = JSON.createObjectNode().put("type", "CRAFTING").put("targetCode", code);
            var preview = engine.execute(state, "activities/preview", target);
            assertEquals(60000L, preview.get("periodMs"));
            assertEquals(5, ((Map<?,?>) preview.get("qualityPpm")).size());
            engine.execute(state, "activities/start", target);
            assertTrue(engine.advance(state, state.settledAtMs + 60000));
            assertEquals(new Fraction(5), state.mastery.get(code).xp);
            assertEquals(1, state.inventory.stream().filter(i -> code.equals(i.itemCode) && i.quality != null).count());
        }
        assertEquals(0, r.owned("铁锭"));
        assertEquals(3, state.skills.get("炼器").level);
    }

    @Test void batchReturnsAndPromotionAreNeverProfitable() {
        int[] returns = {1, 3, 10, 30, 100};
        for (int q = 0; q < returns.length; q++) {
            var st = give("铁甲", q, 2);
            var args = request(st).put("quantity", "2");
            long before = r.owned("炼器精华");
            var preview = engine.execute(state, "equipment/preview", args.put("action", "DISMANTLE"));
            assertEquals(Map.of("炼器精华", Integer.toString(2 * returns[q])), preview.get("returns"));
            assertEquals(before, r.owned("炼器精华"));
            engine.execute(state, "equipment/dismantle", args);
            assertEquals(before + 2 * returns[q], r.owned("炼器精华"));
            assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/dismantle", args));
        }
        assertEquals(0, r.owned("铁矿石"));
        var original = give("铁剑", 0, 3);
        var green = give("铁剑", 1, 1);
        engine.execute(state, "equipment/promote", request(original));
        assertEquals(2, original.quantity);
        assertEquals(2, green.quantity);
        assertEquals(6, green.value);
        assertEquals(284, r.owned("炼器精华"));
        var tool = r.equipped("炼器");
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/promote", request(tool)));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/enhance", request(green)));
        assertEquals(284, r.owned("炼器精华"));
    }

    @Test void dismantleChecksEveryStackAndTotalBeforeChangingInventory() {
        var operations = new Operations(r);
        var sword = give("铁剑", 0, 21);
        var armor = give("铁甲", 1, 5);
        var worn = wear(give("狼牙坠", 2, 1));
        var first = request(sword).put("quantity", "20");
        var second = request(armor).put("quantity", "5");
        var batch = JSON.createArrayNode().add(first).add(second);
        var expected = Map.of("炼器精华", "35");
        assertEquals(expected, operations.dismantle(batch, true));
        assertThrows(GameRejection.class, () -> operations.dismantle(List.of(), false));
        for (var bad : List.of(first, request(worn).put("quantity", "1"),
                request(r.equipped("炼器")).put("quantity", "1"), second.deepCopy().put("quantity", "6"),
                second.deepCopy().put("quantity", "0"), second.deepCopy().put("stackId", "missing"))) {
            assertThrows(GameRejection.class, () -> operations.dismantle(List.of(first, bad), false));
            assertEquals(21, sword.quantity);
            assertEquals(5, armor.quantity);
            assertEquals(0, r.owned("炼器精华"));
        }
        r.give("炼器精华", Long.MAX_VALUE - 34, 0, false);
        assertThrows(GameRejection.class, () -> operations.dismantle(batch, false));
        assertEquals(21, sword.quantity);
        assertEquals(5, armor.quantity);
        r.remove(r.stack("炼器精华", ""), 1);
        assertEquals(expected, operations.dismantle(batch, false));
        assertEquals(Long.MAX_VALUE, r.owned("炼器精华"));
        assertEquals(1, sword.quantity);
        assertFalse(state.inventory.contains(armor));
        assertSame(worn, r.equipped("饰品"));
    }

    @Test void thresholdsRoundingInheritanceAndCaps() {
        var sword = wear(give("铁剑", 0, 1));
        var args = request(sword);
        var preview = engine.execute(state, "equipment/preview", args.put("action", "ENHANCE"));
        assertEquals(false, preview.get("available"));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/enhance", args));
        give("炼器精华", 0, 290);
        engine.execute(state, "equipment/enhance", args);
        assertEquals(17, r.stat("attack"));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/enhance", request(sword)));
        state.skills.get("炼器").level = 10;
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/enhance", args));
        for (int i = 2; i <= 5; i++) {
            var next = request(sword);
            var p = engine.execute(state, "equipment/preview", next.put("action", "ENHANCE"));
            assertEquals(i - 1, r.enhancement(sword));
            engine.execute(state, "equipment/enhance", next);
            assertEquals(p.get("after"), r.attributes());
            assertEquals(17 + i / 2, r.stat("attack"));
        }
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/enhance", request(sword)));
        assertEquals(160, r.owned("炼器精华"));
        for (int i = 0; i < 4; i++) {
            var next = request(r.equipped("武器"));
            var p = engine.execute(state, "equipment/preview", next.put("action", "PROMOTE"));
            engine.execute(state, "equipment/promote", next);
            assertEquals(p.get("after"), r.attributes());
        }
        var legendary = r.equipped("武器");
        assertEquals("传说", legendary.quality);
        assertEquals(30, r.stat("attack"));
        assertEquals(0, r.owned("炼器精华"));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/promote", request(legendary)));
        assertThrows(GameRejection.class, () -> engine.execute(state, "equipment/dismantle", request(legendary).put("quantity","1")));
        engine.execute(state, "equipment/unequip", request(legendary));
        assertEquals(12, r.stat("attack"));
        wear(give("铁剑", 1, 1));
        assertEquals(21, r.stat("attack"));
        assertEquals(0, r.enhancement(wear(give("铁甲", 0, 1))));
        assertEquals(Fraction.ZERO, state.skills.get("炼器").xp);
    }

    @Test void migrationAndOfflineCraftingKeepProgressAndQualityDraws() {
        var old = engine.newGame(CUT - 30000);
        old.cultivation = new Fraction(137, 3);
        var legacy = new Rules(old, CONFIG.version("test-v4"), Draw::sample);
        legacy.give("铁锭", 200, 0, false);
        engine.execute(old, "activities/start", JSON.createObjectNode().put("type","CRAFTING").put("targetCode","铁剑"));
        var split = JSON.convertValue(old, GameState.class);
        assertTrue(engine.advance(split, CUT));
        assertEquals(new Fraction(1,2), split.activity.progress);
        assertEquals(old.cultivation, split.cultivation);
        assertEquals(1, split.mastery.get("铁甲").level);
        assertEquals(0, split.slotEnhancements.get("饰品"));
        long end = CUT + 5_000_000;
        assertTrue(engine.advance(old, end));
        for (long t = CUT; t < end; t += 37123) assertTrue(engine.advance(split, Math.min(t + 37123, end)));
        assertEquals(old.activity.gains, split.activity.gains);
        assertEquals(old.activity.progress, split.activity.progress);
        assertEquals(old.mastery.get("铁剑").xp, split.mastery.get("铁剑").xp);
        assertEquals(10, split.skills.get("炼器").level);
    }

    @Test void upgradedPendantDoesNotHealOrRewriteTheCurrentHuntRound() {
        var pendant = wear(give("狼牙坠", 0, 1));
        give("炼器精华", 0, 9);
        give("回血丹", 0, 1);
        engine.execute(state, "activities/start", JSON.createObjectNode().put("type","HUNTING").put("targetCode","灰狼"));
        var locked = state.activity.huntRound;
        assertTrue(engine.advance(state, CUT + 10000));
        engine.execute(state, "equipment/enhance", request(pendant));
        assertEquals(122, r.stat("maxHp"));
        engine.execute(state, "equipment/promote", request(pendant));
        assertEquals(126, r.stat("maxHp"));
        assertEquals(100, state.hp);
        assertSame(locked, state.activity.huntRound);
        assertTrue(engine.advance(state, CUT + locked.periodMs()));
        assertTrue(state.activity.huntRound.costCenti() < locked.costCenti());
        assertEquals(0, r.owned("炼器精华"));
    }

    @Test void lateUpgradeKeepsExistingGearAndDoesNotReplayOldRefunds() {
        var old = engine.newGame(CUT - 1);
        var history = new Rules(old, CONFIG.version("test-v4"), Draw::sample);
        history.give("铁甲", 2, 0, false);
        var armor = history.stack("铁甲", history.createStack("铁甲", 0).variantKey);
        var input = JSON.createObjectNode().put("stackId", armor.stackId.toString()).put("quantity","1");
        engine.execute(old, "equipment/dismantle", input);
        old.settledAtMs = CUT + 1000;
        assertTrue(engine.advance(old, old.settledAtMs));
        assertEquals("test-v5", old.configVersion);
        assertEquals(1, armor.quantity);
        assertEquals(1, history.owned("铁矿石"));
        assertEquals(0, history.owned("炼器精华"));
        engine.execute(old, "equipment/dismantle", input);
        assertEquals(1, history.owned("铁矿石"));
        assertEquals(1, history.owned("炼器精华"));
    }
}
