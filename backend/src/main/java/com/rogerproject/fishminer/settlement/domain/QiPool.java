package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** 平滑加权轮转。仅实际吸入的常规气推进游标，指定返气和溢出不挤占后续气序。 */
final class QiPool {
    private final List<String> wheel = new ArrayList<>();
    private final int[] weights, balance;
    private final int total;
    private final List<String> tokens = new ArrayList<>();
    final String attackElement;
    final int capacity, draw;

    QiPool(JsonNode config, JsonNode style, String mainElement, String attackElement, long maxQi) {
        this.attackElement = attackElement;
        capacity = config.path("capacity").asInt() + style.path("capacity").asInt();
        draw = config.path("draw").asInt() + (maxQi >= config.path("extraDrawQi").asInt() ? 1 : 0);
        config.path("elements").forEach(e -> wheel.add(e.asText()));
        weights = new int[wheel.size()];
        balance = new int[wheel.size()];
        int sum = 0;
        for (int i = 0; i < weights.length; i++) {
            String element = wheel.get(i);
            weights[i] = config.path("baseWeight").asInt();
            if (element.equals(mainElement)) weights[i] += config.path("methodWeight").asInt();
            if (element.equals(attackElement)) weights[i] += config.path("attackWeight").asInt();
            sum += weights[i];
        }
        total = sum;
    }

    void gather(int count) {
        while (count-- > 0 && tokens.size() < capacity) {
            int best = 0;
            for (int i = 0; i < weights.length; i++) {
                balance[i] += weights[i];
                if (balance[i] > balance[best]) best = i;
            }
            balance[best] -= total;
            tokens.add(wheel.get(best));
        }
    }

    int add(String element, int count) {
        int added = Math.min(count, capacity - tokens.size());
        for (int i = 0; i < added; i++) tokens.add(element);
        return added;
    }

    boolean chains(String previous, String next) {
        int index = wheel.indexOf(previous);
        return index >= 0 && next.equals(wheel.get((index + 1) % wheel.size()));
    }

    int size() { return tokens.size(); }

    String contents() { return String.join("", tokens); }

    /** 调用方先检查总额。首枚能匹配时必定合气，其余优先保住攻击属性气。 */
    String spend(String element, int cost) {
        var spent = new StringBuilder();
        if (tokens.remove(element)) {
            spent.append(element);
            cost--;
        }
        while (cost-- > 0) {
            int index = 0;
            while (index < tokens.size() && tokens.get(index).equals(attackElement)) index++;
            spent.append(tokens.remove(index == tokens.size() ? 0 : index));
        }
        return spent.toString();
    }
}
