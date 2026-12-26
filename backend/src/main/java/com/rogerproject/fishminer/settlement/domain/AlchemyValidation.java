package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** 在加载配置时验证丹方闭合，避免换药引绕过进阶、突破或固定材料。 */
final class AlchemyValidation {
    // 不能只比较品阶。同品的回气丹不能替代回血丹，聚气散也不能替代筑基丹。
    private static final Map<String,String> GUIDES = Map.of(
            "回春丹·进阶", "回血丹", "生肌丹·进阶", "回春丹", "龙血丹·进阶", "生肌丹", "血玉丹·进阶", "龙血丹",
            "凝灵丹·进阶", "聚灵丹", "培元丹·进阶", "凝灵丹", "玄灵丹·进阶", "培元丹", "天元丹·进阶", "玄灵丹",
            "凝元丹", "筑基丹", "融灵丹", "凝元丹");

    private AlchemyValidation() {}

    static void check(JsonNode config) {
        var table = config.path("alchemy");
        var herbs = table.path("herbs");
        var items = config.path("items");
        var furnaces = table.path("furnaces");
        var formulas = table.path("formulas");
        require(herbs.isObject() && herbs.size() == 22 && formulas.isObject()
                && furnaces.isObject() && furnaces.size() == 5, "表结构");
        for (var entry : herbs.properties()) {
            String code = entry.getKey();
            var herb = entry.getValue();
            var recipe = config.path("recipes").path(code);
            boolean source = picked(config, code) || ("材料加工".equals(recipe.path("skill").asText())
                    && !recipe.path("inputs").isEmpty()
                    && recipe.path("inputs").properties().stream().allMatch(input -> picked(config, input.getKey())));
            require(source && "材料".equals(items.path(code).path("category").asText())
                    && Set.of("活血", "聚气", "涤脉").contains(herb.path("main").asText())
                    && Set.of("固本", "行气", "调和").contains(herb.path("assistant").asText())
                    && Set.of("寒", "平", "热").contains(herb.path("nature").asText())
                    && positive(herb, "power", 1000), "药材 " + code);
        }
        int[] capacities = new int[6];
        for (var entry : furnaces.properties()) {
            var row = entry.getValue();
            var tool = items.path(entry.getKey());
            int tier = tool.path("tier").asInt();
            require("炼丹".equals(tool.path("slot").asText()) && positive(tool, "tier", 5)
                    && positive(row, "capacity", Alchemy.MAX_UNITS)
                    && row.path("mainSlots").isInt() && row.path("mainSlots").intValue() == (tier >= 4 ? 2 : 1)
                    && row.path("assistantSlots").isInt() && row.path("assistantSlots").intValue() == (tier >= 2 ? 2 : 1),
                    "炉格 " + entry.getKey());
            capacities[tier] = row.path("capacity").asInt();
        }
        for (int tier = 1; tier <= 5; tier++)
            require(capacities[tier] > capacities[tier - 1], "丹炉容量 " + tier);
        var basic = furnaces.path(config.at("/base/tools/炼丹").asText());
        require(basic.path("capacity").asInt() == capacities[1], "初始丹炉");
        var furnace = new Alchemy.Furnace("丹炉", basic.path("capacity").asInt(), 1, 1);
        var targets = new HashSet<String>();
        for (var task : config.path("recipes").properties()) {
            if (!"炼丹".equals(task.getValue().path("skill").asText())) continue;
            String code = task.getKey();
            targets.add(code);
            var def = task.getValue();
            String item = def.path("item").asText();
            var row = formulas.path(code);
            require("消耗品".equals(items.path(item).path("category").asText())
                    && row.path("standard").size() == 3 && row.path("fixed").isObject()
                    && Set.of("恢复", "补给", "修炼", "突破", "增益", "解毒", "淬体", "战前")
                            .contains(row.path("kind").asText()), code);
            try {
                var route = new Alchemy(config, code);
                var result = route.inspect(route.standard, furnace);
                require(result.analysis().valid() && result.inputs().equals(def.path("inputs")), "标准方 " + code);
                for (var e : route.fixed.properties()) {
                    require(Set.of("一阶魔核", "灵玉粉", "寒晶粉", "云母粉", "地炎粉").contains(e.getKey())
                            && positive(route.fixed, e.getKey(), Alchemy.MAX_UNITS), "固定辅料 " + code);
                }
                var guide = route.standard.get("guide");
                require(route.lockedGuide == GUIDES.containsKey(code), "丹引 " + code);
                if (route.lockedGuide) {
                    require(guide.quantity() == 1 && guide.itemCode().equals(GUIDES.get(code)) && formulas.has(guide.itemCode())
                            && items.path(guide.itemCode()).path("tier").asInt() + 1 == items.path(item).path("tier").asInt(),
                            "进阶丹引 " + code);
                }
            } catch (GameRejection e) {
                throw new IllegalStateException("丹方药格无效 " + code, e);
            }
        }
        require(targets.size() == 28 && targets.size() == formulas.size() && targets.containsAll(GUIDES.keySet()), "路线数量");
        var guard = items.path("护心丹");
        require(positive(guard, "value", 1000) && positive(guard, "guardRounds", 1000)
                && positive(guard, "guardLimit", 10000)
                && guard.path("guardLimit").asInt() >= guard.path("guardRounds").asInt(), "战前药效");
        var clear = items.path("澄脉丹");
        require(clear.path("detox").isBoolean() && clear.path("detox").booleanValue() && positive(clear, "value", 1000), "解毒");
        for (String item : List.of("玉髓丹", "开窍丹")) {
            var def = items.path(item);
            require(positive(def, "limit", 100) && positive(def, "value", 1000)
                    && ("玉髓丹".equals(item) ? "maxHp" : "maxQi").equals(def.path("temperStat").asText()), item);
        }
    }

    private static boolean picked(JsonNode config, String code) {
        return "采药".equals(config.path("gathering").path(code).path("skill").asText())
                || "百年凝血草".equals(code);
    }

    private static boolean positive(JsonNode row, String key, int max) {
        var n = row.path(key);
        return n.isInt() && n.intValue() > 0 && n.intValue() <= max;
    }

    private static void require(boolean valid, String field) {
        if (!valid) throw new IllegalStateException("炼丹配置无效 " + field);
    }
}
