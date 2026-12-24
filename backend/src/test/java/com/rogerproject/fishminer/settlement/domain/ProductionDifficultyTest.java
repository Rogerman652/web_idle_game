package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class ProductionDifficultyTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final Draw NO_BONUS = (seed, n, key) -> 999_999;
    private final ObjectNode config = (ObjectNode) CONFIG.version("test-v9");
    private final GameEngine engine;
    private final GameState s;
    private final Rules rules;

    ProductionDifficultyTest() {
        engine = new GameEngine(new TreeMap<>(Map.<Long,JsonNode>of(0L, config)), () -> 0, 10000, NO_BONUS);
        s = engine.newGame(0);
        rules = new Rules(s, config, NO_BONUS);
    }

    private ObjectNode target(String code) {
        return JSON.createObjectNode().put("targetCode", code)
                .put("type", config.path("monsters").has(code) ? "HUNTING"
                        : config.path("gathering").has(code) ? "GATHERING" : "CRAFTING");
    }

    @ParameterizedTest
    @CsvSource({"9,1,10", "10,2,3.5", "19,2,3.5", "20,4,1", "30,8,0.2", "40,12,0.05",
            "50,16,0", "60,24,0", "70,32,0", "80,40,0", "90,50,0", "100,60,0"})
    void gatheringKeepsFullMastery(int level, int speed, String xp) {
        var skill = s.skills.get("采药");
        skill.level = level;
        var input = target("凝血草");
        var period = new Fraction(30000, speed);
        assertEquals(period.ceil(), engine.execute(s, "activities/preview", input).get("periodMs"));
        engine.execute(s, "activities/start", input);
        assertTrue(engine.advance(s, period.ceil()));
        assertEquals(1, rules.owned("凝血草"));
        assertEquals(xp, skill.xp.decimal());
        assertEquals(new Fraction(5), s.mastery.get("凝血草").xp);
    }

    @ParameterizedTest
    @CsvSource({"铁矿石,挖矿,7500", "铁锭,材料加工,7500", "铁剑,炼器,15000",
            "回血丹,炼丹,15000", "聚气散,炼丹,30000", "二阶药锄,炼器,60000"})
    void usesOnlyTheRelevantSkillAndRecipeLevel(String code, String skill, long duration) {
        s.skills.get(skill).level = 20;
        var input = target(code);
        var summary = engine.productionSummary(s, JSON.convertValue(input, GameState.Target.class));
        assertEquals(duration, summary.get("actualPeriodMs"));
        assertEquals(duration, engine.execute(s, "activities/preview", input).get("periodMs"));
        assertEquals(30000L, engine.execute(s, "activities/preview", target("凝血草")).get("periodMs"));
    }

    @Test void failureHalvesBothAwardsAfterAttenuation() {
        s.skills.get("炼丹").level = 50;
        rules.give("聚灵草", 10, 0, false);
        rules.give("凝血草", 5, 0, false);
        rules.give("一阶魔核", 2, 0, false);
        engine.execute(s, "activities/start", target("筑基丹"));
        assertTrue(engine.advance(s, 10000));
        assertEquals(0, rules.owned("筑基丹"));
        assertEquals(0, rules.owned("一阶魔核"));
        assertEquals(new Fraction(1, 40), s.skills.get("炼丹").xp);
        assertEquals(new Fraction(5, 2), s.mastery.get("筑基丹").xp);
    }

    @Test void promotionOnLastRoundChangesOnlyNextRoundAndSurvivesRestarts() {
        var skill = s.skills.get("采药");
        skill.level = 9;
        skill.xp = new Fraction(Progression.requiredXp(false, true, false, 9) - 10);
        engine.execute(s, "activities/start", target("凝血草"));
        var split = JSON.convertValue(s, GameState.class);
        assertTrue(engine.advance(s, 90000));
        assertEquals(5, s.activity.roundNo);
        assertEquals(10, skill.level);
        assertEquals(new Fraction(14), skill.xp);
        var batches = new GameEngine(new TreeMap<>(Map.<Long,JsonNode>of(0L, config)), () -> 0, 1, NO_BONUS);
        for (long time : new long[]{29999, 30000, 40234, 90000, 90000}) {
            while (!batches.advance(split, time)) split = JSON.convertValue(split, GameState.class);
        }
        assertEquals(JSON.valueToTree(s.activity), JSON.valueToTree(split.activity));
        assertEquals(JSON.valueToTree(s.skills), JSON.valueToTree(split.skills));
        assertEquals(JSON.valueToTree(s.mastery), JSON.valueToTree(split.mastery));
        assertEquals(rules.owned("凝血草"), new Rules(split, config, NO_BONUS).owned("凝血草"));
    }

    @Test void oldRoundAtBoundaryUsesOldRewardsAndPartialProgressCarriesAcross() {
        var releases = new TreeMap<Long,JsonNode>();
        releases.put(0L, CONFIG.version("test-v8"));
        releases.put(45000L, config);
        var timeline = new GameEngine(releases, () -> 0, 10000, NO_BONUS);
        for (long start : new long[]{0, 15000}) {
            var state = timeline.newGame(start);
            state.skills.get("采药").level = 10;
            timeline.execute(state, "activities/start", target("凝血草"));
            assertTrue(timeline.advance(state, 45000));
            assertEquals(1, state.activity.roundNo);
            assertEquals(new Fraction(10), state.skills.get("采药").xp);
            assertEquals(start == 0 ? new Fraction(1, 2) : Fraction.ZERO, state.activity.progress);
            assertTrue(timeline.advance(state, start == 0 ? 52500 : 60000));
            assertEquals(2, state.activity.roundNo);
            assertEquals(new Fraction(27, 2), state.skills.get("采药").xp);
        }
    }

    @Test void protectsOnlyWhenNoHigherTierCanBeMadeWithoutRareDropsOrCombat() {
        var pill = target("聚气散");
        s.skills.get("炼丹").level = 60;
        assertEquals(5000, engine.execute(s, "activities/preview", pill).get("skillXpPpm"));
        s.skills.get("采药").level = 40;
        s.skills.get("挖矿").level = 40;
        assertEquals(5000, engine.execute(s, "activities/preview", pill).get("skillXpPpm"));
        s.skills.get("材料加工").level = 20;
        assertEquals(0, engine.execute(s, "activities/preview", pill).get("skillXpPpm"));
        assertEquals(5000, engine.execute(s, "activities/preview", target("生肌丹")).get("skillXpPpm"));
        s.skills.get("采药").level = 90;
        assertEquals(5000, engine.execute(s, "activities/preview", target("血玉参")).get("skillXpPpm"));
        assertEquals(0, engine.execute(s, "activities/preview", target("赤血参")).get("skillXpPpm"));
        engine.execute(s, "activities/start", target("血玉参"));
        assertTrue(engine.advance(s, 5625));
        assertEquals(new Fraction(3, 2), s.skills.get("采药").xp);
    }

    @Test void lateV8SaveUsesCommittedProgressAndInitializesNewTargetsOnce() {
        long cut = CONFIG.releases().entrySet().stream()
                .filter(e -> "test-v9".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
        var timeline = new GameEngine(CONFIG.releases(), () -> 0, 10000, NO_BONUS);
        var old = timeline.newGame(cut - 1);
        old.skills.get("采药").level = 20;
        timeline.execute(old, "activities/start", target("凝血草"));
        old.activity.progress = new Fraction(1, 3);
        old.settledAtMs = cut + 5000;
        assertFalse(timeline.execute(old, "activities/preview", target("凝血草")).containsKey("skillTier"));
        assertTrue(timeline.advance(old, cut + 10000));
        assertEquals("test-v9", old.configVersion);
        assertEquals(1, old.activity.roundNo);
        assertEquals(Fraction.ZERO, old.activity.progress);
        assertEquals(Fraction.ONE, old.skills.get("采药").xp);
        assertTrue(old.mastery.containsKey("血玉丹·进阶"));
        assertTrue(timeline.advance(old, cut + 10000));
        assertEquals(1, old.activity.roundNo);
    }

    @Test void bothRecipesMergeProductsAndRetainMasteryWithoutSpendingSupply() {
        var timeline = new GameEngine(new TreeMap<>(Map.<Long,JsonNode>of(0L, config)), () -> 0, 10000,
                (seed, n, key) -> 0);
        s.skills.get("炼丹").level = 40;
        s.defaultActivity = null;
        long time = 0;
        for (var name : new String[]{"血玉丹", "血玉丹·进阶"}) {
            var recipe = config.path("recipes").path(name);
            recipe.path("inputs").properties().forEach(e -> rules.give(e.getKey(), e.getValue().asLong(), 0, false));
            var preview = timeline.execute(s, "activities/preview", target(name));
            assertEquals("血玉丹", preview.get("itemCode"));
            timeline.execute(s, "activities/start", target(name));
            time += recipe.path("periodMs").asLong();
            assertTrue(timeline.advance(s, time));
            assertEquals(new Fraction(5), s.mastery.get(name).xp);
            assertNull(s.activity);
        }
        assertEquals(2, rules.stack("血玉丹", "").quantity);
        assertEquals(0, s.supplyCenti);
        assertThrows(GameRejection.class, () -> timeline.execute(s, "activities/start", target("灰狼")));
        var use = JSON.createObjectNode().put("stackId", rules.stack("血玉丹", "").stackId.toString());
        assertThrows(GameRejection.class, () -> timeline.execute(s, "inventory/use", use.put("quantity", "3")));
        assertEquals(0, s.supplyCenti);
        timeline.execute(s, "inventory/use", use.put("quantity", "2"));
        assertEquals(1600000, s.supplyCenti);
        assertEquals(0, rules.owned("血玉丹"));
        timeline.execute(s, "activities/start", target("灰狼"));
        var round = s.activity.huntRound;
        assertTrue(timeline.advance(s, time + round.periodMs()));
        assertEquals(1600000 - round.costCenti(), s.supplyCenti);
    }

    @Test void highGradePowerAndToxicityUseTheSelectedStackAndRejectOverflowAtomically() {
        s.stageIndex = 6;
        rules.give("凝灵丹", 4, 0, false);
        var use = JSON.createObjectNode().put("stackId", rules.stack("凝灵丹", "").stackId.toString());
        assertThrows(GameRejection.class, () -> engine.execute(s, "inventory/use", use.put("quantity", "4")));
        assertEquals(4, rules.owned("凝灵丹"));
        assertEquals(Fraction.ZERO, s.power);
        engine.execute(s, "inventory/use", use.put("quantity", "3"));
        assertEquals(new Fraction(1800), s.power);
        assertEquals(new Fraction(54), s.toxicity);
        assertEquals(1, rules.owned("凝灵丹"));
    }

    @Test void everyConfiguredTaskUnlocksAtItsLevelAndSettlesOneRound() {
        Draw succeed = (seed, n, key) -> "success".equals(key) ? 0 : 999999;
        var timeline = new GameEngine(new TreeMap<>(Map.<Long,JsonNode>of(0L, config)), () -> 0, 10000, succeed);
        for (String group : new String[]{"gathering", "recipes"}) {
            for (var row : config.path(group).properties()) {
                String name = row.getKey();
                var task = row.getValue();
                var input = target(name);
                var state = timeline.newGame(0);
                var r = new Rules(state, config, succeed);
                var skill = state.skills.get(task.path("skill").asText());
                int required = task.path("level").asInt();
                task.path("inputs").properties().forEach(e -> r.give(e.getKey(), e.getValue().asLong(), 0, false));
                if (required > 1) {
                    skill.level = required - 1;
                    assertThrows(GameRejection.class, () -> timeline.execute(state, "activities/start", input), name);
                }
                skill.level = required;
                long speed = 0;
                boolean tool = ToolUpgrade.isTool(r, task);
                if (tool) {
                    var item = r.item(task.path("item").asText());
                    String slot = item.path("slot").asText();
                    state.skills.get(slot).level = item.path("level").asInt();
                    var prior = config.path("items").properties().stream().filter(e ->
                            slot.equals(e.getValue().path("slot").asText())
                            && e.getValue().path("tier").asInt() == item.path("tier").asInt() - 1)
                            .findFirst().orElseThrow();
                    r.equipped(slot).itemCode = prior.getKey();
                    if ("炼器".equals(slot)) speed = prior.getValue().path("speedPpm").asLong();
                }
                var preview = timeline.execute(state, "activities/preview", input);
                assertEquals(task.path("item").asText(), preview.get("itemCode"), name);
                long period = new Fraction(task.path("periodMs").asLong() * 1000000, 1000000 + speed).ceil();
                assertEquals(period, preview.get("periodMs"), name);
                assertEquals(0, preview.get("tierSpeedPpm"), name);
                assertEquals(1000000, preview.get("skillXpPpm"), name);
                timeline.execute(state, "activities/start", input);
                assertTrue(timeline.advance(state, period), name);
                // 工具自动生效，普通成品只核对背包。
                long produced = state.inventory.stream().filter(st -> (tool ? st.slot != null : st.slot == null)
                        && st.itemCode.equals(task.path("item").asText())).mapToLong(st -> st.quantity).sum();
                assertEquals(task.path("quantity").asLong(), produced, name);
                task.path("inputs").fieldNames().forEachRemaining(code -> assertEquals(0, r.owned(code), name));
                assertEquals(new Fraction(task.path("skillXp").asLong()), skill.xp, name);
                assertEquals(new Fraction(task.path("masteryXp").asLong()), state.mastery.get(name).xp, name);
            }
        }
    }

    @Test void additiveBonusesAndSameTierLock() {
        var input = target("凝血草");
        ((ObjectNode) config.at("/gathering/凝血草")).put("level", 5);
        assertEquals(false, engine.execute(s, "activities/preview", input).get("available"));
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", input));
        s.skills.get("采药").level = 10;
        s.mastery.get("凝血草").level = 50;
        rules.equipped("采药").itemCode = "二阶药锄";
        assertEquals(13334L, engine.execute(s, "activities/preview", input).get("periodMs"));
        engine.execute(s, "activities/start", input);
        assertTrue(engine.advance(s, 40000));
        assertEquals(3, s.activity.roundNo);
        assertEquals(Fraction.ZERO, s.activity.progress);
    }
}
