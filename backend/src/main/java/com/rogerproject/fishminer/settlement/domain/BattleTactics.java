package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 保存槽位次序，招式和费用始终从当前角色及配置解析。 */
public final class BattleTactics {
    private BattleTactics() {}

    public static List<List<String>> parse(JsonNode config, JsonNode rotation) {
        if (!rotation.isArray() || rotation.size() > config.path("maxTurns").asInt()) throw invalid();
        var result = new ArrayList<List<String>>();
        for (var row : rotation) {
            if (!row.isArray()) throw invalid();
            var counts = new HashMap<String,Integer>();
            var actions = new ArrayList<String>();
            for (var step : row) {
                String code = step.textValue();
                if (code == null || counts.merge(code, 1, Integer::sum) >
                        config.path("commands").path(code).path("limit").asInt()) throw invalid();
                actions.add(code);
            }
            result.add(List.copyOf(actions));
        }
        return List.copyOf(result);
    }

    static List<List<String>> rotation(Rules r, String target) {
        var saved = r.s.battlePlans.get(target);
        return saved == null ? defaults(r.c.path("duel")) : saved;
    }

    private static List<List<String>> defaults(JsonNode config) {
        return parse(config, config.path("templates").path("稳进"));
    }

    static Map<String,Object> process(Rules r, JsonNode args, boolean save) {
        if (!r.c.has("duel")) throw rejected("当前版本未开放战术");
        var target = r.target(args);
        if (!"HUNTING".equals(target.type) && !"SECRET".equals(target.type)) throw invalid();
        var config = r.c.path("duel");
        var rotation = parse(config, args.path("rotation"));
        String code = target.targetCode;
        if (save) {
            if (rotation.isEmpty() || rotation.equals(defaults(config))) r.s.battlePlans.remove(code);
            else r.s.battlePlans.put(code, rotation);
            return Map.of();
        }
        var round = new Hunting(r).plan(code, rotation.isEmpty() ? defaults(config) : rotation, true);
        return Map.of("battle", view(r, round));
    }

    record Action(String code, String name, String element, int cost, int limit, boolean available, String effect) {}
    record Art(String element, int cost, String effect) {}

    static Map<String,Object> view(Rules r, GameState.HuntRound round) {
        var config = r.c.path("duel");
        var actions = new ArrayList<Action>();
        for (var entry : config.path("commands").properties()) {
            String code = entry.getKey();
            var command = entry.getValue();
            String slot = r.slots.get(code);
            boolean innate = code.equals("FOCUS") || code.equals("BLOCK");
            String label = slot != null ? slot : command.path("name").asText();
            String effect = switch (code) {
                case "FOCUS" -> "下回合多收一枚攻击属性气，首记斗技攻击 +" + pct(config, "focusPpm");
                case "BLOCK" -> "本回合获得防御 " + pct(config, "blockPpm") + " 的护盾";
                default -> slot != null ? art(r.c, slot).effect() : "尚未装备，出招时跳过";
            };
            String element = slot == null ? "" : config.path("moves").path(slot).path("element").asText();
            actions.add(new Action(code, label, element, command.path("cost").asInt(), command.path("limit").asInt(),
                    innate || slot != null, effect));
        }
        return Map.of("periodMs", round.periodMs(), "costCenti", round.costCenti(), "duel", round.duel(),
                "actions", actions, "templates", config.path("templates"),
                "elements", config.path("elements"), "chainPpm", config.path("chainPpm").asLong(),
                "custom", !round.duel().rotation().equals(defaults(config)));
    }

    static Art art(JsonNode root, String name) {
        var def = root.path("arts").path(name);
        var config = root.path("duel");
        if (!def.has("slot")) {
            String style = def.path("style").asText();
            var bonus = config.path("styles").path(style);
            String effect = switch (style) {
                case "基础" -> "气池上限 +" + bonus.path("capacity").asInt();
                case "磐石" -> "回合开始时获得防御 " + pct(bonus, "shieldPpm") + " 的护盾";
                case "长生" -> "每次交锋后双方仍存活，回复生命上限 " + pct(bonus, "healPpm");
                case "烈焰" -> "每记斗技攻击叠加攻击 " + pct(bonus, "burnPpm") + " 的灼烧";
                case "雷霆" -> "同回合第二记斗技攻击 +" + pct(bonus, "secondPpm");
                case "归元" -> "从第二回合起每回合多吸 " + bonus.path("extraDraw").asInt() + " 枚气";
                case "疾风" -> "压制敌方抢攻，身法额外返 " + bonus.path("moveRefund").asInt() + " 枚攻击属性气";
                default -> throw new IllegalStateException("未知流派 " + style);
            };
            return new Art(def.path("element").asText(), 0, effect);
        }
        String slot = def.path("slot").asText();
        var move = config.path("moves").path(name);
        String element = move.path("element").asText();
        String effect = switch (slot) {
            case "SKILL" -> "合气增伤 " + pct(config, "affinityPpm") + "，" + switch (element) {
                case "火" -> "叠加攻击 " + pct(config, "firePpm") + " 的灼烧";
                case "土" -> "护甲再降 " + config.path("earthBreak").asInt() + " 点，持续至本轮结束";
                case "木" -> "回复生命上限 " + pct(config, "woodPpm");
                case "风" -> "每回合首次返一枚风气";
                case "雷" -> "本击无视护甲";
                default -> throw new IllegalStateException("未知招式属性 " + element);
            };
            case "DEFENSE" -> "获得防御 " + pct(move, "shieldPpm") + " 的护盾，合气另加 " + pct(config, "bonusShieldPpm");
            case "MOVE" -> "本回合下记斗技攻击 +" + pct(move, "boostPpm") + "，合气返一枚攻击属性气";
            case "SECRET" -> secretText(move) + "，合气获得防御 " + pct(config, "bonusShieldPpm") + " 的护盾";
            default -> throw new IllegalStateException("未知斗技槽 " + slot);
        };
        return new Art(element, config.path("commands").path(slot).path("cost").asInt(), effect);
    }

    private static String secretText(JsonNode move) {
        if (move.has("nextQi")) return "下回合额外收 " + move.path("nextQi").asInt() + " 枚攻击属性气";
        if (move.has("break")) return "敌人护甲降低 " + move.path("break").asInt() + " 点，持续至本轮结束";
        if (move.has("healPpm")) return "回复生命上限 " + pct(move, "healPpm");
        String cost = move.has("bloodPpm") ? "燃烧生命上限 " + pct(move, "bloodPpm") + "，至少留 1 点，" : "";
        return cost + "本回合下记斗技攻击 +" + pct(move, "boostPpm");
    }

    static String pct(JsonNode node, String field) {
        return BigDecimal.valueOf(node.path(field).asLong(), 4).stripTrailingZeros().toPlainString() + "%";
    }
}
