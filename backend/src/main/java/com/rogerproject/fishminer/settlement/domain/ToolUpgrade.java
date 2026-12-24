package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import java.util.*;

final class ToolUpgrade {
    static boolean isTool(Rules r, JsonNode recipe) {
        return "工具".equals(r.item(recipe.path("item").asText()).path("category").asText());
    }

    static String reason(Rules r, JsonNode recipe) {
        var target = r.item(recipe.path("item").asText());
        String slot = target.path("slot").asText();
        Stack current = r.equipped(slot);
        if (current == null) return "缺少基础工具";
        int tier = r.item(current.itemCode).path("tier").asInt();
        int next = target.path("tier").asInt();
        if (tier >= next) return "已达到该品阶";
        if (tier + 1 != next) return "请先提升至上一阶";
        int required = target.path("level").asInt();
        if (r.s.skills.get(slot).level < required) return "需要" + slot + " Lv." + required;
        return "";
    }

    static Map<String,Object> describe(Rules r, JsonNode item) {
        String slot = item.path("slot").asText();
        var current = r.equipped(slot);
        int max = 1;
        for (var candidate : r.c.path("items")) {
            if (slot.equals(candidate.path("slot").asText()))
                max = Math.max(max, candidate.path("tier").asInt());
        }
        return Map.of("current", current == null ? "" : current.itemCode,
                "currentTier", current == null ? 0 : r.item(current.itemCode).path("tier").asInt(),
                "maxTier", max, "requiredLevel", item.path("level").asInt(),
                "speedPpm", item.path("speedPpm").asInt(), "successPpm", item.path("successPpm").asInt());
    }

    static void complete(Rules r, String output) {
        String slot = r.item(output).path("slot").asText();
        r.s.inventory.remove(r.equipped(slot));
        Stack next = r.createStack(output, 0);
        next.quantity = 1;
        next.slot = slot;
        r.s.inventory.add(next);
        r.discover(output, 1);
        r.gain(output, Fraction.ONE);
    }

    static void reconcile(Rules r, Map<String,JsonNode> versions) {
        Map<String,Stack> best = new HashMap<>();
        Map<String,Long> counts = new HashMap<>();
        for (Stack st : r.s.inventory) {
            var item = r.item(st.itemCode);
            if (!"工具".equals(item.path("category").asText())) continue;
            counts.merge(st.itemCode, st.quantity, Math::addExact);
            best.merge(item.path("slot").asText(), st, (a, b) ->
                    r.item(a.itemCode).path("tier").asInt() >= r.item(b.itemCode).path("tier").asInt() ? a : b);
        }
        r.s.inventory.removeIf(st -> {
            var item = r.item(st.itemCode);
            return "工具".equals(item.path("category").asText()) && best.get(item.path("slot").asText()) != st;
        });
        best.forEach((slot, st) -> {
            st.slot = slot;
            st.quantity = 1;
        });
        // 同阶的不同配方共用首件。段内只有汇总时，首件按可能消耗的最大份额保留。
        Map<String,Long> seen = new HashMap<>();
        for (var segment : r.s.toolHistory) {
            var config = versions.get(segment.configVersion);
            if (config == null) continue;
            var recipe = config.path("recipes").path(segment.targetCode);
            String code = recipe.path("item").asText();
            long count = counts.getOrDefault(code, 0L);
            if (count < 2) continue;
            long made = segment.gains.getOrDefault(code, Fraction.ZERO).floor();
            if (made <= 0) continue;
            long previous = seen.getOrDefault(code, 0L);
            seen.put(code, Math.addExact(previous, made));
            if (previous + made > count) continue;
            long paid = made - segment.gains.getOrDefault("节省轮次", Fraction.ZERO).floor();
            long refund = paid - (previous == 0 ? 1 : 0);
            if (refund <= 0 || paid > made) continue;
            var inputs = recipe.path("inputs");
            boolean verified = !inputs.isEmpty();
            for (var entries = inputs.fields(); entries.hasNext();) {
                var e = entries.next();
                var debit = new Fraction(Math.multiplyExact(-paid, e.getValue().asLong()));
                if (!debit.equals(segment.gains.get("消耗-" + e.getKey()))) verified = false;
            }
            if (verified) inputs.fields().forEachRemaining(e -> {
                var stack = r.stack(e.getKey(), "");
                if (stack == null) {
                    stack = r.createStack(e.getKey(), 0);
                    r.s.inventory.add(stack);
                }
                stack.quantity = Math.addExact(stack.quantity, Math.multiplyExact(refund, e.getValue().asLong()));
            });
        }
        r.s.toolHistory = List.of();
    }
}
