package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class GameEngineTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Draw NO_EXTRA = (seed, n, key) -> 999_999;
    private ObjectNode config;
    private GameEngine engine;
    private GameState s;
    private Rules rules;

    @BeforeEach void init() {
        config = (ObjectNode) GameConfig.forTests(Path.of("../game-config")).version("test-v2");
        reset(NO_EXTRA);
    }

    void reset(Draw draw) {
        engine = new GameEngine(new TreeMap<>(Map.<Long,JsonNode>of(0L, config)), () -> 0L, 10_000, draw);
        s = engine.newGame(0);
        rules = new Rules(s, config, draw);
    }

    Map<String,Object> command(String action, Object... args) {
        var node = JSON.createObjectNode();
        for (int i=0; i<args.length; i+=2) node.set((String) args[i], JSON.valueToTree(args[i+1]));
        return engine.execute(s, action, node);
    }

    void start(String type, String target) { command("activities/start", "type", type, "targetCode", target); }
    void at(long ms) { assertTrue(engine.advance(s, ms)); }
    Stack give(String name, int quantity) {
        rules.give(name, quantity, 0, false);
        return s.inventory.stream().filter(i -> i.slot == null && i.itemCode.equals(name)).findFirst().orElseThrow();
    }

    private void equip(String name) {
        s.arts.putIfAbsent(name, new Progress());
        command("arts/equip", "targetCode", name);
    }

    @Test void catalogConditionsAndAllThirteenMethods() {
        assertEquals(Set.of("纳气诀","碎石掌"), s.arts.keySet());
        assertEquals(13, engine.methodCatalog(s).size());
        assertThrows(GameRejection.class, () -> start("STUDY", "铁壁诀"));
        assertThrows(GameRejection.class, () -> command("arts/equip","targetCode","铁壁诀"));
        give("魔兽皮", 10);
        s.stageIndex = 1;
        s.wolfKills = 19;
        assertThrows(GameRejection.class, () -> command("arts/learn","targetCode","赤炎诀"));
        assertEquals(10, rules.owned("魔兽皮"));
        s.wolfKills++;
        command("arts/learn","targetCode","赤炎诀");
        assertEquals(0, rules.owned("魔兽皮"));
        assertEquals("纳气诀", s.equippedMethod);
        start("STUDY","赤炎诀");
        at(1_800_000);
        assertEquals(3, s.arts.get("赤炎诀").level);
        assertEquals(1, s.arts.get("纳气诀").level);
        s.stageIndex = 4;
        give("一阶魔核", 10);
        assertThrows(GameRejection.class, () -> command("arts/learn","targetCode","烈焰诀"));
        assertEquals(10, rules.owned("一阶魔核"));
        for (String name : engine.methodCatalog(s).keySet()) {
            var def = config.path("arts").get(name);
            if (!s.arts.containsKey(name)) {
                for (var input : def.path("inputs").properties()) give(input.getKey(), input.getValue().asInt());
                command("arts/learn","targetCode",name);
            }
            s.arts.get(name).level = 10;
            var preview = JSON.valueToTree(engine.methodCatalog(s)).path(name);
            equip(name);
            assertEquals(preview.get("after"), JSON.valueToTree(engine.attributes(s)));
            assertEquals(preview.get("skill"), JSON.valueToTree(engine.skill(s)));
        }
        assertEquals(14, s.arts.size());
        assertEquals("89.1", engine.attributes(s).get("cultivationPerMinute"));
    }

    @Test void prerequisiteAndCraftingMaterialLocks() {
        s.stageIndex = 3;
        give("聚灵草",20);
        assertThrows(GameRejection.class, () -> command("arts/learn","targetCode","聚元诀"));
        assertEquals(20,rules.owned("聚灵草"));
        start("CRAFTING","回气丹");
        at(10_000);
        s.arts.get("纳气诀").level = 3;
        command("arts/learn","targetCode","聚元诀");
        assertEquals(0,rules.owned("聚灵草"));
        assertEquals("CULTIVATION",s.activity.type);
        assertEquals(0,rules.owned("回气丹"));
    }

    @Test void switchDoesNotHealOrResetAndKeepsOldRate() {
        start("CULTIVATION", null);
        at(60_000);
        var id = s.activity.activityId;
        equip("聚元诀");
        assertEquals(id, s.activity.activityId);
        assertEquals(100, s.hp);
        at(120_000);
        assertEquals(new Fraction(684,5), s.cultivation);
        s.hp = 105;
        s.qi = 52;
        equip("奔雷诀");
        assertEquals(100, s.hp);
        assertEquals(50, s.qi);
        start("HUNTING", "灰狼");
        at(122_000);
        assertEquals(43, s.qi);
        assertEquals(127_000, s.skillReadyAtMs);
        assertEquals(10, s.activity.enemyHp);
        equip("纳气诀");
        assertEquals(43, s.qi);
        assertEquals(127_000, s.skillReadyAtMs);
        assertEquals(124_000, s.activity.nextPlayerAtMs);
    }

    @Test void fireFollowAndReflectionCannotDoubleKill() {
        reset((seed,n,key) -> key.equals("critical") ? 0 : 999999);
        equip("烈焰诀");
        start("HUNTING","灰狼");
        at(2_000);
        assertEquals(3, s.activity.enemyHp);
        reset((seed,n,key) -> key.equals("follow") ? 0 : 999999);
        equip("御风诀");
        s.qi = 0;
        start("HUNTING","灰狼");
        at(2_000);
        assertEquals(10, s.activity.enemyHp);
        at(4_000);
        assertEquals(1, s.wolfKills);
        assertEquals(1, rules.owned("魔兽皮"));
        for (long hp : List.of(100L, 1L)) {
            reset(NO_EXTRA);
            equip("玄岩诀");
            s.hpThresholdPct = 0;
            s.hp = hp;
            start("HUNTING","灰狼");
            at(2_000);
            s.activity.enemyHp = 2;
            at(3_000);
            assertEquals(hp == 1 ? 0 : 1, s.wolfKills);
            assertEquals(s.wolfKills, rules.owned("魔兽皮"));
        }
    }

    @Test void healingReductionAndRewardFractions() {
        equip("铁壁诀");
        start("HUNTING","灰狼");
        at(3_000);
        assertEquals(94, s.hp);
        reset(NO_EXTRA);
        equip("枯木回春诀");
        s.stageIndex = 3;
        start("HUNTING","灰狼");
        at(2_000);
        assertEquals(101, s.hp);
        at(4_000);
        assertEquals(101 - 4 + 4, s.hp);
        reset(NO_EXTRA);
        equip("混元诀");
        start("HUNTING","灰狼");
        at(6_000);
        assertEquals(new Fraction(12,5), s.cultivation);
    }

    @Test void everyStyleHasIdenticalOfflineAndSplitResults() throws Exception {
        for (String name : engine.methodCatalog(s).keySet()) {
            reset(Draw::sample);
            equip(name);
            s.stageIndex = 4;
            s.hpThresholdPct = 0;
            start("HUNTING","灰狼");
            var split = JSON.readValue(JSON.writeValueAsBytes(s), GameState.class);
            at(60_000);
            for (int i = 1; i <= 60; i++) assertTrue(engine.advance(split, i * 1000L));
            assertEquals(s.cultivation, split.cultivation, name);
            assertEquals(s.hp, split.hp, name);
            assertEquals(s.qi, split.qi, name);
            assertEquals(s.wolfKills, split.wolfKills, name);
            assertEquals(JSON.valueToTree(s.activity), JSON.valueToTree(split.activity), name);
            assertEquals(s.inventory.stream().map(i -> i.itemCode + i.quantity).toList(),
                    split.inventory.stream().map(i -> i.itemCode + i.quantity).toList(), name);
        }
    }

    @Test void legacyCombatUsesOldCostUntilReleaseAndNeverReplaysKills() {
        var timeline = com.rogerproject.fishminer.gamedata.GameConfig.forTests(Path.of("../game-config")).releases();
        var engine = new GameEngine(timeline, () -> 0L, 10_000, NO_EXTRA);
        long cut = timeline.entrySet().stream().filter(e -> "test-v2".equals(e.getValue().path("version").asText()))
                .findFirst().orElseThrow().getKey();
        var state = engine.newGame(cut - 7_000);
        engine.execute(state, "activities/start", JSON.createObjectNode().put("type","HUNTING").put("targetCode","灰狼"));
        assertTrue(engine.advance(state, cut - 1));
        assertEquals(40, state.qi);
        assertEquals(0, state.wolfKills);
        assertTrue(engine.advance(state, cut + 7_000));
        assertEquals(31, state.qi);
        assertEquals(1, state.wolfKills);
        assertEquals(2, state.activity.kills);

        var old = engine.newGame(cut - 1);
        old.settledAtMs = cut + 60_000;
        old.arts.get("纳气诀").level = 3;
        old.arts.get("纳气诀").xp = new Fraction(1,2);
        assertTrue(engine.advance(old, old.settledAtMs));
        assertEquals("test-v2",old.configVersion);
        assertEquals(new Fraction(1,2),old.arts.get("纳气诀").xp);
        assertEquals(50,old.qi);
        assertEquals(53L, engine.attributes(old).get("maxQi"));
    }

    @Test void cultivationExactAndStops() {
        assertEquals("66", engine.attributes(s).get("cultivationPerMinute"));
        assertEquals(5, s.inventory.size());
        start("CULTIVATION", null);
        for (int i=1; i<=10; i++) at(i * 1000);
        assertEquals(new Fraction(11), s.cultivation);
        at(30*60_000);
        assertEquals(1, s.stageIndex);
        at(70*60_000);
        assertEquals(2, s.stageIndex);
        at(120*60_000);
        assertEquals(new Fraction(3300), s.cultivation);
        at(180*60_000);
        assertEquals(new Fraction(660), s.reserve);
        assertNull(s.activity);
        assertEquals(140*60_000, s.segments.get(0).toMs);
        at(120*60_000);
        assertEquals(180*60_000, s.settledAtMs);
    }

    @Test void buffExpiresWithinSegmentAndManualStopStaysIdle() {
        s.buffUntilMs = 600_000;
        start("CULTIVATION", null);
        at(900_000);
        command("activities/stop", "activityId", s.activity.activityId);
        at(1_000_000);
        assertNull(s.activity);
        assertEquals(new Fraction(1110), s.cultivation);
    }

    @Test void incompleteRoundSwitchAndOldStop() {
        start("GATHERING", "凝血草");
        var old = s.activity.activityId;
        at(29_999);
        assertEquals(0, rules.owned("凝血草"));
        start("GATHERING", "凝血草");
        assertThrows(GameRejection.class, () -> start("CRAFTING","回血丹"));
        assertEquals(old, s.activity.activityId);
        at(30_000);
        at(30_001);
        assertEquals(1, rules.owned("凝血草"));
        start("GATHERING", "聚灵草");
        assertThrows(GameRejection.class, () -> command("activities/stop","activityId",old));
        at(60_001);
        assertEquals(new Fraction(5), s.mastery.get("凝血草").xp);
        assertEquals(new Fraction(5), s.mastery.get("聚灵草").xp);
        assertEquals(new Fraction(20), s.skills.get("采药").xp);
    }

    @Test void offline72HoursAtFixedSpeedAndNoExtra() {
        start("GATHERING", "凝血草");
        ((ObjectNode)config.at("/gathering/凝血草")).put("masteryXp", 0);
        at(72*3600_000L);
        assertEquals(8640, rules.owned("凝血草"));
        at(72*3600_000L);
        assertEquals(8640, rules.owned("凝血草"));
        assertEquals(8640, s.activity.roundNo);
    }

    @Test void masterySpeedAndIndependentExtras() {
        reset((seed,n,k) -> 0);
        start("GATHERING","凝血草");
        var p = s.mastery.get("凝血草");
        p.level = 9;
        p.xp = new Fraction(Progression.requiredXp(false,true,true,9)-5);
        at(630_000);
        assertEquals(22, s.activity.roundNo);
        assertEquals(44, rules.owned("凝血草"));
        assertEquals(22, rules.owned("百年凝血草"));
    }

    @Test void versionBoundariesAndMissingHistory() {
        for (long time : new long[]{30_000,45_000}) {
            var changed = config.deepCopy().put("version","v2");
            ((ObjectNode)changed.at("/gathering/凝血草")).put("periodMs",20_000);
            engine = new GameEngine(new TreeMap<>(Map.of(0L,config,time,changed)), () -> 0, 100, NO_EXTRA);
            s = engine.newGame(0);
            start("GATHERING","凝血草");
            long end = time==30_000 ? 50_000 : 55_000;
            at(end-1);
            assertEquals(1,s.activity.roundNo);
            at(end);
            assertEquals(2,s.activity.roundNo);
            assertEquals(Fraction.ZERO,s.activity.progress);
            assertThrows(GameRejection.class, () -> new GameEngine(config).advance(s,end+10));
            assertEquals(end,s.settledAtMs);
        }
    }

    @Test void uninterruptedEqualsSplitRestartWithRandom() throws Exception {
        start("GATHERING","凝血草");
        var snapshot = JSON.writeValueAsBytes(s);
        engine = new GameEngine(new TreeMap<>(Map.of(0L,config)), () -> 0, 10000, Draw::sample);
        at(43_200_000);
        var baseline = s.activity;
        s = JSON.readValue(snapshot, GameState.class);
        var batched = new GameEngine(new TreeMap<>(Map.of(0L,config)), () -> 0, 101, Draw::sample);
        assertFalse(batched.advance(s,43_200_000));
        assertThrows(GameRejection.class, () -> command("activities/stop","activityId",s.activity.activityId));
        do {
            s = JSON.readValue(JSON.writeValueAsBytes(s),GameState.class);
            assertEquals(43_200_000L,s.catchupTargetAtMs);
        } while (!batched.advance(s,50_000_000));
        assertEquals(43_200_000,s.settledAtMs);
        assertEquals(baseline.roundNo,s.activity.roundNo);
        assertEquals(baseline.progress,s.activity.progress);
        assertEquals(baseline.gains,s.activity.gains);
        assertEquals(baseline.seed,s.activity.seed);
        assertEquals(545819, Draw.sample("00".repeat(32),1,"extra"));
        assertEquals(417260, Draw.sample("00".repeat(32),2,"extra"));
        assertEquals(152888, Draw.sample("00".repeat(32),3,"extra"));
    }

    @Test void offlineCraftSavingAndDefault() {
        for (int saved : new int[]{0,1}) {
            reset((seed,n,k) -> n==saved && k.equals("saving") ? 0 : 999999);
            ((ObjectNode)config.at("/recipes/回血丹")).put("savingPpm", 10000);
            give("凝血草",60);
            start("CRAFTING","回血丹");
            at(25*60_000);
            assertEquals(20+saved,rules.owned("回血丹"));
            assertEquals(0,rules.owned("凝血草"));
            assertEquals("CULTIVATION",s.activity.type);
            assertEquals(new Fraction((5-saved)*66),s.cultivation);
        }
    }

    @Test void savingAndFailureIndependent() {
        ((ObjectNode)config.at("/recipes/回血丹")).put("successPpm",500_000).put("savingPpm",999_999);
        for (boolean save : List.of(false,true)) for (boolean success : List.of(false,true)) {
            reset((seed,n,k) -> (k.equals("saving") ? save : success) ? 499999 : 500000);
            give("凝血草",3);
            start("CRAFTING","回血丹");
            at(60_000);
            assertEquals(save?3:0,rules.owned("凝血草"));
            assertEquals(success?1:0,rules.owned("回血丹"));
            assertEquals(new Fraction(success?10:5),s.skills.get("炼丹").xp);
            assertEquals(new Fraction(5,success?1:2),s.mastery.get("回血丹").xp);
        }
    }

    @Test void oreToSwordAcrossActivities() {
        start("GATHERING","铁矿石");
        at(180_000);
        start("CRAFTING","铁锭");
        at(240_000);
        start("CRAFTING","铁剑");
        at(300_000);
        assertEquals(0,rules.owned("铁矿石"));
        assertEquals(0,rules.owned("铁锭"));
        assertEquals(1,s.inventory.stream().filter(i -> i.itemCode.equals("铁剑")).count());
    }

    @Test void equipPreviewWearDismantleAndStudy() {
        Stack sword = give("铁剑",3);
        command("equipment/preview","action","EQUIP","stackId",sword.stackId);
        assertEquals(3,sword.quantity);
        command("equipment/equip","slot","武器","stackId",sword.stackId);
        command("equipment/dismantle","quantity","2","stackId",sword.stackId);
        assertEquals(2,rules.owned("铁矿石"));
        assertEquals(17,rules.stat("attack"));
        assertThrows(GameRejection.class, () -> command("equipment/dismantle","quantity","1","stackId",sword.stackId));
        start("STUDY","纳气诀");
        at(30*60_000);
        assertEquals(3,s.arts.get("纳气诀").level);
        assertEquals(1,s.arts.get("碎石掌").level);
        at(451*60_000);
        assertEquals(10,s.arts.get("纳气诀").level);
        assertEquals(new Fraction(714,10),s.cultivation);
    }

    @Test void pillOverflowAndCrossStage() {
        var st = give("聚灵丹",3);
        s.cultivation = new Fraction(1979);
        command("inventory/use","stackId",st.stackId,"quantity","1");
        assertEquals(1,s.stageIndex);
        assertEquals(new Fraction(499),s.cultivation);
        s.stageIndex = 2;
        s.cultivation = new Fraction(2550);
        var e = assertThrows(GameRejection.class,()-> command("inventory/use","stackId",st.stackId,"quantity","2"));
        assertEquals("1",e.data.get("maxUsable"));
        assertEquals(2,st.quantity);
    }

    @Test void breakthroughPityReplaysAndStopsAtSecondRealm() {
        give("凝血草",60);
        s.stageIndex=2;
        s.cultivation=new Fraction(3300);
        s.reserve=new Fraction(100);
        var cancelled = command("breakthrough/preview").get("attemptId");
        command("breakthrough/cancel","attemptId",cancelled);
        assertThrows(GameRejection.class,()-> command("breakthrough/confirm","attemptId",cancelled));
        for (int i=0;i<3;i++) {
            s.cultivation=new Fraction(3300);
            var preview = command("breakthrough/preview");
            assertEquals(800_000+100_000*i,preview.get("successPpm"));
            Object id = preview.get("attemptId");
            var result = command("breakthrough/confirm","attemptId",id);
            assertEquals(result,command("breakthrough/confirm","attemptId",id));
            assertEquals(40-20*i,rules.owned("凝血草"));
            if (i==0) assertEquals(new Fraction(3235),s.cultivation);
        }
        assertEquals(3,s.stageIndex);
        assertEquals(0,s.failures);
        start("CULTIVATION",null);
        at(86_400_000);
        assertEquals(5,s.stageIndex);
        assertEquals(new Fraction(5082),s.reserve);
        assertNull(command("breakthrough/preview").get("attemptId"));
    }

    @Test void firstFightMidnightAndPillIsolation() {
        long midnight = 16 * 3600_000;
        at(midnight-6000);
        start("HUNTING","灰狼");
        var item = give("聚灵丹",1);
        at(midnight-6000);
        command("inventory/use","stackId",item.stackId,"quantity","1");
        at(midnight);
        assertEquals(93,s.hp);
        assertEquals(43,s.qi);
        assertEquals(new Fraction(502),s.cultivation);
        assertEquals(new Fraction(2),s.activity.gains.get("修为"));
        assertEquals(1,rules.owned("魔兽皮"));
        assertEquals("1970-01-02",s.segments.get(1).day);
        assertEquals(Fraction.ONE,s.segments.get(1).gains.get("魔兽皮"));
        assertNull(s.segments.get(0).gains.get("魔兽皮"));
    }

    @Test void combatDeathAutoPotionAndMissingPotion() {
        s.hp = 39;
        give("回血丹",1);
        start("HUNTING","灰狼");
        assertEquals(100,s.hp);
        assertEquals(0,rules.owned("回血丹"));
        at(600_000);
        assertEquals("CULTIVATION",s.activity.type);
        assertTrue(s.segments.get(0).stopReason.contains("缺药"));
        s.stopOnMissing = false;
        s.hp = 1;
        start("HUNTING","灰狼");
        at(603_000);
        assertEquals(1,s.hp);
        assertEquals("CULTIVATION",s.activity.type);
        assertEquals("战败",s.segments.get(0).stopReason);
    }

    @Test void legacyToolsKeepProgressAndCannotBeChangedManually() {
        s.skills.get("采药").level = 10;
        ((ObjectNode)config.at("/items/二阶药锄")).put("speedPpm",500_000);
        start("GATHERING","凝血草");
        at(12_000);
        assertEquals(new Fraction(2,5),s.activity.progress);
        var tool = give("二阶药锄",1);
        at(20_000);
        at(24_000);
        assertEquals(1,rules.owned("凝血草"));
        at(44_000);
        assertEquals(2,rules.owned("凝血草"));
        assertEquals(tool, rules.equipped("采药"));
        assertThrows(GameRejection.class, () -> command("equipment/unequip","slot","采药","stackId",tool.stackId));
        assertThrows(GameRejection.class, () -> command("equipment/equip","slot","采药","stackId",tool.stackId));
        assertEquals(1, s.inventory.stream().filter(st -> st.itemCode.endsWith("药锄")).count());
    }

    @Test void toolUpgradeIsSinglePermanentAndIndependentOfSyncFrequency() {
        config = (ObjectNode) GameConfig.forTests(Path.of("../game-config")).version("test-v21");
        Fraction cultivation = null;
        for (boolean split : new boolean[]{false, true}) {
            reset((seed, n, key) -> 0);
            s.skills.get("炼器").level = 10;
            s.mastery.get("二阶丹炉").level = 100;
            give("铁锭", 500);
            assertThrows(GameRejection.class, () -> start("CRAFTING", "二阶丹炉"));
            s.skills.get("炼丹").level = 10;
            var preview = command("activities/preview","type","CRAFTING","targetCode","二阶丹炉");
            assertNull(preview.get("maxRounds"));
            assertEquals(0, preview.get("savingPpm"));
            long duration = (long) preview.get("periodMs");
            start("CRAFTING", "二阶丹炉");
            if (split) {
                at(duration - 1);
                var activity = s.activity;
                start("CRAFTING", "二阶丹炉");
                assertSame(activity, s.activity);
                assertEquals(500, rules.owned("铁锭"));
                at(duration);
                assertEquals("升阶完成", s.segments.getFirst().stopReason);
                assertEquals("CULTIVATION", s.activity.type);
            }
            at(28_800_000);
            assertEquals(495, rules.owned("铁锭"));
            assertEquals("二阶丹炉", rules.equipped("炼丹").itemCode);
            assertEquals(1L, s.discoveries.get("二阶丹炉"));
            assertEquals(new Fraction(10), s.skills.get("炼器").xp);
            assertThrows(GameRejection.class, () -> start("CRAFTING", "二阶丹炉"));
            assertEquals("已达到该品阶", command("activities/preview","type","CRAFTING",
                    "targetCode","二阶丹炉·精铸").get("reason"));
            if (split) assertEquals(cultivation, s.cultivation);
            cultivation = s.cultivation;
        }
    }

    @Test void everyToolRequiresAdjacentTierAndOnlyChargesOnCompletion() {
        config = (ObjectNode) GameConfig.forTests(Path.of("../game-config")).version("test-v21");
        reset(NO_EXTRA);
        s.skills.values().forEach(skill -> skill.level = 40);
        for (String name : List.of("药锄", "矿镐", "丹炉", "加工台", "炼器炉")) {
            assertEquals("请先提升至上一阶", command("activities/preview","type","CRAFTING",
                    "targetCode","三阶" + name).get("reason"));
            for (String rank : List.of("二阶", "三阶", "四阶", "五阶")) {
                String code = rank + name;
                var recipe = config.path("recipes").path(code);
                assertThrows(GameRejection.class, () -> start("CRAFTING", code));
                recipe.path("inputs").fields().forEachRemaining(e -> give(e.getKey(), e.getValue().asInt()));
                long duration = (long)command("activities/preview","type","CRAFTING","targetCode",code).get("periodMs");
                start("CRAFTING", code);
                at(s.settledAtMs + duration - 1);
                command("activities/stop","activityId",s.activity.activityId);
                assertNull(s.activity);
                start("CRAFTING", code);
                at(s.settledAtMs + duration);
                assertEquals(code, rules.equipped(rules.item(code).path("slot").asText()).itemCode);
                assertEquals(new Fraction(5), s.mastery.get(code).xp);
            }
        }
    }

    @Test void maxQualityAndManualLearning() {
        reset((seed,n,k) -> 0);
        s.skills.get("炼器").level=20;
        s.mastery.get("铁剑").level=100;
        var p = command("activities/preview","type","CRAFTING","targetCode","铁剑");
        assertEquals(Map.of("普通",0,"优良",780_000,"稀有",200_000,"史诗",18_000,"传说",2_000),p.get("qualityPpm"));
        give("铁锭",2);
        start("CRAFTING","铁剑");
        at(60_000);
        var sword = s.inventory.stream().filter(i -> i.itemCode.equals("铁剑")).findFirst().orElseThrow();
        assertEquals("优良",sword.quality);
        assertEquals(6,sword.value);
        ((ObjectNode)config.at("/recipes/回血丹")).put("scroll",true);
        ((ObjectNode)config.get("items")).putObject("测试卷轴").put("recipe","回血丹");
        var scroll = give("测试卷轴",2);
        give("凝血草",3);
        assertThrows(GameRejection.class, () -> start("CRAFTING","回血丹"));
        command("inventory/use","stackId",scroll.stackId,"quantity","1");
        assertThrows(GameRejection.class, () -> command("inventory/use","stackId",scroll.stackId,"quantity","1"));
        assertEquals(1,scroll.quantity);
        start("CRAFTING","回血丹");
    }

    @Test void defaultDisabledNoRerollAndFirstAttemptWithAid() {
        command("activities/default","defaultActivity",null);
        give("凝血草",3);
        start("CRAFTING","回血丹");
        at(25*60_000);
        assertNull(s.activity);
        assertEquals(Fraction.ZERO,s.cultivation);
        assertNull(command("breakthrough/preview").get("attemptId"));
        give("凝血草",20);
        give("聚气散",1);
        start("CULTIVATION",null);
        at(155*60_000);
        Object old = command("breakthrough/preview").get("attemptId");
        assertEquals(old,command("breakthrough/preview").get("attemptId"));
        Object id = command("breakthrough/preview","pillCode","聚气散").get("attemptId");
        assertNotEquals(old,id);
        assertThrows(GameRejection.class,()->command("breakthrough/confirm","attemptId",old));
        assertEquals(true,command("breakthrough/confirm","attemptId",id).get("success"));
        assertEquals(0,rules.owned("聚气散"));
        assertEquals(0,rules.owned("凝血草"));
        at(165*60_000);
        assertEquals(new Fraction(1056),s.cultivation);
    }

    @Test void battleSplitVersusOfflineAndStageGain() throws Exception {
        s.cultivation=new Fraction(1979);
        give("回血丹",6);
        start("HUNTING","灰狼");
        byte[] data = JSON.writeValueAsBytes(s);
        at(60_000);
        assertEquals(1,s.stageIndex);
        var expected = JSON.valueToTree(s);
        s = JSON.readValue(data,GameState.class);
        for (int i=1; i<=60; i++) at(i*1000L);
        assertEquals(expected.path("activity"),JSON.valueToTree(s).path("activity"));
        assertEquals(expected.path("hp").asLong(),s.hp);
        assertEquals(expected.path("qi").asLong(),s.qi);
        assertEquals(expected.path("cultivation"),JSON.valueToTree(s.cultivation));
    }

    @Test void oldSaveProgressDoesNotRegrantOrAlterTools() {
        s.skills.clear();
        s.mastery.clear();
        s.inventory.clear();
        s.skills.put("挖矿",new Progress());
        s.skills.get("挖矿").level=10;
        s.skills.get("挖矿").xp=new Fraction(13,2);
        command("activities/preview","type","GATHERING","targetCode","凝血草");
        assertEquals(1,s.skills.size());
        at(1000);
        assertEquals(5,s.skills.size());
        assertEquals(10,s.skills.get("挖矿").level);
        assertEquals(new Fraction(13,2),s.skills.get("挖矿").xp);
        assertEquals(1,s.mastery.get("凝血草").level);
        assertTrue(s.inventory.isEmpty());
    }
}
