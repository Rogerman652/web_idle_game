package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class PlateauTest {
    static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v8".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    static final ObjectMapper JSON = new ObjectMapper();
    final Draw draw = (seed, number, key) -> number == 1 ? 59999 : 60000;
    final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0, 10000, draw);
    final GameState s = engine.newGame(CUT);
    final Rules r = new Rules(s, CONFIG.version("test-v8"), draw);

    ObjectNode target(String name) {
        return JSON.createObjectNode().put("targetCode", name).put("type", s.arts.containsKey(name) ? "STUDY" : "HUNTING");
    }

    void start(String name) {
        engine.execute(s, "activities/start", target(name));
    }

    void use(int count) {
        engine.execute(s, "inventory/use", JSON.createObjectNode()
                .put("stackId", r.stack("悟道果","").stackId.toString()).put("quantity", Integer.toString(count)));
    }

    void gear(int quality) {
        s.stageIndex = 8;
        for (String name : new String[]{"铁剑","铁甲","狼牙坠"}) {
            var st = r.createStack(name, quality);
            st.quantity = 1;
            st.slot = r.item(name).path("slot").asText();
            s.inventory.add(st);
        }
    }

    @Test void lockedTargetsNeverReplaceTheRunningActivity() {
        s.stageIndex = 5;
        r.give("回血丹", 10, 0, false);
        start("灰狼");
        engine.advance(s, CUT + 3000);
        var previous = JSON.valueToTree(s.activity);
        for (String name : new String[]{"通灵猿","噬铁兽"}) {
            assertEquals(false, engine.execute(s, "activities/preview", target(name)).get("available"));
            assertThrows(GameRejection.class, () -> start(name));
            var request = JSON.createObjectNode().set("defaultActivity", target(name));
            assertThrows(GameRejection.class, () -> engine.execute(s, "activities/default", request));
        }
        assertEquals(previous, JSON.valueToTree(s.activity));
        s.stageIndex = 6;
        start("通灵猿");
        start("噬铁兽");
        assertEquals(0, s.wolfKills);
        assertEquals(Fraction.ZERO, s.arts.get("碎石掌").xp);
        assertEquals(10, r.owned("回血丹"));
    }

    @Test void lockedPracticeBoundaryAndIndependentDrops() {
        gear(0);
        var hunt = new Hunting(r);
        assertEquals(7273, hunt.plan("灰狼").periodMs());
        assertEquals(100, hunt.plan("灰狼").costCenti());
        assertEquals(45000, hunt.plan("噬铁兽").periodMs());
        assertEquals(855, hunt.plan("噬铁兽").costCenti());
        r.give("回血丹", 2, 0, false);
        s.arts.put("奔雷诀", new GameState.Progress());
        start("通灵猿");
        engine.advance(s, CUT + 18000);
        engine.execute(s, "arts/equip", target("奔雷诀"));
        engine.advance(s, CUT + 36000);
        assertEquals(new Fraction(9,100), s.arts.get("纳气诀").xp);
        assertEquals(new Fraction(6,100), s.arts.get("碎石掌").xp);
        assertEquals(Fraction.ZERO, s.arts.get("奔雷诀").xp);
        assertEquals("奔雷诀", s.activity.huntRound.methodCode());
        assertEquals(60000, s.activity.huntRound.drops().get("一阶魔核"));
        engine.advance(s, s.settledAtMs + s.activity.huntRound.periodMs());
        assertEquals(1, r.owned("悟道果"));
        assertEquals(2, r.owned("聚灵草"));
        assertEquals(0, s.wolfKills);
        s.arts.put("御风诀", new GameState.Progress());
        engine.execute(s, "arts/equip", target("御风诀"));
        start("噬铁兽");
        long hides = r.owned("魔兽皮");
        engine.advance(s, s.settledAtMs + s.activity.huntRound.periodMs());
        assertEquals(hides + 1, r.owned("魔兽皮"));
    }

    @Test void eightHoursSplitAcrossMidnightAndRestart() {
        gear(0);
        r.give("回血丹", 28, 0, false);
        start("通灵猿");
        var part = JSON.convertValue(s, GameState.class);
        assertTrue(engine.advance(s, CUT + 28800000));
        assertEquals(831, s.activity.roundNo);
        assertEquals(new Fraction(2295), s.activity.progress.mul(s.activity.huntRound.periodMs()));
        assertEquals(3277, s.supplyCenti);
        assertEquals(new Fraction(719942625,10000000), s.activity.gains.get("实战经验-纳气诀"));
        assertEquals(new Fraction(47996175,1000000), s.activity.gains.get("实战经验-碎石掌"));
        var batched = new GameEngine(CONFIG.releases(), () -> 0, 71, draw);
        for (long ms : new long[]{12345, 3456789, 25200000, 28800000}) {
            while (!batched.advance(part, CUT + ms)) part = JSON.convertValue(part, GameState.class);
        }
        assertEquals(JSON.valueToTree(s.activity), JSON.valueToTree(part.activity));
        assertEquals(JSON.valueToTree(s.arts), JSON.valueToTree(part.arts));
        assertEquals(s.supplyCenti, part.supplyCenti);
        assertEquals(s.cultivation, part.cultivation);
        var other = new Rules(part, r.c, draw);
        for (var item : s.inventory) if (item.slot == null) assertEquals(item.quantity, other.owned(item.itemCode));
    }

    @Test void cappedExperienceAndLastRoundAreKept() {
        gear(0);
        s.cultivation = r.required();
        var p = s.arts.get("纳气诀");
        p.level = 9;
        p.xp = new Fraction(13999,100);
        s.supplyCenti = 333;
        start("通灵猿");
        engine.advance(s, CUT + 36000);
        assertEquals(10, p.level);
        assertEquals(10000L, engine.insights(s).get("cultivation"));
        assertEquals(new Fraction(1,100), s.segments.getFirst().gains.get("实战经验-纳气诀"));
        assertEquals(new Fraction(6,100), s.arts.get("碎石掌").xp);
        assertEquals(1, r.owned("悟道果"));
        assertEquals("CULTIVATION", s.activity.type);
    }

    @Test void fruitPausesAndResumesForAnotherTarget() {
        r.give("悟道果", 1, 0, false);
        assertThrows(GameRejection.class, () -> use(2));
        assertEquals(Fraction.ZERO, s.studyBoostMs);
        use(1);
        start("纳气诀");
        engine.advance(s, CUT + 300000);
        r.give("回血丹", 30, 0, false);
        start("灰狼");
        engine.advance(s, CUT + 7500000);
        assertEquals(new Fraction(600000), s.studyBoostMs);
        var restart = JSON.convertValue(s, GameState.class);
        engine.execute(restart, "activities/start", target("碎石掌"));
        engine.advance(restart, CUT + 8400000);
        assertEquals(Fraction.ZERO, restart.studyBoostMs);
        assertEquals(new Fraction(20), restart.activity.gains.get("碎石掌经验"));
    }

    @Test void masteryStopsTheClockExactly() {
        r.give("悟道果", 26, 0, false);
        use(26);
        start("碎石掌");
        engine.advance(s, CUT + 380 * 60000);
        assertEquals(10, s.arts.get("碎石掌").level);
        assertEquals(new Fraction(600000), s.studyBoostMs);
        assertEquals("CULTIVATION", s.activity.type);
        start("纳气诀");
        engine.advance(s, CUT + 390 * 60000);
        assertEquals(Fraction.ZERO, s.studyBoostMs);
        assertEquals(new Fraction(5), s.arts.get("纳气诀").xp);
    }

    @Test void roundOpeningAtReleaseLocksNewRecipients() {
        var old = engine.newGame(CUT - 20000);
        old.supplyCenti = 2000;
        engine.execute(old, "activities/start", target("灰狼"));
        engine.advance(old, CUT);
        assertEquals(1, old.wolfKills);
        assertEquals(Fraction.ZERO, old.arts.get("纳气诀").xp);
        assertEquals("纳气诀", old.activity.huntRound.methodCode());
        engine.advance(old, CUT + 20000);
        assertEquals(new Fraction(1,20), old.arts.get("纳气诀").xp);
    }

    @Test void seededHistoryAndNextDrawMatchAfterPartialBatches() {
        long start = CUT - 12000, end = CUT + 7 * 3600000 + 123456;
        var normal = new GameEngine(CONFIG.releases(), () -> 0, 10000, Draw::sample);
        var batched = new GameEngine(CONFIG.releases(), () -> 0, 97, Draw::sample);
        var old = normal.newGame(start);
        old.arts.get("纳气诀").level = 8;
        old.arts.get("纳气诀").xp = new Fraction(40);
        new Rules(old, CONFIG.version("test-v7"), Draw::sample).give("回血丹", 200, 0, false);
        normal.execute(old, "activities/start", target("灰狼"));
        old.activity.seed = "20261218".repeat(8);
        var part = JSON.convertValue(old, GameState.class);
        assertTrue(normal.advance(old, end));
        var totals = new java.util.TreeMap<String,Fraction>();
        var byDay = new java.util.TreeMap<String,Fraction>();
        for (var segment : old.segments) {
            segment.gains.forEach((key, value) -> totals.merge(segment.day + key, value, Fraction::add));
        }
        for (long time : new long[]{CUT - 1, CUT, CUT + 11111, CUT + 4681234, end}) {
            boolean done;
            do {
                done = batched.advance(part, time);
                for (var segment : part.segments) {
                    segment.gains.forEach((key, value) -> byDay.merge(segment.day + key, value, Fraction::add));
                }
                part = JSON.convertValue(part, GameState.class);
            } while (!done);
        }
        assertEquals(totals, byDay);
        assertEquals(JSON.valueToTree(old.activity), JSON.valueToTree(part.activity));
        assertEquals(JSON.valueToTree(old.arts), JSON.valueToTree(part.arts));
        assertEquals(old.supplyCenti, part.supplyCenti);
        assertEquals(old.cultivation, part.cultivation);
        assertEquals(old.studyBoostMs, part.studyBoostMs);
        assertEquals(normal.insights(old), batched.insights(part));
        assertEquals(Draw.sample(old.activity.seed, old.activity.eventNo + 1, "drop:一阶魔核"),
                Draw.sample(part.activity.seed, part.activity.eventNo + 1, "drop:一阶魔核"));
        var inventory = new java.util.TreeMap<String,Long>();
        for (var item : old.inventory) inventory.put(item.itemCode + item.variantKey, item.quantity);
        for (var item : part.inventory) assertEquals(item.quantity, inventory.remove(item.itemCode + item.variantKey));
        assertTrue(inventory.isEmpty());
    }

    @Test void partialMillisecondOfFruitAndStudyArePreserved() {
        var p = s.arts.get("纳气诀");
        p.level = 9;
        p.xp = new Fraction(140).sub(new Fraction(1,80000));
        s.studyBoostMs = new Fraction(1);
        s.defaultActivity = new GameState.Target("STUDY", "碎石掌");
        start("纳气诀");
        engine.advance(s, CUT + 1);
        assertEquals(10, p.level);
        assertEquals(Fraction.ZERO, s.studyBoostMs);
        assertEquals(new Fraction(1,80000), s.arts.get("碎石掌").xp);
        engine.advance(s, CUT + 2);
        assertEquals(new Fraction(1,80000).add(new Fraction(1,60000)), s.arts.get("碎石掌").xp);
    }

    @Test void boostExpiresAtLevelAndDayBoundaryWithoutInfluencingHunting() {
        long midnight = CUT + 7 * 3600000;
        engine.advance(s, midnight - 900000);
        r.give("悟道果", 1, 0, false);
        s.arts.get("纳气诀").xp = new Fraction(15,2);
        use(1);
        start("纳气诀");
        var part = JSON.convertValue(s, GameState.class);
        engine.advance(s, midnight + 300000);
        engine.advance(part, midnight - 1);
        engine.advance(part, midnight);
        assertEquals(Fraction.ZERO, part.studyBoostMs);
        assertEquals(Fraction.ZERO, part.arts.get("纳气诀").xp);
        engine.advance(part, midnight + 300000);
        assertEquals(new Fraction(5), s.arts.get("纳气诀").xp);
        assertEquals(JSON.valueToTree(s.arts), JSON.valueToTree(part.arts));
        assertEquals(new Fraction(55,2), s.activity.gains.get("纳气诀经验"));
        assertEquals(s.activity.gains, part.activity.gains);
    }

    @Test void nextRoundImmediatelyUsesSkillAndPermanentInsight() {
        gear(0);
        var p = new GameState.Progress();
        p.level = 9;
        p.xp = new Fraction(13999,100);
        s.arts.put("轻风诀", p);
        s.equippedMethod = "轻风诀";
        s.arts.get("碎石掌").xp = new Fraction(999,100);
        s.supplyCenti = 5000;
        start("通灵猿");
        var locked = s.activity.huntRound;
        engine.advance(s, CUT + locked.periodMs() - 1);
        engine.execute(s, "arts/equip", target("纳气诀"));
        assertEquals(locked, s.activity.huntRound);
        engine.advance(s, CUT + locked.periodMs());
        assertEquals(10000L, engine.insights(s).get("speedPpm"));
        assertEquals(2, s.arts.get("碎石掌").level);
        assertEquals(34494, s.activity.huntRound.periodMs());
        assertEquals("纳气诀", s.activity.huntRound.methodCode());
    }

    @Test void versionedSlotUpgradeCostsAndStalePreview() {
        gear(4);
        var weapon = r.equipped("武器");
        r.give("炼器精华", 680, 0, false);
        var input = JSON.createObjectNode().put("slot","武器").put("quality","传说")
                .put("action","ENHANCE").put("stackId", weapon.stackId.toString());
        int[] costs = {5,15,60,150,450}, levels = {1,3,5,7,10};
        long remaining = 680;
        for (int i = 0; i < costs.length; i++) {
            input.put("level",i);
            var preview = JSON.valueToTree(engine.execute(s, "equipment/preview", input));
            assertEquals(costs[i], preview.at("/material/required").asInt());
            assertEquals(levels[i], preview.path("requiredLevel").asInt());
            if (i > 0) assertThrows(GameRejection.class, () -> engine.execute(s, "equipment/enhance", input));
            s.skills.get("炼器").level = levels[i];
            engine.execute(s, "equipment/enhance", input);
            assertThrows(GameRejection.class, () -> engine.execute(s, "equipment/enhance", input));
            remaining -= costs[i];
            assertEquals(remaining, r.owned("炼器精华"));
            assertEquals(preview.path("nextValue").asLong(), r.contribution(weapon, i + 1));
        }
        input.put("level", 5);
        assertThrows(GameRejection.class, () -> engine.execute(s, "equipment/enhance", input));
        engine.execute(s, "equipment/unequip", input);
        assertEquals(28, r.stat("attack"));
        engine.execute(s, "equipment/equip", input);
        assertEquals(49, r.stat("attack"));
        assertEquals(12, weapon.value);
        assertEquals(5, r.contribution(r.createStack("铁剑", 0), 1));
    }

    @Test void lateUpgradeScalesOnlyUnfinishedLevelsAndRevaluesGear() {
        var old = engine.newGame(CUT - 1);
        var legacy = new Rules(old, CONFIG.version("test-v7"), draw);
        old.settledAtMs = CUT + 123;
        old.arts.get("纳气诀").level = 10;
        var skill = old.arts.get("碎石掌");
        skill.level = 9;
        skill.xp = new Fraction(1,3);
        var sword = legacy.createStack("铁剑", 4);
        sword.slot = "武器";
        sword.quantity = 1;
        old.inventory.add(sword);
        old.slotEnhancements.put("武器", 5);
        assertEquals(30, legacy.stat("attack"));
        assertEquals(450, Progression.totalArtXp(legacy.c));
        for (int i = 0; i < 2; i++) {
            assertTrue(engine.advance(old, CUT + 123));
            assertEquals(new Fraction(14,27), skill.xp);
            assertEquals(10, old.arts.get("纳气诀").level);
            assertEquals(33L, engine.attributes(old).get("attack"));
            assertEquals(Fraction.ZERO, old.studyBoostMs);
        }
    }

    @Test void oldRoundAndProgressAreConvertedOnce() {
        var old = engine.newGame(CUT - 10000);
        var p = old.arts.get("纳气诀");
        p.level = 8;
        p.xp = new Fraction(40);
        old.supplyCenti = 2000;
        old.slotEnhancements.put("武器", 5);
        engine.execute(old, "activities/start", target("灰狼"));
        var round = old.activity.huntRound;
        engine.advance(old, CUT);
        assertEquals(round, old.activity.huntRound);
        assertNull(round.methodCode());
        assertEquals(new Fraction(60), p.xp);
        engine.advance(old, CUT + 10000);
        assertEquals(new Fraction(60), p.xp);
        assertEquals("纳气诀", old.activity.huntRound.methodCode());
        assertEquals(5, old.slotEnhancements.get("武器"));
        assertEquals(1, old.wolfKills);
    }

    @ParameterizedTest
    @CsvSource({"0,12,7,50", "1,13,7,55", "2,14,8,60", "3,15,9,65", "4,18,10,75", "5,21,12,87"})
    void legendarySlotValues(int level, int attack, int defense, int hp) {
        gear(4);
        s.slotEnhancements.replaceAll((slot, old) -> level);
        assertEquals(28 + attack, r.stat("attack"));
        assertEquals(13 + defense, r.stat("defense"));
        assertEquals(180 + hp, r.stat("maxHp"));
    }
}
