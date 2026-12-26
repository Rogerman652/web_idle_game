package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import static com.rogerproject.fishminer.settlement.domain.Rules.PPM;

/** 只在开轮和预览中运行的单场战斗。无时钟、库存、随机抽取或持久化副作用。 */
final class Duel {
    private final Rules rules;
    private final JsonNode config, opponent, style;
    private final String target, enemy, styleName;
    private final long maxHp, enemyMaxHp, attack, defense, enemyAttack, initialArmor, multiplier;
    private final QiPool qi;
    private final boolean detail;
    private final int openingShield;

    private long hp, enemyHp, armor, burn;
    private int deferredQi;
    private boolean charged, sealed;

    Duel(Rules rules, String target, CombatRating gear, boolean detail, int openingShield) {
        this.rules = rules;
        this.target = target;
        this.detail = detail;
        this.openingShield = openingShield;
        config = rules.c.path("duel");
        opponent = config.path("opponents").path(target);
        JsonNode zone = rules.c.path("secrets").path(target);
        enemy = zone.path("enemy").asText(target);
        enemyAttack = (zone.isMissingNode() ? rules.c.path("monsters").path(target) : zone).path("attack").asLong();
        initialArmor = armor = opponent.path("armor").asLong();
        enemyMaxHp = enemyHp = opponent.path("hp").asLong();
        maxHp = hp = rules.stat("maxHp", gear);
        attack = rules.stat("attack", gear);
        defense = rules.stat("defense", gear);
        multiplier = rules.skill().get("effectPpm");
        var main = rules.c.path("arts").path(rules.methodName);
        styleName = main.path("style").asText();
        style = config.path("styles").path(styleName);
        var strike = config.path("moves").path(rules.slots.get("SKILL"));
        qi = new QiPool(config, style, main.path("element").asText(), strike.path("element").asText(),
                rules.stat("maxQi", gear));
    }

    DuelReport fight(List<List<String>> rotation) {
        var turns = new ArrayList<DuelReport.Turn>();
        int count = 0, limit = config.path("maxTurns").asInt();
        var pattern = opponent.path("pattern");
        while (hp > 0 && enemyHp > 0 && count < limit) {
            var actions = rotation.get(count % rotation.size());
            String intent = pattern.get(count % pattern.size()).asText();
            var turn = new Exchange(++count, intent);
            turn.resolve(actions);
            if (detail) turns.add(turn.report());
        }
        String outcome = enemyHp == 0 ? "WIN" : hp == 0 ? "DEFEAT" : "LIMIT";
        return new DuelReport(target, enemy, rules.methodName, styleName, maxHp, attack, defense, enemyMaxHp,
                enemyAttack, initialArmor, qi.draw, qi.capacity, limit, detail ? rotation : List.of(),
                outcome, count, hp, enemyHp, List.copyOf(turns), openingShield);
    }

    private static long portion(long value, JsonNode node, String key) {
        return value * node.path(key).asLong() / PPM;
    }

    /** 每回合独立的盾、下一击增幅与连招前置。跨回合状态仅由外层持有。 */
    private final class Exchange {
        private final int number;
        private final String intent;
        private final boolean enemyFirst;
        private final long incoming;
        private final List<DuelReport.Step> steps = detail ? new ArrayList<>() : List.of();
        private long shield, blocked, taken, restored, enemyRestored, enemyShield, burnDamage, boost;
        private String gathered, pool, previous = "";
        private int strikes;
        private boolean windReturned;

        Exchange(int number, String intent) {
            this.number = number;
            this.intent = intent;
            enemyFirst = intent.equals("抢攻") && !style.path("initiative").asBoolean();
            incoming = intent.equals("蓄力") ? 0 : Math.max(1, portion(enemyAttack, config.path("intents"), intent) - defense);
            enemyShield = intent.equals("岩甲") ? initialArmor : 0;
            shield = portion(defense, style, "shieldPpm") + (number == 1 ? openingShield : 0);
        }

        void resolve(List<String> actions) {
            int carried = qi.size();
            qi.add(qi.attackElement, deferredQi);
            qi.gather(qi.draw + (number > 1 ? style.path("extraDraw").asInt() : 0) - (sealed ? 1 : 0));
            if (detail) {
                pool = qi.contents();
                gathered = pool.substring(carried);
            }
            boost = charged ? config.path("focusPpm").asLong() : 0;
            charged = sealed = false;
            deferredQi = 0;
            if (enemyFirst) retaliate();
            if (hp == 0) return;
            for (String action : actions) {
                perform(action);
                if (enemyHp == 0) return;
            }
            if (strikes == 0) {
                long barrier = enemyShield;
                long damage = hit(attack - armor);
                if (detail) steps.add(new DuelReport.Step("NORMAL", "普攻", "", "", false, false,
                        damage, barrier - enemyShield, 0, "本回合未施展攻击斗技", false));
            }
            burnDamage = Math.min(enemyHp, burn);
            enemyHp -= burnDamage;
            if (enemyHp == 0) return;
            if (!enemyFirst) retaliate();
            if (hp > 0) heal(portion(maxHp, style, "healPpm"));
        }

        private void perform(String code) {
            var command = config.path("commands").path(code);
            String name = rules.slots.get(code);
            boolean innate = code.equals("BLOCK") || code.equals("FOCUS");
            if (name == null && !innate) {
                if (detail) steps.add(new DuelReport.Step(code, command.path("name").asText(), "", "",
                        false, false, 0, 0, 0, "未装备", true));
                return;
            }
            if (innate) name = command.path("name").asText();
            var move = config.path("moves").path(name);
            String element = move.path("element").asText("");
            int cost = command.path("cost").asInt();
            if (qi.size() < cost) {
                if (detail) steps.add(new DuelReport.Step(code, name, element, "", false, false, 0, 0, 0,
                        "气不足，需 " + cost + " 枚", true));
                return;
            }
            String spent = qi.spend(element, cost);
            boolean affinity = !element.isEmpty() && spent.startsWith(element);
            boolean chain = code.equals("SKILL") && qi.chains(previous, element);
            previous = element;
            long before = enemyHp, beforeHp = hp, beforeArmor = armor, beforeShield = shield;
            long beforeBurn = burn, beforeBoost = boost, barrier = enemyShield, appliedBoost = 0;
            int beforeQi = qi.size(), beforeDeferred = deferredQi;
            switch (code) {
                case "SKILL" -> appliedBoost = strike(element, affinity, chain);
                case "FOCUS" -> {
                    charged = true;
                    deferredQi++;
                }
                case "BLOCK" -> shield += portion(defense, config, "blockPpm");
                case "DEFENSE" -> shield += portion(defense, move, "shieldPpm");
                case "MOVE" -> {
                    boost += move.path("boostPpm").asLong();
                    qi.add(qi.attackElement, (affinity ? 1 : 0) + style.path("moveRefund").asInt());
                }
                case "SECRET" -> secret(move);
                default -> throw new IllegalStateException("未知出招 " + code);
            }
            if (affinity && (code.equals("DEFENSE") || code.equals("SECRET"))) {
                shield += portion(defense, config, "bonusShieldPpm");
            }
            if (detail) {
                var effects = new ArrayList<String>();
                if (code.equals("FOCUS")) effects.add("下回合蓄势");
                if (affinity && element.equals("雷") && code.equals("SKILL")) effects.add("穿甲");
                if (hp > beforeHp) effects.add("回复 " + (hp - beforeHp));
                if (hp < beforeHp) effects.add("燃血 " + (beforeHp - hp));
                if (armor < beforeArmor) effects.add("破甲 " + (beforeArmor - armor));
                if (burn > beforeBurn) effects.add("灼烧 +" + (burn - beforeBurn));
                if (shield > beforeShield) effects.add("护盾 +" + (shield - beforeShield));
                if (boost > beforeBoost) effects.add("下一击 +" + BattleTactics.pct(move, "boostPpm"));
                if (qi.size() > beforeQi) effects.add("返气 " + (qi.size() - beforeQi));
                if (deferredQi > beforeDeferred) effects.add("下回合聚气 +" + (deferredQi - beforeDeferred));
                steps.add(new DuelReport.Step(code, name, element, spent, affinity, chain, before - enemyHp,
                        barrier - enemyShield, appliedBoost, String.join(" · ", effects), false));
            }
        }

        private long strike(String element, boolean affinity, boolean chain) {
            if (++strikes == 2) boost += style.path("secondPpm").asLong();
            if (affinity) boost += config.path("affinityPpm").asLong();
            if (chain) boost += config.path("chainPpm").asLong();
            long applied = boost;
            long power = attack * multiplier * (PPM + applied) / ((long) PPM * PPM);
            hit(power - (affinity && element.equals("雷") ? 0 : armor));
            boost = 0;
            burn += portion(attack, style, "burnPpm");
            if (!affinity) return applied;
            switch (element) {
                case "火" -> burn += portion(attack, config, "firePpm");
                case "土" -> armor = Math.max(0, armor - config.path("earthBreak").asLong());
                case "木" -> heal(portion(maxHp, config, "woodPpm"));
                case "风" -> {
                    if (!windReturned) qi.add("风", 1);
                    windReturned = true;
                }
            }
            return applied;
        }

        private void secret(JsonNode move) {
            hp = Math.max(1, hp - portion(maxHp, move, "bloodPpm"));
            heal(portion(maxHp, move, "healPpm"));
            boost += move.path("boostPpm").asLong();
            deferredQi += move.path("nextQi").asInt();
            armor = Math.max(0, armor - move.path("break").asLong());
        }

        private long hit(long damage) {
            long raw = Math.max(1, damage);
            long absorbed = Math.min(raw, enemyShield);
            enemyShield -= absorbed;
            long dealt = Math.min(raw - absorbed, enemyHp);
            enemyHp -= dealt;
            return dealt;
        }

        private void heal(long amount) {
            long actual = Math.min(amount, maxHp - hp);
            restored += actual;
            hp += actual;
        }

        private void retaliate() {
            blocked = Math.min(incoming, shield);
            taken = Math.min(hp, incoming - blocked);
            hp -= taken;
            if (taken > 0 && intent.equals("封气")) sealed = true;
            if (intent.equals("噬血")) {
                enemyRestored = Math.min(enemyMaxHp - enemyHp, portion(taken, config, "drainPpm"));
                enemyHp += enemyRestored;
            }
        }

        DuelReport.Turn report() {
            return new DuelReport.Turn(number, intent, enemyFirst, incoming, gathered, pool, qi.contents(),
                    List.copyOf(steps), shield, blocked, taken, restored, enemyRestored, armor, enemyShield,
                    burnDamage, sealed, hp, enemyHp);
        }
    }
}
