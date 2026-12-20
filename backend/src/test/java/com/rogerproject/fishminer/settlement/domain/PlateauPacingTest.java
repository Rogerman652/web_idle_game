package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 本地离线实验。由玩家指令驱动同一套 Java 结算，默认每路线一个冒烟样本。 */
class PlateauPacingTest {
    static final long HOUR = 3_600_000;
    static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    static final long START = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v8".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    static final GameEngine ENGINE = new GameEngine(CONFIG.releases().headMap(START, true), () -> 0, 10_000, Draw::sample);
    static final List<String> SLOTS = List.of("武器", "护甲", "饰品");
    enum Route { IRON, MINE, WOLF, NO_FRUIT, LEGENDARY, FAST }

    static class Run {
        final Route route;
        final GameState s = ENGINE.newGame(START);
        final Rules r = new Rules(s, CONFIG.version("test-v8"), Draw::sample);
        final Map<String,Double> metrics = new LinkedHashMap<>();
        final int sample;
        int command;
        long pills;
        long activeMs;

        Run(Route route, int sample) {
            this.sample = sample;
            this.route = route;
            s.defaultActivity = null;
            s.stageIndex = 6;
            for (String name : List.of("铁剑", "铁甲", "狼牙坠")) {
                var item = r.createStack(name, route == Route.LEGENDARY ? 4 : 0);
                item.slot = r.item(name).path("slot").asText();
                item.quantity = 1;
                s.inventory.add(item);
                if (route == Route.LEGENDARY) s.slotEnhancements.put(item.slot, 3);
            }
        }

        double hours() { return (s.settledAtMs - START) / (double) HOUR; }
        ObjectNode args() { return JsonNodeFactory.instance.objectNode(); }

        void begin(String type, String code) {
            ENGINE.execute(s, "activities/start", args().put("type", type).put("targetCode", code));
            s.activity.seed = HexFormat.of().formatHex(Draw.hash("20261218", "" + sample, "" + ++command));
        }

        void stop() {
            if (s.activity != null) ENGINE.execute(s, "activities/stop", args().put("activityId", s.activity.activityId.toString()));
        }

        void advance(long end) {
            assertNotNull(s.activity);
            activeMs += end - s.settledAtMs;
            while (!ENGINE.advance(s, end)) {
                assertTrue(hours() < 365 * 24);
            }
        }

        void next() {
            assertNotNull(s.activity);
            var rules = new Rules(s, r.c, Draw::sample);
            advance(rules.nextTime(s.settledAtMs + 72 * HOUR));
        }

        // 仅按缺口补料。每次主动切换的时间由实际活动完成时刻决定。
        void ensure(String code, long amount) {
            if (r.owned(code) >= amount) return;
            if (code.equals("魔兽皮") || code.equals("一阶魔核")) {
                while (r.owned(code) < amount) hunt("灰狼", HOUR);
                return;
            }
            var recipe = r.c.path("recipes").path(code);
            boolean gather = recipe.isMissingNode();
            for (var input : recipe.path("inputs").properties()) {
                ensure(input.getKey(), input.getValue().asLong() * (amount - r.owned(code)));
            }
            begin(gather ? "GATHERING" : "CRAFTING", code);
            while (r.owned(code) < amount) next();
            stop();
        }

        void hunt(String name, long duration) {
            // 先按当前搭配准备整批消耗。提速导致提前缺药时，按实际结束点补给。
            long end = duration;
            while (end > 0) {
                var plan = new Hunting(new Rules(s, r.c, Draw::sample)).plan(name);
                long rounds = Math.max(1, end / plan.periodMs());
                ensure("回血丹", (rounds * plan.costCenti() - s.supplyCenti + 9999) / 10000);
                long before = r.owned("回血丹");
                begin("HUNTING", name);
                long until = s.settledAtMs + end;
                while (s.activity != null && s.settledAtMs < until) {
                    var round = s.activity.huntRound;
                    advance(Math.min(until, s.settledAtMs + round.periodMs()));
                    // 长批次内可能先圆满，保留首次达标轮次，避免记到批末。
                    recordMastery(round.methodCode());
                    recordMastery(round.skillCode());
                }
                end = until - s.settledAtMs;
                pills += before - r.owned("回血丹");
                stop();
            }
        }

        void learn(String name) {
            for (var input : r.c.path("arts").path(name).path("inputs").properties()) {
                ensure(input.getKey(), input.getValue().asLong());
            }
            ENGINE.execute(s, "arts/learn", args().put("targetCode", name));
        }

        void recordMastery(String name) {
            if (s.arts.get(name).level == 10) metrics.putIfAbsent(name, hours());
        }

        void study(String name) {
            if (s.arts.get(name).level < 10) {
                begin("STUDY", name);
                while (s.activity != null) next();
            }
            recordMastery(name);
        }

        void forge(long n) {
            if (n <= 0) return;
            ensure("铁锭", 2 * n);
            begin("CRAFTING", "铁剑");
            for (int i = 0; i < n; i++) next();
            stop();
        }

        boolean upgrade() {
            for (var item : List.copyOf(s.inventory)) {
                if (item.slot != null || item.quality == null) continue;
                ENGINE.execute(s, "equipment/dismantle", args().put("stackId", item.stackId.toString())
                        .put("quantity", Long.toString(item.quantity)));
            }
            for (var slot : SLOTS) {
                var gear = r.equipped(slot);
                while (!gear.quality.equals("传说") || r.enhancement(gear) < 5) {
                    String action = gear.quality.equals("传说") ? "ENHANCE" : "PROMOTE";
                    var input = args().put("stackId", gear.stackId.toString()).put("action", action)
                            .put("slot", slot).put("quality", gear.quality).put("level", r.enhancement(gear));
                    if (!Boolean.TRUE.equals(ENGINE.execute(s, "equipment/preview", input).get("available"))) return false;
                    ENGINE.execute(s, "equipment/" + action.toLowerCase(Locale.ROOT), input);
                    gear = r.equipped(slot);
                    metrics.put(slot + gear.quality + r.enhancement(gear), hours());
                }
            }
            return true;
        }

        Map<String,Double> run() {
            begin("CULTIVATION", null);
            while (s.activity != null) next();
            metrics.put("reserve", hours());
            if (route != Route.NO_FRUIT) hunt("通灵猿", 16 * HOUR);
            hunt("灰狼", HOUR);
            if (r.owned("悟道果") > 0) {
                ENGINE.execute(s, "inventory/use", args().put("stackId", r.stack("悟道果", "").stackId.toString())
                        .put("quantity", Long.toString(r.owned("悟道果"))));
            }
            study("纳气诀");
            learn("赤炎诀");
            study("赤炎诀");
            learn("烈焰诀");
            if (route == Route.FAST) study("烈焰诀");
            ENGINE.execute(s, "arts/equip", args().put("targetCode", "烈焰诀"));
            study("碎石掌");
            if (route == Route.WOLF) forge(66);
            while (!upgrade()) {
                assertTrue(hours() < 365 * 24);
                if (route == Route.MINE) forge(50);
                else if (route == Route.WOLF) hunt("灰狼", 8 * HOUR);
                else {
                    hunt("噬铁兽", 8 * HOUR);
                    forge((r.owned("铁锭") + r.owned("铁矿石") / 3) / 2);
                }
            }
            if (route != Route.FAST) study("烈焰诀");
            for (var name : List.of("铁壁诀","玄岩诀","青木诀","枯木回春诀","轻风诀","御风诀","引雷诀","奔雷诀","聚元诀","混元诀")) {
                learn(name);
                study(name);
            }
            assertEquals(14, s.arts.size());
            assertTrue(s.arts.values().stream().allMatch(p -> p.level == 10));
            metrics.put("idle", hours() - activeMs / (double) HOUR);
            metrics.put("pills", (double) pills);
            metrics.put("hours", hours());
            return metrics;
        }
    }

    @Test void compareRoutes() throws Exception {
        int samples = Integer.getInteger("plateau.samples", 1);
        String filter = System.getProperty("plateau.route");
        Route[] routes = filter == null ? Route.values() : new Route[]{Route.valueOf(filter)};
        for (var route : routes) {
            Map<String,List<Double>> rows = new LinkedHashMap<>();
            // 每个样本有独立角色、种子和指令序号。按样本编号汇总，调度顺序不改变结果。
            try (var pool = Executors.newFixedThreadPool(Math.min(samples, 6))) {
                List<Future<Map<String,Double>>> results = new ArrayList<>();
                for (int i = 1; i <= samples; i++) {
                    int id = i;
                    results.add(pool.submit(() -> new Run(route, id).run()));
                }
                for (var result : results) {
                    result.get().forEach((key, value) -> rows.computeIfAbsent(key, k -> new ArrayList<>()).add(value));
                }
            }
            for (var row : rows.entrySet()) {
                var values = row.getValue();
                values.sort(Double::compareTo);
                System.out.printf(Locale.ROOT, "P01 %s %s", route, row.getKey());
                for (double q : new double[]{0.1, 0.5, 0.9}) {
                    System.out.printf(Locale.ROOT, " %.3f", values.get((int) Math.ceil(samples * q) - 1));
                }
                System.out.println();
            }
        }
    }
}
