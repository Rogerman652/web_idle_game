package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AlchemyTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final JsonNode V25 = CONFIG.version("test-v25");
    private static final Draw NO_BONUS = (seed, n, key) -> 999_999;
    private static final NavigableMap<Long,JsonNode> RELEASE = new TreeMap<>(Map.of(0L, V25));
    private final GameEngine engine = new GameEngine(RELEASE, () -> 0L, 10000, NO_BONUS);
    private final GameState s = engine.newGame(0);
    private final Rules r = new Rules(s, V25, NO_BONUS);

    private ObjectNode formula(String code) {
        return (ObjectNode) V25.at("/alchemy/formulas/" + code + "/standard").deepCopy();
    }

    private ObjectNode mix(String code, ObjectNode formula) {
        return JSON.createObjectNode().put("targetCode", code).set("formula", formula);
    }

    private ObjectNode custom() {
        var f = formula("回血丹");
        f.withObject("guide").put("itemCode", "聚灵草");
        return mix("回血丹", f).put("type", "CRAFTING");
    }

    private JsonNode preview(String code, ObjectNode f) {
        return JSON.valueToTree(engine.execute(s, "alchemy/preview", mix(code, f)));
    }

    private static ObjectNode target(String code) {
        return JSON.createObjectNode().put("type", "CRAFTING").put("targetCode", code);
    }

    @Test void everyStandardIsValidOnTheStarterFurnaceAndAllHistoricalInputsArePreserved() {
        var before = JSON.valueToTree(s);
        var old = CONFIG.version("test-v24");
        int count = 0;
        for (var entry : V25.at("/alchemy/formulas").properties()) {
            String code = entry.getKey();
            var p = preview(code, formula(code));
            assertTrue(p.at("/alchemy/valid").asBoolean(), code);
            assertFalse(p.path("available").asBoolean());
            assertEquals(0, p.at("/alchemy/excess").asInt());
            assertEquals(V25.path("recipes").path(code).path("inputs"), p.path("inputs"));
            if (old.path("recipes").has(code)) {
                count++;
                assertEquals(old.path("recipes").path(code), V25.path("recipes").path(code));
            }
        }
        assertEquals(24, count);
        assertEquals(before, JSON.valueToTree(s));
    }

    @Test void heatCountsSlotsInsteadOfQuantityAndDoesNotCrossSubsidizeStrength() {
        var f = formula("回春丹");
        f.withObject("assistant").put("itemCode", "清心莲").put("quantity", 2);
        var one = preview("回春丹", f);
        assertEquals(0, one.at("/alchemy/heat").asInt());
        assertTrue(one.at("/alchemy/valid").asBoolean());
        f.withObject("assistant").put("quantity", 1);
        f.set("assistant2", f.get("assistant").deepCopy());
        var split = preview("回春丹", f);
        assertEquals(-1, split.at("/alchemy/heat").asInt());
        assertTrue(split.at("/alchemy/issues").toString().contains("第二辅药格"));
        assertEquals("热", split.at("/alchemy/guide/effect").asText());
        assertEquals(2, split.at("/inputs/清心莲").intValue());
        r.equipped("炼丹").itemCode = "二阶丹炉";
        assertFalse(preview("回春丹", f).at("/alchemy/valid").asBoolean());
        f.withObject("guide").put("itemCode", "赤阳花");
        assertTrue(preview("回春丹", f).at("/alchemy/valid").asBoolean());
        f.withObject("main").put("itemCode", "赤阳花");
        f.withObject("assistant2").put("quantity", 5);
        var shortfall = preview("回春丹", f);
        assertEquals(1, shortfall.at("/alchemy/main/actual").intValue());
        assertEquals(3, shortfall.at("/alchemy/main/required").intValue());
        assertFalse(shortfall.at("/alchemy/valid").asBoolean());
        f.withObject("main").put("itemCode", "聚灵草").put("quantity", 3);
        assertTrue(preview("回春丹", f).at("/alchemy/issues").toString().contains("活血"));
    }

    @Test void mixedMainSlotsAcceptDifferentHerbsAndRejectExcessCapacity() {
        var f = formula("聚灵丹");
        f.withObject("main").put("quantity", 2);
        f.putObject("main2").put("itemCode", "灵芝").put("quantity", 1);
        f.withObject("guide").put("itemCode", "清心莲");
        r.equipped("炼丹").itemCode = "三阶丹炉";
        assertFalse(preview("聚灵丹", f).at("/alchemy/valid").booleanValue());
        r.equipped("炼丹").itemCode = "四阶丹炉";
        var mixed = preview("聚灵丹", f);
        assertTrue(mixed.at("/alchemy/valid").booleanValue());
        assertEquals(5, mixed.at("/alchemy/main/actual").intValue());
        assertEquals(2, mixed.at("/alchemy/excess").intValue());
        f.withObject("main").put("quantity", 18);
        assertTrue(preview("聚灵丹", f).at("/alchemy/valid").booleanValue());
        f.withObject("main").put("quantity", 19);
        assertTrue(preview("聚灵丹", f).at("/alchemy/issues").toString().contains("容量"));
        f.withObject("main").put("quantity", 25);
        assertThrows(GameRejection.class, () -> preview("聚灵丹", f));
    }

    @Test void theRequiredCorePowderAndPillCannotBeReplaced() {
        var f = formula("筑基丹");
        f.withObject("main").put("itemCode", "聚灵精华").put("quantity", 4);
        assertEquals(2, preview("筑基丹", f).at("/inputs/一阶魔核").intValue());
        f.withObject("main").put("itemCode", "铁矿石");
        assertThrows(GameRejection.class, () -> preview("筑基丹", f));
        for (String code : List.of("回春丹·进阶", "凝元丹", "融灵丹")) {
            var locked = formula(code);
            var result = preview(code, locked);
            assertTrue(result.at("/alchemy/lockedGuide").asBoolean());
            assertEquals(1, result.at("/alchemy/fixed").size());
            locked.withObject("guide").put("itemCode", "凝血草");
            assertFalse(preview(code, locked).at("/alchemy/valid").asBoolean());
            assertThrows(GameRejection.class, () -> engine.execute(s, "alchemy/save", mix(code, locked)));
        }
        var direct = formula("生肌丹");
        direct.withObject("guide").put("itemCode", "凝血草");
        assertTrue(preview("生肌丹", direct).at("/alchemy/issues").toString().contains("药引还差"));
        var cold = formula("回春丹·进阶");
        cold.withObject("main").put("itemCode", "凝血精华");
        var issues = preview("回春丹·进阶", cold).at("/alchemy/issues").toString();
        assertTrue(issues.contains("请调整主辅药材"));
        assertFalse(issues.contains("需性热药引"));
    }

    @Test void recommendationMergesStockAndPrioritizesRoundsBeforeSurplus() {
        var body = JSON.createObjectNode().put("targetCode", "回血丹").put("recommend", true);
        r.give("凝血草", 2, 0, false);
        var none = engine.execute(s, "alchemy/preview", body);
        assertEquals(false, none.get("recommended"));
        assertEquals("0", none.get("maxRounds"));
        r.give("聚灵草", 5, 0, false);
        var before = JSON.valueToTree(s);
        JsonNode enough = JSON.valueToTree(engine.execute(s, "alchemy/preview", body));
        assertTrue(enough.path("recommended").asBoolean());
        assertEquals(2, enough.at("/inputs/凝血草").intValue());
        assertEquals(1, enough.at("/inputs/聚灵草").intValue());
        assertEquals("1", enough.path("maxRounds").asText());
        assertEquals(before, JSON.valueToTree(s));
        r.give("凝血精华", 10, 0, false);
        var more = engine.execute(s, "alchemy/preview", body);
        assertEquals("5", more.get("maxRounds"));
        assertNull(s.activity);
    }

    @Test void startSaveDefaultAndTradeRespectSeparateFormulasAndFailedSwitches() {
        r.give("凝血草", 5, 0, false);
        r.give("聚灵草", 1, 0, false);
        var alt = custom();
        engine.execute(s, "activities/start", alt);
        assertTrue(engine.advance(s, 30_000));
        var active = s.activity;
        engine.execute(s, "activities/start", alt);
        engine.execute(s, "alchemy/save", alt);
        engine.execute(s, "activities/default", JSON.createObjectNode().set("defaultActivity", alt));
        assertEquals(s.defaultActivity.formula, active.formula);
        assertEquals(s.savedFormulas.get("回血丹"), active.formula);
        engine.execute(s, "alchemy/save", mix("回血丹", formula("回血丹")));
        assertTrue(s.savedFormulas.isEmpty());
        assertNotNull(s.defaultActivity.formula);
        assertEquals(1, Market.reserved(r, "聚灵草"));
        assertEquals(2, Market.reserved(r, "凝血草"));
        assertThrows(GameRejection.class, () -> Market.act(r, "market.sell", "聚灵草", 1));
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", target("回气丹")));
        var bad = custom();
        bad.withObject("/formula/guide").put("itemCode", "赤阳花");
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", bad));
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/default",
                JSON.createObjectNode().set("defaultActivity", bad)));
        assertSame(active, s.activity);
        assertEquals(new Fraction(1, 2), active.progress);
        assertEquals(5, r.owned("凝血草"));
        engine.execute(s, "activities/start", target("回血丹"));
        assertNotEquals(active.activityId, s.activity.activityId);
        assertNull(s.activity.formula);
        assertEquals(Fraction.ZERO, s.activity.progress);
        engine.execute(s, "activities/start", mix("回血丹", formula("回血丹")).put("type", "CRAFTING"));
        assertTrue(engine.advance(s, 90_000));
        assertNull(s.activity, "同编号的默认方不能在耗尽时自行重开");
        assertEquals(2, r.owned("凝血草"));
        assertEquals(1, r.owned("聚灵草"));
        assertEquals(1, r.owned("回血丹"));
    }

    @Test void naturalCompletionCanStartADifferentCustomDefaultWithoutEditingIt() {
        engine.execute(s, "alchemy/save", custom());
        engine.execute(s, "activities/default", JSON.createObjectNode().set("defaultActivity", custom()));
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", custom()));
        r.give("凝血草", 2, 0, false);
        r.give("聚灵草", 4, 0, false);
        engine.execute(s, "activities/start", target("回气丹"));
        assertTrue(engine.advance(s, 60_000));
        assertEquals("回血丹", s.activity.targetCode);
        assertEquals(s.defaultActivity.formula, s.activity.formula);
        assertTrue(engine.advance(s, 120_000));
        assertEquals(1, r.owned("回血丹"));
        assertEquals(0, r.owned("凝血草"));
        assertEquals(0, r.owned("聚灵草"));
        assertNull(s.activity);
    }

    @Test void oneBatchSplitAndResumedSettlementProduceIdenticalCostsAndRewards() {
        var limited = new GameEngine(RELEASE, () -> 0L, 1, NO_BONUS);
        var split = engine.newGame(0);
        var resumed = engine.newGame(0);
        for (var state : List.of(s, split, resumed)) {
            var rules = new Rules(state, V25, NO_BONUS);
            rules.give("凝血草", 8, 0, false);
            rules.give("聚灵草", 5, 0, false);
            engine.execute(state, "activities/start", custom());
            state.activity.seed = "aa".repeat(32);
            state.activity.activityId = new UUID(1, 2);
        }
        assertTrue(engine.advance(s, 270_000));
        for (long time : List.of(1001L, 65_000L, 165_033L, 270_000L)) assertTrue(engine.advance(split, time));
        assertFalse(limited.advance(resumed, 270_000));
        assertThrows(GameRejection.class, () -> limited.execute(resumed, "alchemy/save", custom()));
        for (int i = 0; i < 10 && resumed.catchupTargetAtMs != null; i++) limited.advance(resumed, 999_999);
        for (var state : List.of(s, split, resumed)) {
            var rules = new Rules(state, V25, NO_BONUS);
            assertEquals(270_000, state.settledAtMs);
            assertEquals(4, rules.owned("回血丹"));
            assertEquals(0, rules.owned("凝血草"));
            assertEquals(1, rules.owned("聚灵草"));
            assertEquals("CULTIVATION", state.activity.type);
            assertEquals(s.activity.activityId, state.activity.activityId);
            assertEquals(new Fraction(33), state.cultivation);
            assertEquals(JSON.valueToTree(s.mastery), JSON.valueToTree(state.mastery));
            assertEquals(JSON.valueToTree(s.skills), JSON.valueToTree(state.skills));
        }
    }

    @Test void firstRoundSavedAndFailedSecondSuccessfulAndDoubledChargeOnlyTheActualMixture() {
        Draw draw = (seed, n, key) -> switch (key) {
            case "saving" -> n == 1 ? 0 : 999_999;
            case "success" -> n == 1 ? 999_999 : 0;
            case "extra" -> 0;
            default -> 999_999;
        };
        var controlled = new GameEngine(RELEASE, () -> 0L, 100, draw);
        s.skills.get("炼丹").level = 20;
        s.mastery.get("生肌丹").level = 75;
        var f = formula("生肌丹");
        f.withObject("assistant").put("itemCode", "冰灵草").put("quantity", 2);
        for (String item : List.of("龙血藤", "冰灵草", "凝血精华", "寒晶粉")) r.give(item, 4, 0, false);
        controlled.execute(s, "activities/start", mix("生肌丹", f).put("type", "CRAFTING"));
        assertTrue(controlled.advance(s, 114_286));
        assertEquals(4, r.owned("冰灵草"));
        assertEquals(0, r.owned("生肌丹"));
        assertEquals(new Fraction(5, 2), s.mastery.get("生肌丹").xp);
        assertEquals(new Fraction(20), s.activity.gains.get("炼丹经验"));
        assertTrue(controlled.advance(s, 228_572));
        assertEquals(2, r.owned("冰灵草"));
        assertEquals(3, r.owned("寒晶粉"));
        assertEquals(2, r.owned("生肌丹"));
        assertEquals(new Fraction(-2), s.activity.gains.get("消耗-冰灵草"));
        assertEquals(new Fraction(15, 2), s.mastery.get("生肌丹").xp);
        assertEquals(Fraction.ZERO, s.mastery.get("生肌丹·进阶").xp);
    }

    @Test void commissionCostAllowsForPurchasableAlternativesAndGuaranteedMasteryYield() {
        var board = new OrderBoard(r);
        assertEquals(13, board.cost("回血丹")); // 三份折后 9，宗师确定产量 2。
        assertTrue(board.cost("聚灵丹") <= (2 * 22 + 9 + 9) / 2);
        for (String item : List.of("回血丹", "回气丹", "聚灵丹", "回春丹", "凝灵丹", "生肌丹", "培元丹",
                "龙血丹", "玄灵丹", "血玉丹", "天元丹")) {
            int cost = board.cost(item);
            assertTrue(cost > V25.at("/market/sell").path(item).intValue(), item);
        }
    }

    @Test void masteryAndDoubleOutputCannotOverproduceLifetimePillsOrChargeAnotherRound() {
        var controlled = new GameEngine(RELEASE, () -> 0L, 100, (seed, n, key) -> "saving".equals(key) ? 999_999 : 0);
        for (String name : List.of("玉髓丹", "开窍丹")) {
            var state = controlled.newGame(0);
            var rules = new Rules(state, V25, NO_BONUS);
            var def = V25.path("recipes").path(name);
            int cap = V25.path("items").path(name).path("limit").intValue();
            state.skills.get("炼丹").level = def.path("level").intValue();
            state.mastery.get(name).level = 100;
            state.temperUses.put(name, cap - 1);
            for (var input : def.path("inputs").properties()) rules.give(input.getKey(), 10, 0, false);
            var before = controlled.execute(state, "activities/preview", target(name));
            assertEquals(1, before.get("remainingPills"));
            assertEquals(2L, before.get("baseQuantity"));
            assertEquals(1L, before.get("maxOutput"));
            long period = (long) before.get("periodMs");
            controlled.execute(state, "activities/start", target(name));
            assertTrue(controlled.advance(state, period + 60_000));
            assertEquals(1, rules.owned(name));
            assertEquals("CULTIVATION", state.activity.type);
            assertEquals("已备足终身用量", state.segments.getFirst().stopReason);
            assertFalse(state.segments.getFirst().gains.containsKey("额外产出轮次"));
            assertTrue(state.cultivation.compareTo(new Fraction(66)) >= 0);
            for (var input : def.path("inputs").properties()) assertEquals(10 - input.getValue().intValue(), rules.owned(input.getKey()));
            controlled.execute(state, "inventory/use", JSON.createObjectNode()
                    .put("stackId", rules.stack(name, "").stackId.toString()).put("quantity", "1"));
            assertEquals(0, rules.owned(name));
            var after = controlled.execute(state, "activities/preview", target(name));
            assertEquals(0, after.get("remainingPills"));
            assertEquals(0L, after.get("maxOutput"));
            assertThrows(GameRejection.class, () -> controlled.execute(state, "activities/start", target(name)));
            assertThrows(GameRejection.class, () -> controlled.execute(state, "activities/default",
                    JSON.createObjectNode().set("defaultActivity", target(name))));
        }
    }

    @Test void orderDeliveryAndAutomaticGardenSaleReserveTheCustomGuide() {
        r.give("凝血草", 2, 0, false);
        r.give("聚灵草", 1, 0, false);
        engine.execute(s, "activities/start", custom());
        var order = new OrderBoard.Order("one", 0, "客商", "普通", "聚灵草", 1, 3, 20);
        s.commerce.accepted.put("one", order);
        var board = new OrderBoard(r);
        assertThrows(GameRejection.class, () -> board.act("guild.deliver", "one"));
        assertEquals(order, s.commerce.accepted.get("one"));
        s.plots.put("1", new Plot("聚灵草", 0L, 10_000L, 6));
        s.gardenAuto.put("1", new Garden.Automation("聚灵草", false));
        s.gardenSell.put("聚灵草", 0L);
        assertTrue(engine.advance(s, 10_000));
        assertEquals(1, r.owned("聚灵草"));
        assertEquals("回血丹", s.activity.targetCode);
        assertTrue(engine.advance(s, 60_000));
        assertEquals(1, r.owned("回血丹"));
    }

    @Test void oldRunningAndLateSavesCarryTheirProgressWithoutReplayingIngredients() {
        var versions = new TreeMap<Long,JsonNode>();
        versions.put(0L, CONFIG.version("test-v24"));
        versions.put(30_000L, V25);
        var timeline = new GameEngine(versions, () -> 0, 100, NO_BONUS);
        for (boolean late : List.of(false, true)) {
            var state = timeline.newGame(0);
            var rules = new Rules(state, versions.firstEntry().getValue(), NO_BONUS);
            rules.give("凝血草", 6, 0, false);
            timeline.execute(state, "activities/start", target("回血丹"));
            assertThrows(GameRejection.class, () -> timeline.execute(state, "activities/start", custom()));
            if (late) assertTrue(engineFor(versions.firstEntry().getValue()).advance(state, 40_000));
            assertTrue(timeline.advance(state, 60_000));
            assertEquals("test-v25", state.configVersion);
            assertEquals(1, state.activity.roundNo);
            assertNull(state.activity.formula);
            assertEquals(3, rules.owned("凝血草"));
            assertEquals(1, rules.owned("回血丹"));
            assertTrue(state.mastery.containsKey("澄脉丹"));
        }
    }

    private GameEngine engineFor(JsonNode version) {
        return new GameEngine(new TreeMap<>(Map.of(0L, version)), () -> 0L, 100, NO_BONUS);
    }
}
