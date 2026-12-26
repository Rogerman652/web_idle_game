package com.rogerproject.fishminer.settlement.domain;

import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 预览和实际使用共用精确上限。只在整批可用时构造变更，提交前不触碰物品或角色。 */
final class PillUse {
    record Change(String label, String before, String after) {
        Change(String label, long before, long after) {
            this(label, Long.toString(before), Long.toString(after));
        }
    }

    private final Rules r;
    private final GameState s;
    private final Stack stack;
    private final long count;
    private final List<Change> changes = new ArrayList<>();
    private long max;
    private String reason = "";
    private String errorCode = "REQUIREMENT_NOT_MET";
    private Runnable apply;

    PillUse(Rules r, Stack stack, long count) {
        this.r = r;
        this.s = r.s;
        this.stack = stack;
        this.count = count;
        if (stack.slot != null || count < 1) throw invalid();
        plan();
    }

    private boolean fits(long limit, String message) {
        max = Math.min(stack.quantity, Math.max(0, limit));
        if (count <= max) return true;
        reason = stack.quantity < limit ? "库存不足" : message;
        return false;
    }

    private void plan() {
        String code = stack.itemCode;
        var item = r.item(code);
        long value = item.path("value").asLong();
        if (item.has("temperStat")) {
            int used = s.temperUses.getOrDefault(code, 0);
            if (!fits(item.path("limit").asInt() - used, "超过该淬体物终身使用上限")) return;
            int next = used + (int) count;
            String stat = item.path("temperStat").asText();
            String label = switch (stat) {
                case "maxHp" -> "生命上限";
                case "maxQi" -> "斗气上限";
                case "attack" -> "攻击";
                default -> "防御";
            };
            changes.add(new Change(label, r.stat(stat), r.afterTempering(stat, count * value)));
            changes.add(new Change("终身已服", used, next));
            apply = () -> s.temperUses.put(code, next);
        } else if (item.path("detox").asBoolean()) {
            if (!fits(s.toxicity.div(value).ceil(), "丹毒不足，无需再服")) return;
            var rest = s.toxicity.sub(new Fraction(value).mul(count));
            var next = rest.compareTo(Fraction.ZERO) < 0 ? Fraction.ZERO : rest;
            toxicity(next);
            apply = () -> s.toxicity = next;
        } else if (item.has("guardRounds")) {
            int per = item.path("guardRounds").asInt();
            if (!fits((item.path("guardLimit").asInt() - s.guardRounds) / per, "护心轮数将超过上限")) return;
            int next = s.guardRounds + per * (int) count;
            changes.add(new Change("剩余护心轮数", s.guardRounds, next));
            apply = () -> s.guardRounds = next;
        } else if (item.path("supply").asBoolean()) {
            long per = value * 100;
            if (!fits((9_007_199_254_740_991L - s.supplyCenti) / per, "补给余额将超过上限")) return;
            long next = s.supplyCenti + per * count;
            changes.add(new Change("狩猎补给", new Fraction(s.supplyCenti, 100).decimal(), new Fraction(next, 100).decimal()));
            apply = () -> s.supplyCenti = next;
        } else if ("聚灵丹".equals(code) || item.has("toxicity")) {
            var limit = new Growth(r).allowance(code);
            if (!fits(limit.max(), limit.reason())) {
                if (count > limit.max()) errorCode = "CULTIVATION_OVERFLOW";
                return;
            }
            var power = s.power.add(new Fraction(limit.power()).mul(count));
            var poison = s.toxicity.add(new Fraction(limit.toxicity()).mul(count));
            changes.add(new Change("药力", s.power.decimal(), power.decimal()));
            toxicity(poison);
            apply = () -> {
                s.power = power;
                s.toxicity = poison;
            };
        } else if ("凝神丹".equals(code)) {
            long duration = item.path("durationMs").asLong();
            long from = Math.max(s.settledAtMs, s.buffUntilMs);
            if (!fits((Long.MAX_VALUE - from) / duration, "持续时间将超过上限")) return;
            long next = from + count * duration;
            changes.add(new Change("剩余药效（分钟）", new Fraction(from - s.settledAtMs, 60_000).decimal(),
                    new Fraction(next - s.settledAtMs, 60_000).decimal()));
            apply = () -> s.buffUntilMs = next;
        } else if ("回血丹".equals(code) || "回气丹".equals(code)) {
            boolean hp = "回血丹".equals(code);
            String label = hp ? "生命" : "斗气";
            long before = hp ? s.hp : s.qi;
            long cap = r.stat(hp ? "maxHp" : "maxQi");
            if (s.potionReadyAtMs > s.settledAtMs) {
                reason = "用药冷却中";
                return;
            }
            if (!fits(before >= cap ? 0 : 1, before >= cap ? label + "已满" : "恢复丹药每次只能使用一颗")) return;
            long next = Math.min(cap, before + value);
            changes.add(new Change(label, before, next));
            apply = () -> {
                if (hp) s.hp = next;
                else s.qi = next;
                s.potionReadyAtMs = s.settledAtMs + r.c.path("combat").path("cooldownMs").asLong();
            };
        } else reason = "仅可在对应大境界突破时选用";
    }

    private void toxicity(Fraction next) {
        changes.add(new Change("丹毒", s.toxicity.decimal(), next.decimal()));
        var table = r.c.path("growth").path("toxicity");
        changes.add(new Change("药力利用率", Growth.factor(table, s.toxicity) / 10_000 + "%",
                Growth.factor(table, next) / 10_000 + "%"));
    }

    Map<String,Object> preview() {
        return Map.of("available", apply != null, "reason", reason, "maxUsable", Long.toString(max),
                "effect", Production.effect(r, stack.itemCode), "changes", changes);
    }

    void take() {
        if (apply == null) throw new GameRejection(errorCode, reason, Map.of("maxUsable", Long.toString(max)));
        r.remove(stack, count);
        apply.run();
    }
}
