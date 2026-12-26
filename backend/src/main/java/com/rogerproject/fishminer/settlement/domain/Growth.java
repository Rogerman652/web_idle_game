package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.rogerproject.fishminer.settlement.domain.Rules.PPM;

/** 当前恒速区间。结算、修炼页和换功预览共享同一组边界与倍率。 */
final class Growth {
    private final Rules r;
    private final GameState s;
    private final JsonNode config;
    private final long meridian, factor;
    private final boolean plateau;
    private final Fraction next, detox, refine, methodBonus, powerBonus;
    final Fraction rate;

    Growth(Rules rules) {
        r = rules;
        s = r.s;
        config = r.c.path("growth");
        var steps = config.path("steps");
        var current = steps.get(0);
        Fraction boundary = r.required();
        for (var step : steps) {
            var at = r.required().mul(step.path("atPct").asInt()).div(100);
            if (s.cultivation.compareTo(at) < 0) {
                boundary = at;
                break;
            }
            current = step;
        }
        next = boundary;
        meridian = current.path("meridianPpm").asLong();
        var share = new Fraction(current.path("tier").asInt(), steps.get(steps.size()-1).path("tier").asInt());
        plateau = !r.full() && !share.equals(Fraction.ZERO);
        long bonus = 0;
        for (var row : config.path("methods")) {
            if (r.methodLevel() >= row.path("level").asInt()) bonus = row.path("bonusPpm").asLong();
        }
        methodBonus = share.mul(bonus);
        var band = band(config.path("toxicity"), s.toxicity);
        var lower = new Fraction(band.path("above").asInt());
        factor = band.path("factorPpm").asLong(PPM);
        detox = s.toxicity.sub(lower).div(value("detoxPerMinute"));
        boolean active = !r.full() && s.power.compareTo(Fraction.ZERO) > 0;
        var potency = active ? new Fraction(factor, PPM) : Fraction.ZERO;
        refine = potency.mul(value("refinePerMinute"));
        powerBonus = share.mul(value("powerBonusPpm")).mul(potency);
        var extra = new Fraction(meridian).add(methodBonus).add(powerBonus);
        rate = r.basePerMinute().add(extra.mul(r.stage().path("rate").asLong()).div(PPM)).add(refine);
    }

    private long value(String field) { return config.path(field).asLong(); }

    static long dose(Rules r) {
        return dose(r, "聚灵丹");
    }

    static long dose(Rules r, String itemCode) {
        var pill = r.item(itemCode);
        int decay = Math.max(0, r.s.stageIndex / 3 + 1 - pill.path("tier").asInt());
        return Math.max(1, pill.path("value").asLong() >> decay);
    }

    private static JsonNode band(JsonNode table, Fraction toxicity) {
        for (int i = table.size() - 1; i >= 0; i--) {
            var row = table.get(i);
            if (toxicity.compareTo(new Fraction(row.path("above").asInt())) > 0) return row;
        }
        return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
    }

    static long factor(JsonNode table, Fraction toxicity) {
        return band(table, toxicity).path("factorPpm").asLong(PPM);
    }

    record Allowance(long power, long toxicity, long max, String reason) {}

    Allowance allowance(String code) {
        long dose = dose(r, code);
        long toxicity = r.item(code).path("toxicity").asLong(value("toxicityPerPill"));
        long space = new Fraction(value("powerCap")).sub(s.power).div(dose).floor();
        var margin = new Fraction(value("toxicityLimit")).sub(s.toxicity);
        // 上限约束每一颗服用前的状态，恰好到上限还可再服一颗。
        long tolerated = margin.compareTo(Fraction.ZERO) < 0 ? 0 : 1 + margin.div(toxicity).floor();
        return new Allowance(dose, toxicity, Math.min(space, tolerated), tolerated < space ? "丹毒过高" : "药力容量不足");
    }

    Fraction durationMs() {
        Fraction gap = r.full() ? r.cap().sub(s.reserve).mul(2) : next.sub(s.cultivation);
        Fraction minutes = gap.div(rate);
        if (!detox.equals(Fraction.ZERO) && detox.compareTo(minutes) < 0) minutes = detox;
        if (!refine.equals(Fraction.ZERO) && minutes.mul(refine).compareTo(s.power) > 0) minutes = s.power.div(refine);
        return minutes.mul(60_000);
    }

    Fraction accrue(Fraction remainingMs) {
        Fraction duration = durationMs();
        if (duration.compareTo(remainingMs) > 0) duration = remainingMs;
        Fraction minutes = duration.div(60_000);
        s.power = s.power.sub(minutes.mul(refine));
        if (!s.toxicity.equals(Fraction.ZERO)) s.toxicity = s.toxicity.sub(minutes.mul(value("detoxPerMinute")));
        r.cultivation(minutes.mul(rate), true);
        return remainingMs.sub(duration);
    }

    Map<String,Object> view() {
        var out = new LinkedHashMap<String,Object>();
        out.put("power", s.power.decimal());
        out.put("toxicity", s.toxicity.decimal());
        out.put("powerCap", value("powerCap"));
        out.put("powerPerPill", dose(r));
        out.put("toxicityPerPill", value("toxicityPerPill"));
        out.put("toxicityLimit", value("toxicityLimit"));
        out.put("factorPpm", factor);
        out.put("meridianPpm", meridian);
        out.put("methodBonusPpm", methodBonus.floor());
        out.put("powerBonusPpm", powerBonus.floor());
        out.put("refinePerMinute", refine.decimal());
        out.put("plateau", plateau);
        out.put("storing", r.full());
        return out;
    }
}
