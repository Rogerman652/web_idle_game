package com.rogerproject.fishminer.settlement.domain;

import java.math.BigInteger;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.HuntRound;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 预览和开轮共用计算。结算只读已锁定的当轮参数，换功不能同时享受两套加成。 */
final class Hunting {
    private final Rules r;
    private final GameState s;
    private final long pillCenti;

    Hunting(Rules rules) {
        r = rules;
        s = r.s;
        pillCenti = r.item("回血丹").path("value").asLong() * 100;
    }

    HuntRound plan(String name) {
        var zone = r.c.path("secrets").path(name);
        boolean secret = !zone.isMissingNode();
        var enemy = secret ? zone : r.c.path("monsters").path(name);
        long speed = r.bonus("speedPpm", r.methodLevel()) + r.passive("speedPpm") + r.insight("speedPpm");
        long duration = new Fraction(enemy.path("periodMs").asLong())
                .mul(enemy.path("referenceAttack").asLong()).div(r.stat("attack"))
                .mul(r.c.at("/arts/碎石掌/multiplierPpm").asLong()).div(r.skill().get("effectPpm"))
                .mul(PPM).div(PPM + speed).ceil();
        long damage = Math.max(0, enemy.path("attack").asLong() - r.stat("defense"));
        Fraction cost = new Fraction(damage).mul(enemy.path("referenceHp").asLong())
                .div(r.stat("maxHp")).sub(new Fraction(r.passive("reduction")));
        long cents = cost.compareTo(Fraction.ZERO) <= 0 ? 0 : cost.mul(100)
                .mul(PPM - r.passive("savingPpm")).div(PPM + r.passive("efficiencyPpm")).ceil();
        duration = Math.max(duration, enemy.path("minPeriodMs").asLong());
        cents = Math.max(cents, 100 * enemy.path("minSupply").asLong());
        if (secret) {
            return new HuntRound(Math.min(duration, zone.path("periodMs").asLong()), cents,
                    0, Map.of(), 0, null, null);
        }
        var drops = new LinkedHashMap<String,Long>();
        for (var e : enemy.path("drops").properties()) {
            String item = e.getKey();
            long bonus = "一阶魔核".equals(item) ? r.passive("coreBonusPpm") + r.insight("coreBonusPpm")
                    : "装备".equals(r.item(item).path("category").asText()) ? r.passive("gearBonusPpm") : 0;
            Fraction chance = new Fraction(e.getValue().asLong()).mul(PPM + bonus).div(PPM);
            if ("狼牙坠".equals(item)) chance = chance.mul(100 + r.talent("福缘")).div(100);
            drops.put(item, Math.min(PPM, chance.floor()));
        }
        return new HuntRound(duration, cents,
                enemy.path("cultivation").asLong() * (PPM + r.passive("rewardPpm")),
                drops, r.passive("extraHidePpm"), r.c.has("artXp") ? r.methodName : null,
                r.c.has("artXp") ? "碎石掌" : null);
    }

    private long pills(HuntRound round) {
        return (Math.max(0, round.costCenti() - s.supplyCenti) + pillCenti - 1) / pillCenti;
    }

    boolean available(HuntRound round) {
        return r.owned("回血丹") >= pills(round);
    }

    void preview(GameState.Target t, Map<String,Object> result, List<Map<String,String>> missing) {
        var next = plan(t.targetCode);
        if ("SECRET".equals(t.type)) {
            result.put("secret", secretDetails(t.targetCode, r.same(t) ? s.activity.huntRound : next));
        } else if (r.c.has("artXp")) {
            var monster = (com.fasterxml.jackson.databind.node.ObjectNode) r.c.path("monsters").path(t.targetCode).deepCopy();
            result.put("monster", monster.put("name", t.targetCode));
            result.put("hunt", next);
            var comparisons = new LinkedHashMap<String,HuntRound>();
            for (String name : s.arts.keySet()) {
                if (!r.c.path("arts").path(name).has("grade")) continue;
                comparisons.put(name, name.equals(r.methodName) ? next
                        : new Hunting(new Rules(s, r.c, r.draw, name)).plan(t.targetCode));
            }
            result.put("methodHunts", comparisons);
        }
        var round = r.same(t) ? s.activity.huntRound : next;
        var supply = BigInteger.valueOf(r.owned("回血丹"))
                .multiply(BigInteger.valueOf(pillCenti)).add(BigInteger.valueOf(s.supplyCenti));
        long rounds = 0;
        if (r.same(t) && available(round)) {
            rounds = 1;
            supply = supply.subtract(BigInteger.valueOf(round.costCenti()));
        }
        result.put("periodMs", round.periodMs());
        result.put("maxRounds", supply.divide(BigInteger.valueOf(next.costCenti()))
                .add(BigInteger.valueOf(rounds)).toString());
        if (!available(round)) missing.add(r.material("回血丹", pills(round)));
    }

    Map<String,Object> secretDetails(String code, HuntRound round) {
        var zone = r.c.path("secrets").path(code);
        String material = zone.path("material").asText("");
        String reward = zone.path("reward").asText("");
        var data = new LinkedHashMap<String,Object>();
        for (String key : List.of("area", "layer", "enemy", "requirement", "material", "reward")) {
            data.put(key, zone.path(key).asText(""));
        }
        data.put("required", r.c.path("breakthrough").path(zone.path("targetRealm").asText())
                .path("inputs").path(material).asInt());
        data.put("periodMs", round.periodMs());
        data.put("costCenti", round.costCenti());
        data.put("chancePpm", zone.path("chancePpm").asInt());
        data.put("pity", zone.path("pity").asInt());
        data.put("misses", s.secretMisses.getOrDefault(reward, 0));
        return data;
    }

    private void explore(String code) {
        var zone = r.c.path("secrets").path(code);
        if (zone.has("material")) r.give(zone.path("material").asText(), 1, 0, true);
        if (!zone.has("reward")) return;
        String item = zone.path("reward").asText();
        int left = r.item(item).path("limit").asInt() - s.temperUses.getOrDefault(item, 0);
        if (r.owned(item) >= left) return;
        int rounds = s.secretMisses.getOrDefault(item, 0) + 1;
        if (rounds >= zone.path("pity").asInt() || hit("drop:" + item, zone.path("chancePpm").asLong())) {
            r.give(item, 1, 0, true);
            s.secretMisses.remove(item);
        } else s.secretMisses.put(item, rounds);
    }

    void complete() {
        var a = s.activity;
        HuntRound round = a.huntRound;
        if (!available(round)) {
            r.stop("SECRET".equals(a.type) ? "缺药停探：回血丹" : "缺药停战：回血丹", true);
            return;
        }
        long count = pills(round);
        if (count > 0) {
            r.remove(r.stack("回血丹", ""), count);
            r.gain("消耗-回血丹", new Fraction(-count));
        }
        s.supplyCenti += count * pillCenti - round.costCenti();
        r.gain("消耗-补给", new Fraction(-round.costCenti(), 100));
        a.roundNo++;
        a.eventNo++;
        if ("SECRET".equals(a.type)) {
            // 共用开轮与补给，不触发狩猎奖励、击杀解锁或实战经验。
            explore(a.targetCode);
            a.huntRound = plan(a.targetCode);
            return;
        }
        a.kills++;
        if ("灰狼".equals(a.targetCode)) s.wolfKills = Math.incrementExact(s.wolfKills);
        r.gain("击败" + a.targetCode, Fraction.ONE);
        Fraction reward = new Fraction(round.rewardPpm(), PPM);
        Fraction granted = r.cultivation(reward, false);
        r.gain("修为", granted);
        r.gain("溢出修为", reward.sub(granted));
        round.drops().forEach((item, chance) -> {
            if (hit("drop:" + item, chance)) r.give(item, 1, 0, true);
        });
        if (hit("extra:魔兽皮", round.extraHidePpm())) r.give("魔兽皮", 1, 0, true);
        // 历史轮没有接收者。先刷新圆满感悟，再按当前搭配计算下一轮。
        if (round.methodCode() != null) {
            practice(round.methodCode(), round.periodMs(), "methodXpPerMinutePpm");
            practice(round.skillCode(), round.periodMs(), "skillXpPerMinutePpm");
            r.clamp();
        }
        a.huntRound = plan(a.targetCode);
    }

    private void practice(String name, long periodMs, String rate) {
        var xp = new Fraction(periodMs, 60_000L * PPM).mul(r.c.path(rate).asLong());
        r.gain("实战经验-" + name, r.artExperience(s.arts.get(name), xp));
    }

    private boolean hit(String key, long probability) {
        var a = s.activity;
        return probability >= PPM || probability > 0 && r.draw.roll(a.seed, a.eventNo, key) < probability;
    }
}
