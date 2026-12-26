package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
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
        // 真正开轮时上一轮已经结清。预览续轮才需要扣除尚在途的那次护心。
        return plan(name, null, true, r.rating(), s.guardRounds > 0);
    }

    HuntRound estimate(String name) {
        var next = plan(name, null, false);
        int guards = pendingGuard(name);
        if (guards <= 0 || !r.c.path("monsters").has(name)) return next;
        var normal = plan(name, null, false, r.rating(), false);
        return new HuntRound(next.periodMs(), next.costCenti(), next.rewardPpm(), next.drops(), next.extraHidePpm(),
                next.methodCode(), next.skillCode(), next.gearRoll(), next.extraSkills(), next.practicePpm(),
                next.pages(), next.duel(), new GameState.AfterGuard(guards, normal.periodMs(), normal.costCenti()));
    }

    private int pendingGuard(String name) {
        var a = s.activity;
        boolean locked = a != null && name.equals(a.targetCode) && a.huntRound != null
                && a.huntRound.duel() != null && a.huntRound.duel().openingShield() > 0;
        return s.guardRounds - (locked ? 1 : 0);
    }

    private DuelReport simulate(String name, CombatRating stats, List<List<String>> rotation, boolean detail,
                                boolean guarded) {
        if (!r.c.has("duel")) return null;
        var order = rotation == null ? BattleTactics.rotation(r, name) : rotation;
        int shield = guarded ? r.item("护心丹").path("value").asInt() : 0;
        return new Duel(r, name, stats, detail, shield).fight(order);
    }

    // 装备预览传入候选投影，不能从角色重新读取已穿戴套装来推演。
    long projectedPeriod(String name, CombatRating stats) {
        var zone = r.c.path("secrets").path(name);
        long rate = zone.has("recommendedPower") ? stats.efficiency(zone) : PPM;
        return period(zone, true, stats, rate, simulate(name, stats, null, false, pendingGuard(name) > 0));
    }

    private long period(JsonNode enemy, boolean secret, CombatRating stats, long rate, DuelReport duel) {
        var config = r.c.path("duel");
        if (duel != null && !duel.won()) return 0;
        // 普通狩猎在击杀回合末结轮，历史轮和秘境才应用基准时长与下限。
        if (!secret && duel != null && config.has("huntTurnMs")) {
            return duel.turnCount() * config.path("huntTurnMs").asLong();
        }
        long duration;
        if (enemy.has("recommendedPower")) {
            duration = stats.period(enemy, rate);
        } else {
            long speed = r.bonus("speedPpm", r.methodLevel()) + r.passive("speedPpm") + r.insight("speedPpm");
            duration = new Fraction(enemy.path("periodMs").asLong())
                    .mul(enemy.path("referenceAttack").asLong()).div(r.stat("attack", stats))
                    .mul(r.c.at("/arts/碎石掌/multiplierPpm").asLong()).div(r.skill().get("effectPpm"))
                    .mul(PPM).div(PPM + speed).ceil();
            duration = Math.max(duration, enemy.path("minPeriodMs").asLong());
            if (secret) duration = Math.min(duration, enemy.path("periodMs").asLong());
        }
        if (duel == null) return duration;
        long weight = config.path("timeWeight").asLong();
        long par = config.path("opponents").path(duel.targetCode()).path("par").asLong();
        duration = new Fraction(duration).mul(weight + duel.turnCount()).div(weight + par).ceil();
        if (secret) {
            long cap = enemy.has("recommendedPower") ? config.path("maxPeriodFactor").asLong() : 1;
            duration = Math.min(duration, enemy.path("periodMs").asLong() * cap);
        }
        return Math.max(duration, enemy.path("minPeriodMs").asLong());
    }

    HuntRound plan(String name, List<List<String>> rotation, boolean detail) {
        return plan(name, rotation, detail, r.rating(), pendingGuard(name) > 0);
    }

    DuelReport.Summary summary(String name, CombatRating gear) {
        var round = plan(name, null, false, gear, pendingGuard(name) > 0);
        var first = r.c.path("duel").path("opponents").path(name).path("pattern").get(0).asText();
        return new DuelReport.Summary(round.duel().outcome(), round.duel().turnCount(),
                round.periodMs(), round.costCenti(), first);
    }

    Map<String,DuelReport.Comparison> compareGear(GameState.Stack omit, GameState.Stack wear, int level) {
        var before = r.rating();
        var after = new CombatRating(r, omit, wear, level, false);
        var changes = new LinkedHashMap<String,DuelReport.Comparison>();
        for (var entry : r.c.path("monsters").properties()) {
            String code = entry.getKey();
            changes.put(code, new DuelReport.Comparison(summary(code, before), summary(code, after)));
        }
        return changes;
    }

    private HuntRound plan(String name, List<List<String>> rotation, boolean detail, CombatRating stats, boolean guarded) {
        var zone = r.c.path("secrets").path(name);
        boolean secret = !zone.isMissingNode();
        var enemy = secret ? zone : r.c.path("monsters").path(name);
        var gear = zone.has("recommendedPower") ? stats : null;
        long rate = gear == null ? PPM : gear.efficiency(zone);
        var duel = simulate(name, stats, rotation, detail, guarded);
        long duration = period(enemy, secret, stats, rate, duel);
        Fraction injury = duel == null
                ? new Fraction(Math.max(0, enemy.path("attack").asLong() - r.stat("defense", stats)))
                : new Fraction(duel.maxHp() - duel.hp(),
                        Math.max(1, r.c.path("duel").path("opponents").path(name).path("par").asInt() - 1));
        Fraction cost = injury.mul(enemy.path("referenceHp").asLong())
                .div(r.stat("maxHp", stats)).sub(new Fraction(r.passive("reduction")));
        long utilization = PPM + r.passive("efficiencyPpm") + (gear == null ? 0 : gear.efficiencyBonus());
        long cents = cost.compareTo(Fraction.ZERO) <= 0 ? 0 : cost.mul(100)
                .mul(PPM - r.passive("savingPpm")).div(utilization).mul(PPM).div(Math.min(rate, PPM)).ceil();
        cents = duration == 0 ? 0 : Math.max(cents, 100 * enemy.path("minSupply").asLong());
        Map<String,GameState.PageDrop> pages = null;
        var table = r.c.path("pageDrops").path(name);
        if (table.isObject()) {
            pages = new TreeMap<>();
            for (var e : table.properties()) pages.put(e.getKey(), new GameState.PageDrop(
                    e.getValue().path("interval").asInt(), e.getValue().path("chancePpm").asLong()));
        }
        if (secret) return new HuntRound(duration, cents, 0, Map.of(), 0, null, null,
                zone.has("gearChancePpm"), null, 0, pages, duel, null);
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
                r.c.has("artXp") ? r.slots.get("SKILL") : null, false,
                r.c.has("artCurves") ? r.slots.entrySet().stream().filter(e -> !e.getKey().equals("SKILL"))
                        .map(Map.Entry::getValue).toList() : null,
                r.effect("practicePpm") + r.insight("practicePpm"), pages, duel, null);
    }

    long pills(HuntRound round) {
        return (Math.max(0, round.costCenti() - s.supplyCenti) + pillCenti - 1) / pillCenti;
    }

    boolean available(HuntRound round) {
        return round.winnable() && r.owned("回血丹") >= pills(round);
    }

    void preview(GameState.Target t, Map<String,Object> result, List<Map<String,String>> missing) {
        var next = plan(t.targetCode, null, true);
        if (next.duel() != null) result.put("battle", BattleTactics.view(r, next));
        if ("SECRET".equals(t.type)) {
            result.put("secret", secretDetails(t.targetCode, r.same(t) ? s.activity.huntRound : next));
        } else if (r.c.has("artXp")) {
            var monster = (com.fasterxml.jackson.databind.node.ObjectNode) r.c.path("monsters").path(t.targetCode).deepCopy();
            result.put("monster", monster.put("name", t.targetCode));
            // 逐招过程只放在 battle，当前搭配与候选的报价使用相同的摘要结构。
            var quote = next.duel() == null ? next : estimate(t.targetCode);
            result.put("hunt", quote);
            var comparisons = new LinkedHashMap<String,HuntRound>();
            for (String name : s.arts.keySet()) {
                if (!r.c.path("arts").path(name).has("grade")) continue;
                comparisons.put(name, name.equals(r.methodName) ? quote
                        : new Hunting(new Methods(r).preview(name)).estimate(t.targetCode));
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
        var further = affordable(supply, next);
        int guards = pendingGuard(t.targetCode);
        if (guards > 0 && further.compareTo(BigInteger.valueOf(guards)) > 0) {
            // 药效耗尽后可能需要更多补给，甚至无法获胜。按当前搭配另试一次无盾战斗。
            var left = supply.subtract(BigInteger.valueOf(next.costCenti()).multiply(BigInteger.valueOf(guards)));
            var normal = plan(t.targetCode, null, false, r.rating(), false);
            further = BigInteger.valueOf(guards).add(affordable(left, normal));
        }
        result.put("maxRounds", r.same(t) && rounds == 0 ? "0" : further.add(BigInteger.valueOf(rounds)).toString());
        if (round.winnable() && !available(round)) missing.add(r.material("回血丹", pills(round)));
    }

    private static BigInteger affordable(BigInteger supply, HuntRound round) {
        return round.winnable() ? supply.divide(BigInteger.valueOf(round.costCenti())) : BigInteger.ZERO;
    }

    Map<String,Object> secretDetails(String code, HuntRound round) {
        var zone = r.c.path("secrets").path(code);
        String material = zone.path("material").asText("");
        String reward = zone.path("reward").asText("");
        var data = new LinkedHashMap<String,Object>();
        for (String key : List.of("area", "layer", "enemy", "requirement", "material", "reward")) {
            data.put(key, zone.path(key).asText(""));
        }
        var target = r.c.path("breakthrough").path(zone.path("targetRealm").asText());
        data.put("required", zone.has("minimumPower") ? target.path("sealCount").asInt()
                : target.path("inputs").path(material).asInt());
        if (r.c.has("combatRating")) {
            for (String key : List.of("gear", "setName", "targetRealm")) data.put(key, zone.path(key).asText(""));
            for (String key : List.of("gearChancePpm", "gearPity", "minimumPower", "essence")) {
                data.put(key, zone.path(key).asInt());
            }
            data.put("gearMisses", s.secretMisses.getOrDefault(zone.path("gear").asText(), 0));
            data.put("lockReason", r.secretLock(zone));
            if (zone.has("recommendedPower")) {
                var gear = r.rating();
                data.put("recommendedPower", zone.path("recommendedPower").asInt());
                data.put("effectivePower", gear.power(zone.path("weights")));
                data.put("efficiencyPpm", gear.efficiency(zone));
            }
        }
        if (round.pages() != null) data.put("pages", round.pages());
        data.put("periodMs", round.periodMs());
        data.put("costCenti", round.costCenti());
        data.put("chancePpm", zone.path("chancePpm").asInt());
        data.put("pity", zone.path("pity").asInt());
        data.put("misses", s.secretMisses.getOrDefault(reward, 0));
        return data;
    }

    private void equipmentDrop(String code, JsonNode zone) {
        var set = r.c.path("gearSets").path(zone.path("setName").asText());
        String item = zone.path("gear").asText("");
        boolean targeted = !item.isEmpty();
        int attempt = s.secretMisses.getOrDefault(item, 0) + 1;
        if (!targeted) r.give("炼器精华", zone.path("essence").asLong(), 0, true);
        if ((!targeted || attempt < zone.path("gearPity").asInt()) && !hit("gear:" + code, zone.path("gearChancePpm").asLong())) {
            if (targeted) s.secretMisses.put(item, attempt);
            return;
        }
        var a = s.activity;
        if (targeted) s.secretMisses.remove(item);
        else {
            var pieces = set.path("items");
            int slot = (int) (r.draw.roll(a.seed, a.eventNo, "slot:" + code) * (long) pieces.size() / PPM);
            item = pieces.get(slot).asText();
        }
        long draw = r.draw.roll(a.seed, a.eventNo, "quality:" + code);
        int index = 0;
        for (var weight : set.path("qualityPpm")) {
            draw -= weight.asLong();
            if (draw < 0) {
                r.give(item, 1, index, true);
                return;
            }
            index++;
        }
        throw new IllegalStateException("套装品质概率不完整");
    }

    private void explore(String code) {
        var zone = r.c.path("secrets").path(code);
        if (zone.has("material")) r.give(zone.path("material").asText(), 1, 0, true);
        // 旧档在途轮尚未开启装备判定，跨版本结轮不能补抽。
        if (s.activity.huntRound.gearRoll()) equipmentDrop(code, zone);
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
        if (!round.winnable()) throw new IllegalStateException("未获胜的战斗不能结轮");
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
        if (round.duel() != null && round.duel().openingShield() > 0) {
            if (s.guardRounds <= 0) throw new IllegalStateException("战斗缺少已锁定的护心轮数");
            s.guardRounds--;
            r.gain("消耗-护心轮数", new Fraction(-1));
        }
        a.roundNo++;
        if (round.duel() != null) {
            s.lastBattle = new DuelReport.Completed(s.settledAtMs, round.periodMs(), round.costCenti(), round.duel());
        }
        if (r.c.has("book")) s.kills.merge(a.targetCode, 1L, Math::addExact);
        a.eventNo++;
        if (round.pages() != null) round.pages().forEach((item, drop) -> {
            int amount = s.kills.get(a.targetCode) % drop.interval() == 0 ? 1 : 0;
            if (hit("page:" + item, drop.chancePpm())) amount++;
            if (amount > 0) r.give(item, amount, 0, true);
        });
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
            if (round.extraSkills() != null) for (String code : round.extraSkills())
                practice(code, round.periodMs(), "skillXpPerMinutePpm");
            r.clamp();
        }
        a.huntRound = plan(a.targetCode);
    }

    private void practice(String name, long periodMs, String rate) {
        var xp = new Fraction(periodMs, 60_000L * PPM).mul(r.c.path(rate).asLong());
        r.gain("实战经验-" + name, r.artExperience(r.c.path("arts").path(name), s.arts.get(name),
                xp.mul(PPM + s.activity.huntRound.practicePpm()).div(PPM)));
    }

    private boolean hit(String key, long probability) {
        var a = s.activity;
        return probability >= PPM || probability > 0 && r.draw.roll(a.seed, a.eventNo, key) < probability;
    }
}
