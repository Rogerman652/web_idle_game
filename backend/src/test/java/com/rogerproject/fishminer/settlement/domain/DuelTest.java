package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DuelTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long START = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v23".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final String TOWER = "三元试炼塔·三元守护者";
    private static final long TOWER_CHANGE = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v24".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final String VALLEY = "赤焰地窟·熔岩深谷";
    private static final JsonNode V23 = CONFIG.version("test-v23");
    private static final long HUNT_CHANGE = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v26".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0, 10000, Draw::sample);
    private final GameState s = engine.newGame(START);

    private Rules rules() { return new Rules(s, V23, Draw::sample); }

    private ObjectNode target(String code) {
        return JSON.createObjectNode().put("type", V23.path("secrets").has(code) ? "SECRET" : "HUNTING")
                .put("targetCode", code);
    }

    private ObjectNode tactics(String name, String... rows) {
        var args = target(name);
        var order = args.putArray("rotation");
        for (String row : rows) {
            var data = order.addArray();
            if (!row.isEmpty()) for (String code : row.split(" ")) data.add(code);
        }
        return args;
    }

    private GameState.HuntRound plan(String name) { return new Hunting(rules()).plan(name); }

    private JsonNode preview(String name, String... rows) {
        return JSON.valueToTree(engine.execute(s, "combat/preview", tactics(name, rows)).get("battle"));
    }

    private void save(String name, String... rows) {
        engine.execute(s, "combat/tactics", tactics(name, rows));
    }

    private void learn(String... codes) {
        for (String code : codes) {
            var art = V23.path("arts").path(code);
            assertTrue(art.has("grade"), code);
            s.arts.putIfAbsent(code, new GameState.Progress());
            if (art.has("slot")) s.equippedSkills.put(art.path("slot").asText(), code);
            else s.equippedMethod = code;
        }
    }

    private void wear(String name) {
        var rules = rules();
        rules.give(name, 1, 0, false);
        var item = rules.stack(name, rules.createStack(name, 0).variantKey);
        engine.execute(s, "equipment/equip", JSON.createObjectNode().put("stackId", item.stackId.toString())
                .put("slot", rules.item(name).path("slot").asText()));
    }

    @Test void openingWolfSpendsQiAndOnlyChargesOnCompletion() {
        var before = JSON.valueToTree(s);
        var steady = plan("灰狼");
        assertTrue(steady.duel().won());
        assertEquals(20_000, steady.periodMs());
        assertEquals(665, steady.costCenti());
        var first = steady.duel().turns().getFirst();
        assertEquals("土风火", first.pool());
        assertEquals(7, first.taken());
        assertEquals(18, first.steps().getFirst().damage());
        assertTrue(first.steps().getFirst().affinity());
        assertEquals(0, first.armor());
        assertEquals(0, steady.duel().enemyHp());
        assertEquals(93, steady.duel().hp());
        var safe = preview("灰狼", "DEFENSE SKILL BLOCK FOCUS");
        assertEquals(380, safe.path("costCenti").asInt());
        assertEquals(3, safe.at("/duel/turns/0/blocked").asInt());
        assertEquals(before, JSON.valueToTree(s));
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", target("灰狼")));
        rules().give("回血丹", 1, 0, false);
        engine.execute(s, "activities/start", target("灰狼"));
        assertEquals(steady, s.activity.huntRound);
        assertTrue(engine.advance(s, START + 19_999));
        assertNull(s.lastBattle);
        assertEquals(1, rules().owned("回血丹"));
        assertEquals(0, s.wolfKills);
        save("灰狼", "DEFENSE SKILL BLOCK FOCUS");
        assertEquals(steady, s.activity.huntRound);
        assertTrue(engine.advance(s, START + 20_000));
        assertEquals(9335, s.supplyCenti);
        assertEquals(1, s.wolfKills);
        assertEquals(1, rules().owned("魔兽皮"));
        assertEquals(steady.duel(), s.lastBattle.duel());
        assertEquals(380, s.activity.huntRound.costCenti());
        assertEquals(100, s.hp);
        assertEquals(52, s.qi);
        assertTrue(engine.advance(s, START + 20_000));
        assertEquals(1, s.wolfKills);
        save("灰狼");
        assertTrue(s.battlePlans.isEmpty());
        assertEquals(665, plan("灰狼").costCenti());
    }

    @Test void spendingAndWeightedRefillAreDeterministicAndBounded() {
        var config = V23.path("duel");
        var pool = new QiPool(config, config.path("styles").path("烈焰"), "火", "土", 75);
        pool.gather(99);
        assertEquals(4, pool.draw);
        assertEquals(6, pool.size());
        assertEquals(0, pool.add("风", 2));
        int fire = 0, earth = 0;
        StringBuilder sequence = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i == 6) pool.gather(3);
            String spent = pool.spend("", 1);
            sequence.append(spent);
            if (spent.equals("火")) fire++;
            if (spent.equals("土")) earth++;
        }
        assertEquals(4, fire, sequence.toString());
        assertEquals(2, earth);
        pool.add("土", 2);
        pool.add("风", 1);
        assertEquals("风", pool.spend("", 1));
        assertEquals("土土", pool.spend("土", 2));
        assertTrue(pool.chains("风", "火"));
        assertTrue(pool.chains("雷", "风"));
        assertFalse(pool.chains("", "风"));
    }

    @Test void anOpeningSequenceCanExploitChainAndBurnBeforeTheEnemyActs() {
        s.stageIndex = 9;
        learn("赤炎诀", "烈火拳", "轻身术");
        var row = preview(VALLEY, "MOVE SKILL SKILL").at("/duel/turns/0");
        assertTrue(row.path("enemyFirst").asBoolean());
        assertTrue(row.at("/steps/1/chain").asBoolean());
        assertTrue(row.at("/steps/1/affinity").asBoolean());
        assertTrue(row.path("burn").asInt() > 0);
        var reverse = preview(VALLEY, "SKILL MOVE SKILL").at("/duel/turns/0");
        assertFalse(reverse.at("/steps/0/chain").asBoolean());
        assertTrue(row.at("/steps/1/damage").asInt() > reverse.at("/steps/0/damage").asInt());
        learn("御风诀");
        assertFalse(preview(VALLEY, "MOVE SKILL").at("/duel/turns/0/enemyFirst").asBoolean());
        learn("纳气诀", "碎石掌");
        var shortQi = preview(VALLEY, "BLOCK SKILL SKILL").at("/duel/turns/0/steps/2");
        assertTrue(shortQi.path("skipped").asBoolean());
        assertTrue(shortQi.path("effect").asText().contains("气不足"));
    }

    @Test void intentOrderShieldDrainSealAndNormalAttackFollowActualDamage() {
        var heavy = preview("噬铁兽", "SKILL BLOCK").at("/duel/turns");
        var first = heavy.get(0);
        assertEquals("岩甲", first.path("intent").asText());
        assertEquals(10, first.at("/steps/0/absorbed").asInt());
        assertEquals(0, first.at("/steps/0/damage").asLong());
        assertEquals(185, first.path("enemyHp").asLong());
        assertEquals(3, first.path("blocked").asLong());
        assertEquals("蓄力", heavy.get(2).path("intent").asText());
        assertEquals(0, heavy.get(2).path("taken").asLong());
        assertEquals("重击", heavy.get(3).path("intent").asText());

        var turns = preview("通灵猿", "SKILL BLOCK").at("/duel/turns");
        assertTrue(turns.get(0).path("enemyFirst").asBoolean());
        assertEquals(0, turns.get(0).path("blocked").asInt());
        assertEquals("封气", turns.get(1).path("intent").asText());
        assertTrue(turns.get(1).path("sealed").asBoolean());
        assertEquals(2, turns.get(2).path("gathered").asText().length());
        assertEquals(3, turns.get(3).path("gathered").asText().length());

        var drain = preview("青木灵谷·外围", "").at("/duel/turns/0");
        assertEquals("NORMAL", drain.at("/steps/0/command").asText());
        assertEquals(drain.path("pool"), drain.path("left"));
        long damage = drain.at("/steps/0/damage").asLong();
        assertEquals(Math.min(damage, drain.path("taken").asLong() / 2), drain.path("enemyRestored").asLong());
        assertEquals(175 - damage + drain.path("enemyRestored").asLong(), drain.path("enemyHp").asLong());
    }

    @Test void storedQiAndFocusSurviveOneTurnButUnusedMovementAndChainsExpire() {
        var focused = preview("通灵猿", "FOCUS", "SKILL SKILL").at("/duel/turns");
        assertEquals(2, focused.get(0).path("left").asText().length());
        assertEquals(6, focused.get(1).path("pool").asText().length());
        assertTrue(focused.get(1).path("gathered").asText().startsWith("土"));
        assertEquals(400_000, focused.at("/1/steps/0/boostPpm").asLong());
        assertTrue(focused.at("/1/steps/1/boostPpm").asLong() <= 150_000);
        s.stageIndex = 9;
        learn("赤炎诀", "烈火拳", "轻身术");
        var late = preview(TOWER, "MOVE", "SKILL").at("/duel/turns/1/steps/0");
        assertFalse(late.path("chain").asBoolean());
        assertTrue(late.path("boostPpm").asLong() <= 150_000);
        var skip = preview(TOWER, "MOVE DEFENSE SKILL").at("/duel/turns/0/steps");
        assertTrue(skip.get(1).path("skipped").asBoolean());
        assertTrue(skip.get(2).path("chain").asBoolean());
        assertFalse(preview(TOWER, "MOVE BLOCK SKILL").at("/duel/turns/0/steps/2/chain").asBoolean());
    }

    @Test void winningBeforeRetaliationDoesNotCostSupplyUntilTheRoundActuallyFinishes() {
        s.stageIndex = 6;
        s.supplyCenti = 2000;
        learn("赤炎诀", "烈火拳", "轻身术", "铁布衫");
        engine.execute(s, "activities/start", target("灰狼"));
        var locked = s.activity.huntRound;
        assertEquals(1, locked.duel().turnCount());
        assertEquals(0, locked.duel().turns().getFirst().taken());
        assertEquals(100, locked.costCenti());
        learn("纳气诀", "碎石掌", "踏风步");
        assertTrue(engine.advance(s, START + locked.periodMs()));
        assertEquals(1900, s.supplyCenti);
        assertEquals(locked.duel(), s.lastBattle.duel());
        for (String code : List.of("赤炎诀", "烈火拳", "轻身术", "铁布衫"))
            assertTrue(s.arts.get(code).xp.compareTo(Fraction.ZERO) > 0, code);
        for (String code : List.of("纳气诀", "碎石掌", "踏风步"))
            assertEquals(Fraction.ZERO, s.arts.get(code).xp, code);
        assertEquals("纳气诀", s.activity.huntRound.duel().method());
        var last = s.lastBattle;
        engine.execute(s, "activities/stop", JSON.createObjectNode().put("activityId", s.activity.activityId.toString()));
        assertEquals(last, s.lastBattle);
        assertEquals(1L, s.wolfKills);
    }

    @Test void allSlotsStylesAndEnemiesCanBeSimulatedWithoutMutatingTheCharacter() {
        s.stageIndex = 11;
        s.cultivation = rules().required();
        s.supplyCenti = 100_000;
        for (var name : V23.at("/gearSets/三元玄灵/items")) wear(name.asText());
        learn("猛虎拳", "铁布衫", "轻身术", "凝神术");
        for (var e : V23.path("arts").properties()) {
            String code = e.getKey();
            learn(code);
            String action = e.getValue().path("slot").asText("SKILL");
            var captured = JSON.valueToTree(s);
            var view = preview(TOWER, action.equals("SKILL") ? "SKILL" : action + " SKILL");
            assertFalse(view.at("/duel/turns/0/steps/0/skipped").asBoolean(), code);
            assertEquals(code, e.getValue().has("slot") ? view.at("/duel/turns/0/steps/0/name").asText()
                    : view.at("/duel/method").asText());
            assertFalse(BattleTactics.art(V23, code).effect().isBlank());
            assertEquals(captured, JSON.valueToTree(s), code);
        }
        learn("烈焰诀", "炎龙破", "岩甲术", "踏风步", "凝神术");
        var periods = JSON.valueToTree(engine.attributes(s)).path("secretPeriods");
        assertEquals(13, periods.size());
        for (var e : V23.at("/duel/opponents").properties()) {
            String code = e.getKey();
            var result = plan(code);
            var summary = new Hunting(rules()).estimate(code);
            assertTrue(result.winnable(), code);
            assertTrue(result.periodMs() > 0 && result.costCenti() >= 100);
            assertEquals(result.costCenti(), summary.costCenti(), code);
            assertEquals(result.periodMs(), summary.periodMs(), code);
            assertEquals(result.duel().turnCount(), result.duel().turns().size());
            assertEquals(0, result.duel().enemyHp());
            if (periods.has(code)) assertEquals(result.periodMs(), periods.path(code).asLong(), code);
        }
        engine.execute(s, "activities/start", target(TOWER));
        long end = START + s.activity.huntRound.periodMs();
        assertTrue(engine.advance(s, end));
        assertEquals(1, rules().owned("三元试炼印记"));
        assertEquals(Fraction.ZERO, s.arts.get("炎龙破").xp);
        var sword = rules().equipped("武器");
        engine.execute(s, "equipment/unequip", JSON.createObjectNode().put("stackId", sword.stackId.toString()).put("slot", "武器"));
        assertEquals("CULTIVATION", s.activity.type);
        assertEquals(0, s.activity.roundNo);
        assertEquals(1, rules().owned("三元试炼印记"));
    }

    @Test void noDamageOrLethalResultsCannotCreateARewardLoop() {
        assertEquals("DEFEAT", preview(TOWER, "").at("/duel/outcome").asText());
        s.stageIndex = 9;
        s.supplyCenti = 100_000;
        learn("铁壁诀", "玄岩护体");
        save(VALLEY, "DEFENSE BLOCK");
        var projected = plan(VALLEY);
        assertEquals("LIMIT", projected.duel().outcome());
        assertEquals(12, projected.duel().turnCount());
        assertFalse(projected.winnable());
        assertEquals(0, projected.periodMs());
        assertEquals(0, projected.costCenti());
        assertEquals("0", engine.execute(s, "activities/preview", target(VALLEY)).get("maxRounds"));
        engine.execute(s, "activities/start", JSON.createObjectNode().put("type", "CULTIVATION"));
        var original = s.activity;
        assertThrows(GameRejection.class, () -> engine.execute(s, "activities/start", target(VALLEY)));
        assertSame(original, s.activity);
        learn("炎龙破");
        save(VALLEY, "SKILL SKILL FOCUS");
        engine.execute(s, "activities/start", target(VALLEY));
        var first = s.activity.huntRound;
        save(VALLEY, "DEFENSE BLOCK");
        assertEquals(first, s.activity.huntRound);
        s.defaultActivity = new GameState.Target("HUNTING", "灰狼");
        assertTrue(engine.advance(s, START + first.periodMs() + 100_000));
        assertNull(s.activity);
        assertEquals(1L, s.kills.get(VALLEY));
        assertEquals(first.duel(), s.lastBattle.duel());
        assertEquals(100_000 - first.costCenti(), s.supplyCenti);
        assertEquals(0L, s.wolfKills);
    }

    @Test void pendingHistoricalRoundsKeepTheirRecipientsAtAndAcrossCutover() {
        for (long offset : List.of(20_000L, 1L)) {
            var state = engine.newGame(START - offset);
            state.supplyCenti = 10000;
            engine.execute(state, "activities/start", target("灰狼"));
            var old = state.activity.huntRound;
            assertNull(old.duel());
            assertTrue(engine.advance(state, START));
            if (offset == 1) assertEquals(old, state.activity.huntRound);
            assertTrue(engine.advance(state, START + old.periodMs() - offset));
            assertNull(state.lastBattle);
            assertEquals(1L, state.wolfKills);
            assertEquals(9335, state.supplyCenti);
            assertNotNull(state.activity.huntRound.duel());
            assertEquals(new Fraction(1, 30), state.arts.get("碎石掌").xp);
        }
        var late = engine.newGame(START - 1);
        late.settledAtMs = START + 100;
        assertTrue(engine.advance(late, late.settledAtMs));
        assertEquals("test-v23", late.configVersion);
        assertEquals(0, late.wolfKills);
    }

    private void prepareTrial() {
        s.stageIndex = 11;
        s.cultivation = rules().required();
        s.supplyCenti = 100_000;
        for (var name : V23.at("/gearSets/三元玄灵/items")) wear(name.asText());
    }

    @Test void gearQuotesSimulateEachSavedTacticWithoutMutatingAnActiveRound() {
        s.supplyCenti = 10000;
        save("灰狼", "BLOCK SKILL");
        save("噬铁兽", "FOCUS", "SKILL SKILL");
        rules().give("铁剑", 1, 0, false);
        var sword = rules().stack("铁剑", rules().createStack("铁剑", 0).variantKey);
        engine.execute(s, "activities/start", target("灰狼"));
        var locked = s.activity.huntRound;
        var body = JSON.createObjectNode().put("action", "EQUIP").put("stackId", sword.stackId.toString())
                .put("slot", "武器").put("quantity", "1");
        var before = JSON.valueToTree(s);
        var preview = JSON.valueToTree(engine.execute(s, "equipment/preview", body));
        assertEquals(before, JSON.valueToTree(s));
        assertEquals(3, preview.path("huntChanges").size());
        assertEquals(380, preview.at("/huntChanges/灰狼/before/costCenti").asInt());
        for (var entry : preview.path("huntChanges").properties()) {
            assertEquals(JSON.valueToTree(engine.huntSummary(s, entry.getKey())), entry.getValue().path("before"));
        }
        engine.execute(s, "equipment/equip", body);
        assertEquals(locked, s.activity.huntRound);
        for (var entry : preview.path("huntChanges").properties()) {
            assertEquals(JSON.valueToTree(engine.huntSummary(s, entry.getKey())), entry.getValue().path("after"));
        }
        assertEquals(preview.at("/after/secretPeriods"), JSON.valueToTree(engine.attributes(s)).path("secretPeriods"));
        assertTrue(engine.advance(s, START + locked.periodMs()));
        assertEquals(preview.at("/huntChanges/灰狼/after/periodMs").asLong(), s.activity.huntRound.periodMs());
        assertEquals(locked.duel(), s.lastBattle.duel());
        assertEquals(9620, s.supplyCenti);
    }

    @Test void towerChallengeRewardsPreparationAndStillAllowsTheStarterAttack() {
        prepareTrial();
        assertTrue(engine.advance(s, TOWER_CHANGE));
        assertEquals("test-v24", s.configVersion);
        var steady = preview(TOWER);
        assertEquals(1600, steady.at("/duel/enemyMaxHp").asInt());
        assertEquals("WIN", steady.at("/duel/outcome").asText());
        assertEquals(12, steady.at("/duel/turnCount").asInt());
        var attack = preview(TOWER, "SKILL SKILL FOCUS");
        assertEquals(10, attack.at("/duel/turnCount").asInt());
        assertTrue(attack.path("periodMs").asLong() < steady.path("periodMs").asLong());
        assertEquals("LIMIT", preview(TOWER, "DEFENSE SKILL BLOCK FOCUS").at("/duel/outcome").asText());
        learn("烈焰诀", "炎龙破", "岩甲术", "踏风步", "凝神术");
        var advanced = preview(TOWER);
        assertEquals(6, advanced.at("/duel/turnCount").asInt());
        assertEquals("重击", advanced.at("/duel/turns/5/intent").asText());
        assertTrue(advanced.path("periodMs").asLong() < attack.path("periodMs").asLong());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void towerChangeAffectsOnlyNewRounds(boolean onBoundary) {
        prepareTrial();
        save(TOWER, "SKILL SKILL FOCUS");
        var old = plan(TOWER);
        long start = TOWER_CHANGE - (onBoundary ? old.periodMs() : 1);
        assertTrue(engine.advance(s, start));
        engine.execute(s, "activities/start", target(TOWER));
        assertEquals(600, s.activity.huntRound.duel().enemyMaxHp());
        assertTrue(engine.advance(s, TOWER_CHANGE));
        if (!onBoundary) {
            assertEquals(old, s.activity.huntRound);
            assertNull(s.lastBattle);
            assertEquals(1600, preview(TOWER).at("/duel/enemyMaxHp").asInt());
            assertTrue(engine.advance(s, start + old.periodMs()));
        }
        assertEquals(1L, rules().owned("三元试炼印记"));
        assertEquals(100_000 - old.costCenti(), s.supplyCenti);
        assertEquals(old.duel(), s.lastBattle.duel());
        assertEquals(1600, s.activity.huntRound.duel().enemyMaxHp());
        assertEquals(old.duel().rotation(), s.activity.huntRound.duel().rotation());
        assertEquals(10, s.activity.huntRound.duel().turnCount());
    }

    @Test void oneTurnKillPaysOnceAtOneSecondAndImmediatelyStartsTheNextWolf() {
        var state = engine.newGame(HUNT_CHANGE);
        state.stageIndex = 11;
        state.supplyCenti = 200;
        engine.execute(state, "activities/start", target("灰狼"));
        assertEquals(1, state.activity.huntRound.duel().turnCount());
        assertEquals(1000, state.activity.huntRound.periodMs());
        assertTrue(engine.advance(state, HUNT_CHANGE + 999));
        assertNull(state.lastBattle);
        assertEquals(200, state.supplyCenti);
        for (int i = 0; i < 2; i++) {
            assertTrue(engine.advance(state, HUNT_CHANGE + 1000));
            assertEquals(1, state.wolfKills);
            assertEquals(100, state.supplyCenti);
            assertEquals(HUNT_CHANGE + 1000, state.lastBattle.atMs());
            assertEquals(1000, state.activity.huntRound.periodMs());
        }
        assertTrue(engine.advance(state, HUNT_CHANGE + 2000));
        assertEquals(2, state.wolfKills);
        assertEquals(0, state.supplyCenti);
        assertEquals("CULTIVATION", state.activity.type);
    }

    @Test void onlyOrdinaryHuntsReplaceTheOldClockInQuotesAndActualRounds() {
        prepareTrial();
        learn("烈焰诀", "炎龙破", "岩甲术", "踏风步", "凝神术");
        var previous = new Hunting(new Rules(s, CONFIG.version("test-v25"), Draw::sample));
        assertTrue(engine.advance(s, HUNT_CHANGE));
        var current = new Hunting(new Rules(s, CONFIG.version("test-v26"), Draw::sample));
        for (var entry : V23.path("secrets").properties()) {
            String code = entry.getKey();
            assertEquals(previous.plan(code), current.plan(code), code);
        }
        for (var entry : V23.path("monsters").properties()) {
            String code = entry.getKey();
            var quote = preview(code);
            long ms = quote.at("/duel/turnCount").asLong() * 1000;
            assertTrue(ms > 0);
            assertEquals(ms, quote.path("periodMs").asLong(), code);
            assertEquals(ms, engine.huntSummary(s, code).periodMs(), code);
            engine.execute(s, "activities/start", target(code));
            assertEquals(ms, s.activity.huntRound.periodMs(), code);
            assertTrue(engine.advance(s, s.settledAtMs + ms));
            assertEquals(ms, s.lastBattle.periodMs(), code);
            assertEquals(1, s.activity.roundNo);
        }
    }

    @Test void lockedWolfFinishesAtOldPriceEvenWhenUpgradeIsLate() {
        for (long offset : List.of(20_000L, 1L, -100L)) {
            long start = HUNT_CHANGE - offset;
            var state = engine.newGame(Math.min(start, HUNT_CHANGE - 1));
            state.settledAtMs = start;
            state.supplyCenti = 10_000;
            engine.execute(state, "activities/start", target("灰狼"));
            assertEquals(20_000, state.activity.huntRound.periodMs());
            assertTrue(engine.advance(state, start + 19_999));
            assertEquals(0, state.wolfKills);
            assertTrue(engine.advance(state, start + 20_000));
            assertEquals(1, state.wolfKills);
            assertEquals(20_000, state.lastBattle.periodMs());
            assertEquals(2_000, state.activity.huntRound.periodMs());
            assertTrue(engine.advance(state, start + 22_000));
            assertEquals(2, state.wolfKills);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void splitOfflineAndSingleEventRestartsMatchTheEverydayLoop(boolean fastHunt) throws Exception {
        if (fastHunt) assertTrue(engine.advance(s, HUNT_CHANGE));
        s.stageIndex = 9;
        learn("奔雷诀", "雷光指", "铁布衫", "踏风步", "凝神术");
        rules().give("回血丹", 1000, 0, false);
        save("噬铁兽", "MOVE SKILL BLOCK", "SECRET SKILL DEFENSE");
        engine.execute(s, "activities/start", target("噬铁兽"));
        s.activity.seed = "ab".repeat(32);
        var split = JSON.readValue(JSON.writeValueAsBytes(s), GameState.class);
        var restarted = JSON.readValue(JSON.writeValueAsBytes(s), GameState.class);
        long start = s.settledAtMs;
        long end = start + (fastHunt ? 180_123 : 3_600_123);
        assertTrue(engine.advance(s, end));
        long interval = fastHunt ? 1000 : 10_000;
        for (long t = start + interval; t < end; t += interval) assertTrue(engine.advance(split, t));
        assertTrue(engine.advance(split, end));
        var batch = new GameEngine(CONFIG.releases(), () -> 0, 1, Draw::sample);
        int batches = 0;
        while (!batch.advance(restarted, end)) {
            assertTrue(++batches < 1000);
            restarted = JSON.readValue(JSON.writeValueAsBytes(restarted), GameState.class);
        }
        assertTrue(batches > 10);
        for (var state : List.of(split, restarted)) {
            assertEquals(s.activity.huntRound, state.activity.huntRound);
            assertEquals(s.activity.eventNo, state.activity.eventNo);
            assertEquals(s.lastBattle, state.lastBattle);
            assertEquals(s.supplyCenti, state.supplyCenti);
            assertEquals(s.activity.gains, state.activity.gains);
            assertEquals(s.kills, state.kills);
            assertEquals(s.activity.progress, state.activity.progress);
            assertEquals(s.discoveries, state.discoveries);
            assertEquals(JSON.valueToTree(s.arts), JSON.valueToTree(state.arts));
        }
    }
}
