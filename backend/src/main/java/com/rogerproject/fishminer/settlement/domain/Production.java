package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** One completed gathering or manufacturing round, using bonuses before the award. */
final class Production {
    final Rules r;
    final GameState s;
    final JsonNode def, tool, inputs;
    final String skill, code;
    final boolean gather, alchemy, forge, upgrade;
    final int mastery, level;
    private final int skillTier, difficultyTier, tierSpeedPpm, skillXpPpm;

    Production(Rules r, Target t) {
        this.r = r;
        s = r.s;
        code = t.targetCode;
        gather = t.type.equals("GATHERING");
        def = r.recipe(t);
        inputs = r.inputs(t);
        skill = def.path("skill").asText();
        alchemy = "炼丹".equals(skill);
        forge = "炼器".equals(skill);
        upgrade = forge && ToolUpgrade.isTool(r, def);
        Stack st = r.equipped(skill);
        tool = r.item(st == null ? "" : st.itemCode);
        mastery = s.mastery.getOrDefault(code, new Progress()).level;
        level = s.skills.getOrDefault(skill, new Progress()).level;
        // 以本轮开始结算前的等级为准，升级只影响下一轮。旧配置没有阶差表。
        var table = r.c.path("productionDifficulty");
        var levels = table.path("levels");
        skillTier = tier(levels, level);
        difficultyTier = tier(levels, def.path("level").asInt());
        int gap = Math.max(0, skillTier - difficultyTier);
        if (table.isMissingNode()) {
            tierSpeedPpm = 0;
            skillXpPpm = PPM;
            return;
        }
        tierSpeedPpm = table.path("speedPpm").get(gap).asInt();
        var rates = table.path("skillXpPpm");
        int index = Math.min(gap, rates.size() - 1);
        // 最高可自给阶保留上一档经验，避免因其他技能等级不足而无路可升。
        if (index == rates.size() - 1 && tier(levels, r.trainableLevel(skill)) <= difficultyTier) index--;
        skillXpPpm = rates.get(index).asInt();
    }

    private static int tier(JsonNode levels, int level) {
        int rank = 0;
        while (rank < levels.size() && level >= levels.get(rank).intValue()) rank++;
        return rank;
    }

    private int masterySpeed() {
        int speed = 0;
        if (mastery >= 10) speed += 50_000;
        if (gather && mastery >= 50 || forge && mastery >= 75) speed += 100_000;
        if (alchemy && mastery >= 90) speed += 150_000;
        return speed;
    }

    Fraction period() {
        long speed = tool.path("speedPpm").asLong() + masterySpeed() + tierSpeedPpm + Market.speedPpm(r, skill);
        return new Fraction(def.path("periodMs").asLong() * PPM, PPM + speed);
    }

    int saving() {
        return gather || upgrade ? 0 : Math.min(500_000, def.path("savingPpm").asInt()
                + (mastery >= 25 ? 50_000 : 0) + tool.path("savingPpm").asInt());
    }

    int extra() {
        if (upgrade) return 0;
        int n = def.path("extraPpm").asInt();
        if (gather && mastery >= 25) n += 50_000;
        if (!forge && mastery >= 75) n += 100_000;
        return Math.min(n, PPM);
    }

    int rare() {
        int bonus = r.talent("福缘") + (mastery >= 90 ? 20 : 0);
        return (int) Math.min(PPM, def.path("rarePpm").asLong() * (100 + bonus) / 100);
    }

    int success() {
        if (!alchemy) return PPM;
        int bonus = Math.min(50, Math.max(0, level - def.path("level").asInt())) * 1000;
        bonus += tool.path("successPpm").asInt() + r.talent("灵魂力") * 5000;
        if (mastery >= 50) bonus += 50_000;
        return Math.min(PPM, def.path("successPpm").asInt() + bonus);
    }

    private void describeDifficulty(Map<String,Object> out) {
        if (skillTier == 0) return;
        var remaining = remainingPills(r, def);
        if (remaining != null) out.put("remainingPills", remaining);
        out.put("itemCode", def.path("item").asText());
        out.put("difficultyTier", difficultyTier);
        out.put("skillTier", skillTier);
        out.put("tierSpeedPpm", tierSpeedPpm);
        out.put("skillXpPpm", skillXpPpm);
    }

    void preview(Map<String,Object> out, List<Map<String,String>> missing) {
        describeDifficulty(out);
        out.put("periodMs", period().ceil());
        out.put("successPpm", success());
        out.put("extraPpm", extra());
        out.put("rarePpm", rare());
        out.put("savingPpm", saving());
        String itemCode = def.path("item").asText();
        if ("装备".equals(r.item(itemCode).path("category").asText())) {
            out.put("qualityPpm", distribution());
            Map<String,Object> details = new LinkedHashMap<>();
            for (var quality : r.c.path("qualities")) {
                long value = r.qualityValue(r.item(itemCode), quality);
                details.put(quality.path("name").asText(), r.c.has("enhancements")
                        ? Map.of("value", value, "essence", quality.path("essence").asLong(1))
                        : Map.of("value", value));
            }
            out.put("qualityDetails", details);
        }
        var rewards = rewards(itemCode);
        out.put("masteryRewards", rewards);
        out.put("nextReward", rewards.stream().filter(it -> it.level > mastery)
                .map(it -> "Lv." + it.level + " " + it.effect).findFirst().orElse("已解锁全部奖励"));
        out.put("masterySpeedPpm", masterySpeed());
        out.put("baseQuantity", baseQuantity());
        if (out.containsKey("remainingPills")) out.put("maxOutput", capped(baseQuantity() * (extra() > 0 ? 2 : 1)));
        out.put("effect", effect(r, itemCode));
        if (!gather) out.put("maxRounds", maxRounds(missing));
    }

    Map<String,Object> summary() {
        String itemCode = def.path("item").asText();
        var item = r.item(itemCode);
        Map<String,Object> out = new LinkedHashMap<>();
        describeDifficulty(out);
        out.put("actualPeriodMs", period().ceil());
        out.put("successPpm", success());
        out.put("maxRounds", gather ? null : maxRounds(null));
        out.put("effect", effect(r, itemCode));
        if (upgrade) {
            out.put("itemCode", itemCode);
            out.put("toolUpgrade", ToolUpgrade.describe(r, item));
            out.put("unlocked", level >= def.path("level").asInt() && ToolUpgrade.reason(r, def).isEmpty());
        }
        out.put("category", item.path("category").asText());
        out.put("slot", item.path("slot").asText(""));
        out.put("tier", item.path("tier").asInt());
        return out;
    }

    private String maxRounds(List<Map<String,String>> missing) {
        long max = maxRounds(r, inputs, missing);
        return upgrade ? null : Long.toString(max);
    }

    static long maxRounds(Rules r, JsonNode inputs, List<Map<String,String>> missing) {
        long max = Long.MAX_VALUE;
        var entries = inputs.fields();
        while (entries.hasNext()) {
            var e = entries.next();
            long n = e.getValue().asLong();
            if (missing != null && r.owned(e.getKey()) < n) missing.add(r.material(e.getKey(), n));
            max = Math.min(max, r.owned(e.getKey()) / n);
        }
        return max;
    }

    static String effect(Rules r, String itemCode) {
        var item = r.item(itemCode);
        long value = item.path("value").asLong();
        String bonus = new Fraction(value, 10_000).decimal();
        if (item.path("detox").asBoolean()) return "消退 " + value + " 点丹毒，最低降至 0";
        if (item.has("guardRounds")) return "接下来 " + item.path("guardRounds").asInt()
                + " 场战斗首回合护盾 +" + value + "，最多累积 " + item.path("guardLimit").asInt() + " 场";
        if (item.has("temperStat")) return "永久提升基础" + ("maxHp".equals(item.path("temperStat").asText())
                ? "生命上限" : "斗气上限") + " " + value + " 点，终身限服 " + item.path("limit").asInt() + " 颗";
        if (item.path("supply").asBoolean()) return "背包主动转入 " + value + " 点狩猎补给，不自动消耗";
        if (item.has("toxicity")) return "药力 +" + Growth.dose(r, itemCode) + "，丹毒 +" + item.path("toxicity").asInt()
                + "，挂机修炼时炼化";
        return switch (itemCode) {
            case "回血丹" -> "恢复 " + value + " 点生命";
            case "回气丹" -> "恢复 " + value + " 点斗气";
            case "聚灵丹" -> r.c.has("growth")
                    ? "药力 +" + Growth.dose(r) + "，丹毒 +" + r.c.path("growth").path("toxicityPerPill").asInt()
                        + "，挂机修炼时炼化"
                    : "获得 " + value + " 点基础修为，境界提高后收益衰减";
            case "凝神丹" -> "修炼效率 +" + bonus + "%，持续 " + item.path("durationMs").asLong() / 60_000 + " 分钟";
            case "凝元丹" -> "突破大斗师成功率增加 " + bonus + " 个百分点";
            case "融灵丹" -> "突破斗灵成功率增加 " + bonus + " 个百分点";
            case "筑基丹" -> "突破斗师成功率增加 " + bonus + " 个百分点";
            case "聚气散" -> "突破斗者成功率增加 " + bonus + " 个百分点";
            case "铁甲" -> "基础防御 +" + value + "，按品质提高";
            case "狼牙坠" -> "基础生命上限 +" + value + "，按品质提高";
            case "铁剑" -> "基础攻击 +" + value + "，按品质提高";
            default -> {
                if (!"工具".equals(item.path("category").asText())) yield "";
                String speed = new Fraction(item.path("speedPpm").asLong(), 10_000).decimal();
                int success = item.path("successPpm").asInt();
                yield item.path("slot").asText() + "速度 +" + speed + "%"
                        + (success == 0 ? "" : "，成功率增加 " + new Fraction(success, 10_000).decimal() + " 个百分点");
            }
        };
    }

    record Reward(int level, String effect) {}

    private List<Reward> rewards(String itemCode) {
        List<Reward> result = new ArrayList<>();
        result.add(new Reward(10, "速度 +5%"));
        if (!upgrade) result.add(new Reward(25, gather ? "额外产出率 +5 个百分点" : "节省率 +5 个百分点"));
        if (gather) {
            result.add(new Reward(50, "速度 +10%"));
            result.add(new Reward(75, "额外产出率 +10 个百分点"));
            if (def.has("rareItem")) result.add(new Reward(90, "稀有掉落率相对提高 20%"));
            result.add(new Reward(100, "基础产量 +1"));
        } else if (forge) {
            boolean equipment = "装备".equals(r.item(itemCode).path("category").asText());
            if (equipment) result.add(new Reward(50, "稀有品质概率 +5 个百分点"));
            result.add(new Reward(75, "速度 +10%"));
            if (equipment) {
                result.add(new Reward(90, "稀有品质概率 +5 个百分点"));
                result.add(new Reward(100, "最低为优良品质"));
            }
        } else {
            if (alchemy) result.add(new Reward(50, "成功率 +5 个百分点"));
            result.add(new Reward(75, "双倍产出率 +10 个百分点"));
            if (alchemy) {
                result.add(new Reward(90, "速度 +15%"));
                result.add(new Reward(100, "基础产量 +1"));
            }
        }
        return result;
    }

    private long baseQuantity() {
        return def.path("quantity").asLong() + ((alchemy || gather) && mastery == 100 ? 1 : 0);
    }

    // 已服与持有共用终身上限，避免长离线继续炼制无法使用或出售的淬体丹。
    static Integer remainingPills(Rules r, JsonNode def) {
        if (!"炼丹".equals(def.path("skill").asText())) return null;
        String code = def.path("item").asText();
        var item = r.item(code);
        if (!item.has("temperStat")) return null;
        long left = item.path("limit").asInt() - r.s.temperUses.getOrDefault(code, 0) - r.owned(code);
        return (int) Math.max(0, left);
    }

    int roll(String key) { return r.draw.roll(s.activity.seed, s.activity.roundNo, key); }
    boolean hit(String key, int ppm) { return ppm >= PPM || ppm > 0 && roll(key) < ppm; }

    private Map<String,Integer> distribution() {
        var table = r.c.path("qualities");
        int normal = table.get(0).path("probabilityPpm").asInt();
        int shift = Math.min(normal, (level / 10) * 10_000 + (mastery >= 50 ? 50_000 : 0)
                + (mastery >= 90 ? 50_000 : 0) + r.talent("灵魂力") * 5000 + tool.path("qualityPpm").asInt());
        int toGreen = mastery == 100 ? normal - shift : 0;
        Map<String,Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < table.size(); i++) {
            int value = table.get(i).path("probabilityPpm").asInt();
            if (i == 0) value -= shift + toGreen;
            if (i == 1) value += toGreen;
            if (i == 2) value += shift;
            result.put(table.get(i).path("name").asText(), value);
        }
        return result;
    }

    int quality() {
        int value = roll("quality");
        int i = 0;
        for (int probability : distribution().values()) {
            value -= probability;
            if (value < 0) return i;
            i++;
        }
        throw new IllegalStateException("装备品质概率错误");
    }

    private long capped(long quantity) {
        var remaining = remainingPills(r, def);
        return remaining == null ? quantity : Math.min(remaining, quantity);
    }

    void complete() {
        if (!gather && !hit("saving", saving())) {
            inputs.fields().forEachRemaining(e -> {
                long n = e.getValue().asLong();
                r.remove(r.stack(e.getKey(), ""), n);
                r.gain("消耗-" + e.getKey(), new Fraction(-n));
            });
        } else if (!gather) {
            r.gain("节省轮次", Fraction.ONE);
        }
        boolean ok = hit("success", success());
        r.gain(ok ? "成功轮次" : "失败轮次", Fraction.ONE);
        if (ok) {
            String output = def.path("item").asText();
            long quantity = baseQuantity();
            if (!forge && hit("extra", extra())) {
                quantity += gather ? 1 : quantity;
            }
            quantity = capped(quantity);
            if (quantity > baseQuantity()) r.gain("额外产出轮次", Fraction.ONE);
            if (upgrade) ToolUpgrade.complete(r, output);
            else r.give(output, quantity, r.item(output).path("category").asText().equals("装备") ? quality() : 0, true);
            if (gather && hit("rare", rare())) r.give(def.path("rareItem").asText(), 1, 0, true);
        }
        Fraction xp = new Fraction(def.path("skillXp").asLong() * skillXpPpm, ok ? PPM : 2 * PPM);
        Fraction mxp = new Fraction(def.path("masteryXp").asLong(), ok ? 1 : 2);
        r.gain(skill + "经验", xp.sub(Rules.level(s.skills.get(skill), xp, false, gather, false)));
        if (level != s.skills.get(skill).level) r.productionLevelChanged();
        r.gain(code + "熟练度", mxp.sub(Rules.level(s.mastery.computeIfAbsent(code, k -> new Progress()),
                mxp, false, gather, true)));
    }
}
