package com.rogerproject.fishminer.gamedata;

import com.fasterxml.jackson.databind.JsonNode;
import com.rogerproject.fishminer.settlement.domain.BattleTactics;
import com.rogerproject.fishminer.settlement.domain.GameRejection;
import java.util.List;
import java.util.Set;

/** 每个可战目标和每个斗技均须有规则，避免因为漏配而静默退回纯周期计算。 */
final class DuelConfigValidator {
    private DuelConfigValidator() {}

    static void check(JsonNode root) {
        var rules = root.path("duel");
        check(rules.isObject(), "duel");
        if ("test-v26".equals(root.path("version").asText())) numbers(rules, 1000, 1000, "huntTurnMs");
        else check(!rules.has("huntTurnMs"), "历史轮长");
        numbers(rules, 1, 100, "timeWeight", "maxPeriodFactor", "baseWeight", "methodWeight",
                "attackWeight", "earthBreak");
        numbers(rules, 1, 12, "maxTurns", "draw", "capacity");
        numbers(rules, 1, 1000, "extraDrawQi");
        numbers(rules, 1, 1_000_000, "affinityPpm", "chainPpm", "focusPpm", "blockPpm",
                "bonusShieldPpm", "firePpm", "woodPpm", "drainPpm");
        var elements = rules.path("elements");
        check(elements.isArray() && elements.size() == 5 && rules.path("capacity").asInt() > rules.path("draw").asInt(), "气池");
        var unique = new java.util.HashSet<String>();
        elements.forEach(e -> unique.add(e.textValue()));
        check(unique.equals(Set.of("风", "火", "土", "木", "雷")), "五气顺序");

        var styles = rules.path("styles");
        check(styles.size() == 7 && styles.path("疾风").path("initiative").isBoolean(), "流派");
        numbers(styles.path("基础"), 1, 6, "capacity");
        numbers(styles.path("烈焰"), 1, 1_000_000, "burnPpm");
        numbers(styles.path("磐石"), 1, 1_000_000, "shieldPpm");
        numbers(styles.path("长生"), 1, 1_000_000, "healPpm");
        numbers(styles.path("疾风"), 1, 6, "moveRefund");
        numbers(styles.path("雷霆"), 1, 1_000_000, "secondPpm");
        numbers(styles.path("归元"), 1, 6, "extraDraw");
        var commands = rules.path("commands");
        check(commands.size() == 6, "指令");
        for (String code : List.of("SKILL", "DEFENSE", "MOVE", "SECRET", "BLOCK", "FOCUS")) {
            var command = commands.path(code);
            check(!command.path("name").asText("").isBlank(), code);
            numbers(command, 1, code.equals("SKILL") ? 2 : 1, "limit", "cost");
        }
        var templates = rules.path("templates");
        check(templates.isObject() && templates.has("稳进"), "战术");
        for (var entry : templates.properties()) {
            try {
                check(!BattleTactics.parse(rules, entry.getValue()).isEmpty(), "空战术");
            } catch (GameRejection e) {
                throw new IllegalStateException("战术格式错误 " + entry.getKey(), e);
            }
        }
        checkMoves(root, rules);
        var intents = rules.path("intents");
        check(intents.size() == 8, "意图");
        numbers(intents, 1, 3_000_000, "攻击", "扑击", "抢攻", "岩甲", "噬血", "封气", "重击");
        numbers(intents, 0, 0, "蓄力");
        var opponents = rules.path("opponents");
        check(opponents.size() == root.path("monsters").size() + root.path("secrets").size(), "对手数");
        for (String group : List.of("monsters", "secrets")) {
            for (var entry : root.path(group).properties()) {
                var opponent = opponents.path(entry.getKey());
                numbers(opponent, 1, 1_000_000, "hp");
                numbers(opponent, 0, 10_000, "armor");
                numbers(opponent, 1, rules.path("maxTurns").asInt(), "par");
                var pattern = opponent.path("pattern");
                check(pattern.isArray() && !pattern.isEmpty() && pattern.size() <= rules.path("maxTurns").asInt(), entry.getKey());
                for (var intent : pattern) check(intent.isTextual() && intents.has(intent.asText()), "未知意图 " + intent);
            }
        }
    }

    private static void checkMoves(JsonNode root, JsonNode rules) {
        var moves = rules.path("moves");
        check(moves.size() == 40, "斗技数量");
        for (var entry : root.path("arts").properties()) {
            var art = entry.getValue();
            String name = entry.getKey();
            if (!art.has("slot")) {
                check(rules.path("styles").has(art.path("style").asText()), name);
                continue;
            }
            var move = moves.path(name);
            check(Set.of("风", "火", "土", "木", "雷").contains(move.path("element").asText()), name);
            switch (art.path("slot").asText()) {
                case "SKILL" -> check(move.size() == 1, name);
                case "MOVE" -> numbers(move, 1, 1_000_000, "boostPpm");
                case "DEFENSE" -> numbers(move, 1, 2_000_000, "shieldPpm");
                case "SECRET" -> {
                    int effects = 0;
                    for (String key : List.of("boostPpm", "healPpm", "break", "nextQi")) {
                        if (!move.has(key)) continue;
                        numbers(move, 1, key.endsWith("Ppm") ? 1_000_000 : 20, key);
                        effects++;
                    }
                    if (move.has("bloodPpm")) numbers(move, 1, 1_000_000, "bloodPpm");
                    check(effects == 1 && (!move.has("bloodPpm") || move.has("boostPpm")), name);
                }
                default -> throw new IllegalStateException("未知斗技槽 " + name);
            }
        }
    }

    private static void numbers(JsonNode node, int min, int max, String... keys) {
        for (var key : keys) {
            var n = node.path(key);
            check(n.isInt() && n.asInt() >= min && n.asInt() <= max, key);
        }
    }

    private static void check(boolean ok, String field) {
        if (!ok) throw new IllegalStateException("回合战配置错误 " + field);
    }
}
