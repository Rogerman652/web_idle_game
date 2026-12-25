package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.util.LinkedHashMap;
import java.util.Map;
import static com.rogerproject.fishminer.settlement.domain.Rules.PPM;

/** 穿戴、预览与秘境开轮共用同一份装备投影，不修改库存或当前轮。 */
final class CombatRating {
    private final Rules rules;
    private final JsonNode config;
    private final Map<String, Long> fixed = new LinkedHashMap<>();
    private final Map<String, Integer> sets = new LinkedHashMap<>();
    private long ringSkill, necklaceEfficiency;
    private Long outputScore;

    CombatRating(Rules rules, GameState.Stack omit, GameState.Stack wear, int level, boolean naked) {
        this.rules = rules;
        config = rules.c.path("combatRating");
        if (naked) return;
        for (var item : rules.s.inventory) {
            if (item.slot != null && item != omit && item.stat != null) add(item, rules.enhancement(item));
        }
        if (wear != null && wear.stat != null) add(wear, level);
    }

    private void add(GameState.Stack item, int level) {
        var def = rules.item(item.itemCode);
        long contribution = rules.contribution(item, level);
        fixed.merge(item.stat, contribution, Long::sum);
        switch (def.path("slot").asText()) {
            case "头盔" -> fixed.merge("maxHp", contribution * config.path("helmetHp").asLong(), Long::sum);
            case "戒指" -> ringSkill = contribution * config.path("ringSkillPpm").asLong();
            case "项链" -> necklaceEfficiency = contribution * config.path("neckEfficiencyPpm").asLong();
        }
        if (def.has("setName")) sets.merge(def.path("setName").asText(), 1, Integer::sum);
    }

    long fixed(String stat) { return fixed.getOrDefault(stat, 0L); }
    long efficiencyBonus() { return necklaceEfficiency; }
    int count(String name) { return sets.getOrDefault(name, 0); }

    long bonus(String stat) {
        long total = 0;
        for (var entry : sets.entrySet()) {
            var set = rules.c.path("gearSets").path(entry.getKey());
            for (var step : set.path("bonuses")) {
                if (entry.getValue() >= step.path("pieces").asInt()) total += step.path(stat).asLong();
            }
        }
        return total;
    }

    private long offense() {
        // 一次属性预览要比较全部关卡，输出分仅在本次投影中复用。
        if (outputScore != null) return outputScore;
        long speed = rules.bonus("speedPpm", rules.methodLevel()) + rules.passive("speedPpm")
                + rules.insight("speedPpm") + fixed("exploreSpeed") * 10_000;
        outputScore = new Fraction(rules.stat("attack", this)).mul(config.path("attackWeight").asLong())
                .mul(rules.skill().get("effectPpm") + ringSkill).div(rules.c.at("/arts/碎石掌/multiplierPpm").asLong())
                .mul(PPM + speed).div(PPM).floor();
        return outputScore;
    }

    long power(JsonNode weights) {
        long sum = offense() * weights.path(0).asLong(100)
                + rules.stat("defense", this) * config.path("defenseWeight").asLong() * weights.path(1).asLong(100)
                + rules.stat("maxHp", this) * config.path("hpWeight").asLong() * weights.path(2).asLong(100);
        return sum * (PPM + bonus("power")) / (100L * PPM);
    }

    long efficiency(JsonNode zone) {
        long ratio = power(zone.path("weights")) * PPM / zone.path("recommendedPower").asLong();
        var curve = config.path("curve");
        var previous = curve.get(0);
        if (ratio <= previous.get(0).asLong()) return previous.get(1).asLong();
        for (int i = 1; i < curve.size(); i++) {
            var point = curve.get(i);
            long x = previous.get(0).asLong(), y = previous.get(1).asLong();
            if (ratio <= point.get(0).asLong()) {
                return y + (ratio - x) * (point.get(1).asLong() - y) / (point.get(0).asLong() - x);
            }
            previous = point;
        }
        return previous.get(1).asLong();
    }

    long period(JsonNode zone, long efficiency) {
        return (zone.path("periodMs").asLong() * PPM + efficiency - 1) / efficiency;
    }

    String requirement(JsonNode zone) {
        if (!zone.has("minimumPower")) return "";
        String set = zone.path("setName").asText();
        int needed = rules.c.path("gearSets").path(set).path("items").size();
        if (count(set) < needed) return "需穿齐" + set + "套装（" + count(set) + "/" + needed + "）";
        long gap = zone.path("minimumPower").asLong() - power(MissingNode.getInstance());
        return gap > 0 ? "战力还差 " + gap : "";
    }

    void describe(Map<String,Object> result) {
        long power = power(MissingNode.getInstance());
        var naked = new CombatRating(rules, null, null, 0, true);
        result.put("combatPower", power);
        result.put("gearPower", power - naked.power(MissingNode.getInstance()));
        result.put("sets", sets);
        Map<String,Long> periods = new LinkedHashMap<>();
        var hunt = new Hunting(rules);
        for (var entry : rules.c.path("secrets").properties()) {
            var zone = entry.getValue();
            if (rules.c.has("duel")) periods.put(entry.getKey(), hunt.projectedPeriod(entry.getKey(), this));
            else if (zone.has("recommendedPower")) periods.put(entry.getKey(), period(zone, efficiency(zone)));
        }
        result.put("secretPeriods", periods);
        result.put("exploreSpeed", fixed("exploreSpeed"));
    }
}
