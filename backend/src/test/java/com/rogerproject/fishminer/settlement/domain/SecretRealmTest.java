package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SecretRealmTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v10".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final long HOUR = 3_600_000;
    private int roll = 999999;
    private final Draw draw = (seed, number, key) -> roll;
    private final GameEngine engine = new GameEngine(CONFIG.releases().headMap(CUT, true), () -> 0L, 10000, draw);
    private final GameState state = engine.newGame(CUT);
    private final Rules rules = new Rules(state, CONFIG.version("test-v10"), draw);

    private ObjectNode secret(String code) {
        return JSON.createObjectNode().put("type", "SECRET").put("targetCode", code);
    }

    private void explore(String code) {
        engine.execute(state, "activities/start", secret(code));
    }

    private void advance(long ms) {
        assertTrue(engine.advance(state, state.settledAtMs + ms));
    }

    private void use(String item, int count) {
        engine.execute(state, "inventory/use", JSON.createObjectNode()
                .put("stackId", rules.stack(item, "").stackId.toString()).put("quantity", Integer.toString(count)));
    }

    @Test void gatesAndLegacySaveNeedNoReserve() {
        var old = engine.newGame(CUT - 1);
        old.stageIndex = 8;
        old.cultivation = new Fraction(3047230);
        old.supplyCenti = 5000;
        var zone = secret("玄岩古境·外围");
        assertThrows(GameRejection.class, () -> engine.execute(old, "activities/start", zone));
        assertTrue(engine.advance(old, CUT));
        assertTrue(old.mastery.containsKey("融灵丹"));
        engine.execute(old, "activities/start", zone);
        assertEquals(Fraction.ZERO, old.reserve);
        state.stageIndex = 8;
        state.supplyCenti = 5000;
        state.cultivation = rules.required().sub(Fraction.ONE);
        assertThrows(GameRejection.class, () -> explore("赤焰地窟·外围"));
        assertThrows(GameRejection.class, () -> engine.execute(state, "activities/default",
                JSON.createObjectNode().set("defaultActivity", zone)));
        state.cultivation = rules.required();
        explore("赤焰地窟·外围");
        assertThrows(GameRejection.class, () -> explore("赤焰地窟·内域"));
        state.stageIndex = 9;
        explore("赤焰地窟·内域");
        state.stageIndex = 11;
        state.cultivation = rules.required().sub(Fraction.ONE);
        assertThrows(GameRejection.class, () -> explore("赤焰地窟·核心"));
        assertEquals("赤焰地窟·内域", state.activity.targetCode);
    }

    @ParameterizedTest
    @CsvSource({"9,36,48,60", "12,75,100,125"})
    void threeStagesUseCalibratedHours(int stage, long early, long middle, long late) {
        state.stageIndex = stage;
        engine.execute(state, "activities/start", JSON.createObjectNode().put("type", "CULTIVATION"));
        int index = stage;
        long deadline = CUT;
        for (long hours : new long[]{early, middle, late}) {
            deadline += hours * HOUR;
            assertTrue(engine.advance(state, deadline - 1000));
            assertEquals(index, state.stageIndex);
            assertFalse(rules.full());
            advance(2000);
            if (++index < stage + 3) assertEquals(index, state.stageIndex);
            else assertTrue(rules.full());
        }
        advance(100 * HOUR);
        assertEquals(rules.cap(), state.reserve);
        assertNull(state.activity);
        if (stage == 12) assertNull(engine.execute(state, "breakthrough/preview", JSON.createObjectNode()).get("attemptId"));
    }

    @ParameterizedTest
    @CsvSource({"8,外围,80,凝元斗晶,凝元丹,700000", "11,核心,40,三元灵心,融灵丹,650000"})
    void threeZonesTake48HoursAndFailureKeepsCrystal(int stage, String layer, int amount, String crystal,
                                                     String pill, int probability) {
        state.stageIndex = stage;
        state.cultivation = rules.required();
        state.supplyCenti = 1_000_000;
        for (String area : List.of("赤焰地窟", "玄岩古境", "青木灵谷")) {
            String code = area + "·" + layer;
            explore(code);
            advance(16 * HOUR);
            assertEquals(amount, rules.owned(rules.c.path("secrets").path(code).path("material").asText()));
            assertEquals(amount, state.activity.roundNo);
        }
        assertEquals(CUT + 48 * HOUR, state.settledAtMs);
        rules.give(pill, 1, 0, false);
        var request = JSON.createObjectNode().put("pillCode", pill);
        var plan = engine.execute(state, "breakthrough/preview", request);
        assertEquals(probability + 200000, plan.get("successPpm"));
        assertEquals(0, rules.owned(crystal));
        engine.execute(state, "breakthrough/cancel", attempt(plan));
        plan = engine.execute(state, "breakthrough/preview", request);
        var result = engine.execute(state, "breakthrough/confirm", attempt(plan));
        assertEquals(false, result.get("success"));
        assertEquals(result, engine.execute(state, "breakthrough/confirm", attempt(plan)));
        assertEquals(0, rules.owned(pill));
        assertEquals(1, rules.owned(crystal));
        assertFalse(rules.full());
        assertTrue(rules.unlocked(state.activity));
        state.cultivation = rules.required();
        var retry = engine.execute(state, "breakthrough/preview", JSON.createObjectNode());
        assertEquals(probability + 100000, retry.get("successPpm"));
        assertEquals(List.of(rules.material(crystal, 1)), retry.get("materials"));
        roll = 0;
        assertEquals(true, engine.execute(state, "breakthrough/confirm", attempt(retry)).get("success"));
        assertEquals(0, rules.owned(crystal));
        assertEquals(stage + 1, state.stageIndex);
        assertEquals(0, state.failures);
    }

    private ObjectNode attempt(Map<String,Object> plan) {
        return JSON.createObjectNode().put("attemptId", plan.get("attemptId").toString());
    }

    @Test void splitResumeAndSwitchPreserveIndependentPity() {
        state.stageIndex = 12;
        state.supplyCenti = 1_000_000;
        explore("赤焰地窟·内域");
        advance(12 * HOUR - 1);
        assertEquals(47, state.secretMisses.get("赤焰果"));
        explore("玄岩古境·内域");
        advance(HOUR / 4);
        explore("赤焰地窟·内域");
        assertEquals(Fraction.ZERO, state.activity.progress);
        advance(HOUR / 4);
        assertEquals(1, rules.owned("赤焰果"));
        assertEquals(1, state.secretMisses.get("石髓液"));
        explore("青木灵谷·核心");
        var split = JSON.convertValue(state, GameState.class);
        var batches = new GameEngine(CONFIG.releases().headMap(CUT, true), () -> 0L, 7, draw);
        advance(24 * HOUR - 1);
        assertEquals(0, rules.owned("长生灵果"));
        advance(1);
        assertEquals(1, rules.owned("长生灵果"));
        long end = state.settledAtMs;
        for (long t : new long[]{end - HOUR * 13, end - 1, end}) {
            while (!batches.advance(split, t)) split = JSON.convertValue(split, GameState.class);
        }
        assertEquals(state.secretMisses, split.secretMisses);
        assertEquals(state.activity.gains, split.activity.gains);
        assertEquals(state.activity.eventNo, split.activity.eventNo);
        assertEquals(state.supplyCenti, split.supplyCenti);
        assertEquals(60, rules.owned("青木灵晶"));
        assertEquals(0, state.wolfKills);
        assertEquals(Fraction.ZERO, state.arts.get("纳气诀").xp);
    }

    @Test void temperLimitsIncludeInventoryAndDoNotHealOrChangeCurrentRound() {
        state.stageIndex = 11;
        state.cultivation = rules.required();
        state.supplyCenti = 1_000_000;
        roll = 0;
        long hp = state.hp;
        for (var entry : rules.c.path("secrets").properties()) {
            var zone = entry.getValue();
            if (!zone.has("reward")) continue;
            String item = zone.path("reward").asText();
            int limit = rules.item(item).path("limit").asInt();
            explore(entry.getKey());
            advance(state.activity.huntRound.periodMs() * (limit + 1));
            assertEquals(limit, rules.owned(item));
            var locked = state.activity.huntRound;
            assertThrows(GameRejection.class, () -> use(item, limit + 1));
            use(item, limit);
            assertSame(locked, state.activity.huntRound);
            advance(locked.periodMs());
            assertEquals(0, rules.owned(item));
        }
        assertEquals(hp, state.hp);
        assertEquals(39, rules.stat("attack"));
        assertEquals(19, rules.stat("defense"));
        assertEquals(260, rules.stat("maxHp"));
        state.stageIndex = 12;
        assertEquals(41, rules.stat("attack"));
    }

    @ParameterizedTest
    @CsvSource({"凝元丹,筑基丹,20,120000,900000", "融灵丹,凝元丹,30,150000,850000"})
    void alchemyMakesOptionalPills(String pill, String base, int level, long period, int success) {
        var recipe = rules.c.path("recipes").path(pill);
        assertEquals(1, recipe.path("inputs").path(base).asInt());
        var target = JSON.createObjectNode().put("type", "CRAFTING").put("targetCode", pill);
        state.skills.get("炼丹").level = level - 1;
        recipe.path("inputs").properties().forEach(e -> rules.give(e.getKey(), 1, 0, false));
        assertThrows(GameRejection.class, () -> engine.execute(state, "activities/start", target));
        state.skills.get("炼丹").level++;
        roll = 500000;
        var plan = engine.execute(state, "activities/preview", target);
        assertEquals(period, plan.get("periodMs"));
        assertEquals(success, plan.get("successPpm"));
        engine.execute(state, "activities/start", target);
        advance(period);
        assertEquals(1, rules.owned(pill));
        assertEquals(0, rules.owned(base));
        assertThrows(GameRejection.class, () -> use(pill, 1));
    }

    @Test void speedFloorAndSupplyStop() {
        state.stageIndex = 9;
        state.defaultActivity = null;
        assertThrows(GameRejection.class, () -> explore("赤焰地窟·外围"));
        var sword = rules.createStack("铁剑", 0);
        sword.quantity = 1;
        state.inventory.add(sword);
        sword.value = 100;
        sword.slot = "武器";
        state.supplyCenti = 10000;
        explore("赤焰地窟·外围");
        assertEquals(612000, state.activity.huntRound.periodMs());
        state.supplyCenti = state.activity.huntRound.costCenti();
        advance(HOUR);
        assertEquals(1, rules.owned("赤炎精华"));
        assertNull(state.activity);
        assertEquals(0, state.supplyCenti);
    }
}
