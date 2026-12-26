package com.rogerproject.fishminer.gamedata;

import com.fasterxml.jackson.databind.JsonNode;
import com.rogerproject.fishminer.settlement.domain.Alchemy;
import com.rogerproject.fishminer.settlement.domain.CollectionBook;
import com.rogerproject.fishminer.settlement.domain.Garden;
import com.rogerproject.fishminer.settlement.domain.Market;

import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 只校验当前开放范围，不让模拟专用材料进入玩家存档。 */
final class GameConfigValidator {
    private static final int ONE = 1_000_000;
    private static final Set<String> GATHER = Set.of("采药", "挖矿");
    private static final Set<String> CRAFT = Set.of("炼丹", "材料加工", "炼器");
    private static final List<String> QUALITY_NAMES = List.of("普通", "优良", "稀有", "史诗", "传说");

    private GameConfigValidator() {}

    static void check(JsonNode root) {
        checkCharacter(root);
        if (Set.of("test-v23", "test-v24", "test-v25", "test-v26").contains(root.path("version").asText())) DuelConfigValidator.check(root);
        else require(!root.has("duel"), "历史版本不支持回合战");
        if (Set.of("test-v12", "test-v13", "test-v14", "test-v15", "test-v16", "test-v17", "test-v18", "test-v19", "test-v20", "test-v21", "test-v22", "test-v23", "test-v24", "test-v25", "test-v26").contains(root.path("version").asText())) {
            Market.validate(root);
            Garden.validate(root);
            CollectionBook.validate(root);
        }
        if (difficulty(root)) checkDifficulty(object(root, "productionDifficulty"));
        checkEquipment(root);
        var items = object(root, "items");
        var tools = object(root.path("base"), "tools");
        var reachable = new HashSet<String>();
        for (var skill : List.of("采药", "挖矿", "炼丹", "材料加工", "炼器")) {
            String tool = tools.path(skill).asText();
            var definition = items.path(tool);
            require("工具".equals(definition.path("category").asText())
                    && skill.equals(definition.path("slot").asText())
                    && definition.path("level").asInt() == 1, "初始工具 " + skill);
            reachable.add(tool);
        }
        var gathering = object(root, "gathering");
        var recipes = object(root, "recipes");
        for (var task : gathering.properties()) {
            var resource = task.getValue();
            checkTask(task.getKey(), resource, items, GATHER);
            require(resource.path("inputs").isEmpty(), "采集原料 " + task.getKey());
            if (resource.path("level").asInt() == 1 || difficulty(root)) {
                reachable.add(task.getKey());
            }
        }
        for (var task : recipes.properties()) {
            var recipe = task.getValue();
            String code = task.getKey(), output = recipe.path("item").asText();
            require(!gathering.has(code), "采集与配方重名 " + code);
            if (!code.equals(output)) {
                require(difficulty(root) && code.startsWith(output + "·") && recipes.has(output)
                        && recipes.path(output).path("item").asText().equals(output)
                        && recipes.path(output).path("skill").equals(recipe.path("skill")), "配方成品 " + code);
            }
            checkTask(output, recipe, items, CRAFT);
            require(!recipe.path("inputs").isEmpty(), "制造原料 " + task.getKey());
        }
        // 仅沿必得且不依赖战斗的路线推导，不能用稀有掉落或互相依赖的配方证明自给。
        expand(recipes, reachable, Set.of());
        var breakthrough = object(root, "breakthrough");
        if (hasMasterRealm(root)) {
            require(breakthrough.size() == (secretVersion(root) ? 4 : 2), "突破目标数量");
            checkTarget(breakthrough, "斗者", "聚气散", Set.of("凝血草"), reachable);
            checkTarget(breakthrough, "斗师", "筑基丹", Set.of("聚灵草", "铁锭"), reachable);
        } else require(reachable.contains(breakthrough.path("item").asText()), "首破材料不可达");
        require(reachable.containsAll(Set.of("铁剑", "回血丹", "聚灵丹")), "基础生产路线不可达");
        if (hasMasterRealm(root) || "test-v5".equals(root.path("version").asText())) checkForge(root, reachable);
        checkCombat(root, items, reachable);
        var trainable = new HashSet<String>();
        for (var recipe : recipes) {
            if (recipe.path("level").asInt() == 1 && recipe.path("inputs").properties().stream()
                    .allMatch(e -> reachable.contains(e.getKey()))) {
                trainable.add(recipe.path("skill").asText());
            }
        }
        expand(recipes, reachable, trainable);
        if (hasMasterRealm(root)) {
            require(reachable.contains("聚气散"), "聚气散不可达");
            // 魔核只用于可选辅助药，不能把随机掉落当成必需材料的自给路线。
            require(root.at("/monsters/灰狼/drops/一阶魔核").asInt() > 0, "筑基丹魔核不可达");
            var optional = new HashSet<>(reachable);
            optional.add("一阶魔核");
            var pill = object(recipes, "筑基丹");
            require("炼丹".equals(pill.path("skill").asText()) && trainable.contains("炼丹")
                    && pill.path("inputs").has("一阶魔核")
                    && pill.path("inputs").properties().stream().allMatch(e -> optional.contains(e.getKey())),
                    "筑基丹不可达");
            probabilities(object(items, "筑基丹"), "value");
            reachable.add("筑基丹");
            if (secretVersion(root)) {
                expand(recipes, reachable, trainable);
                checkSecrets(root, reachable);
            }
        } else require(reachable.contains(breakthrough.path("pill").asText()), "辅助丹药不可达");
        for (var entry : recipes.properties()) {
            var recipe = entry.getValue();
            require(reachable.contains(recipe.path("item").asText())
                    && (!difficulty(root) || recipe.path("inputs").properties().stream().allMatch(e ->
                        reachable.contains(e.getKey()) || ("筑基丹".equals(entry.getKey()) && "一阶魔核".equals(e.getKey()))
                        || ("凝血精华·百年".equals(entry.getKey()) && "百年凝血草".equals(e.getKey())))),
                    "配方不可达 " + entry.getKey());
        }
        if (difficulty(root)) checkProduction(root);
        if (Set.of("test-v25", "test-v26").contains(root.path("version").asText())) Alchemy.validate(root);
        else require(!root.has("alchemy"), "历史版本不支持自配方");
    }

    private static void checkSecrets(JsonNode root, Set<String> reachable) {
        var zones = object(root, "secrets");
        var items = root.path("items");
        var targets = root.path("breakthrough");
        var materials = new HashSet<String>();
        var rewards = new HashSet<String>();
        boolean gear = root.has("combatRating");
        require(zones.size() == (gear ? 13 : 9), "秘境层数");
        if (gear) checkTrials(root, zones);
        for (var entry : zones.properties()) {
            var zone = entry.getValue();
            String layer = zone.path("layer").asText();
            require(entry.getKey().equals(zone.path("area").asText() + "·" + layer)
                    && !zone.path("enemy").asText().isBlank(), "秘境目标");
            if (gear && !Set.of("外围", "内域", "核心").contains(layer)) continue;
            int stage = switch (layer) {
                case "外围" -> 8;
                case "内域" -> 9;
                case "核心" -> 11;
                default -> throw new IllegalStateException("秘境层级");
            };
            range(zone, "minStageIndex", stage, stage);
            require(zone.path("requireFull").isBoolean() && zone.path("requireFull").asBoolean() == (stage != 9),
                    "秘境开启");
            positive(zone, "periodMs", "attack", "referenceAttack", "referenceHp", "minSupply");
            range(zone, "minPeriodMs", 1, zone.path("periodMs").asInt());
            if (stage != 9) {
                String item = zone.path("material").asText();
                String realm = stage == 8 ? "大斗师" : "斗灵";
                require(materials.add(item) && items.has(item) && realm.equals(zone.path("targetRealm").asText())
                        && targets.path(realm).path("inputs").has(item), "秘境必得材料");
            } else require(!zone.has("material"), "内域不出破境材料");
            if (stage != 8) {
                String reward = zone.path("reward").asText();
                var item = object(items, reward);
                require(rewards.add(reward) && Set.of("attack", "defense", "maxHp").contains(
                        item.path("temperStat").asText()), "淬体奖励");
                positive(item, "limit", "value");
                positive(zone, "pity");
                range(zone, "chancePpm", 1, ONE);
            } else require(!zone.has("reward"), "外围不出淬体物");
        }
        require(rewards.size() == 6 && materials.size() == 6, "秘境奖励数");
        checkTarget(targets, "大斗师", "凝元丹", Set.of("赤炎精华", "玄岩精华", "青木精华"), materials);
        checkTarget(targets, "斗灵", "融灵丹", Set.of("地火灵晶", "玄岩灵晶", "青木灵晶"), materials);
        for (String realm : List.of("大斗师", "斗灵")) {
            var target = targets.path(realm);
            String pill = target.path("pill").asText();
            require(reachable.contains(pill) && items.has(target.path("crystal").asText()), "破境物品");
            probabilities(items.path(pill), "value");
        }
    }

    private static void checkTrials(JsonNode root, JsonNode zones) {
        var rating = root.path("combatRating");
        int x = 0, y = 0;
        var curve = rating.path("curve");
        require(curve.isArray() && curve.size() >= 2, "秘境效率曲线");
        for (var point : curve) {
            require(point.size() == 2 && point.path(0).isInt() && point.path(1).isInt()
                    && point.get(0).asInt() > x && point.get(1).asInt() > y, "效率须递增");
            x = point.get(0).asInt();
            y = point.get(1).asInt();
        }
        require(curve.get(0).get(1).asInt() == ONE / 4 && y == 2 * ONE, "秘境效率上下限");
        var gear = object(object(root, "gearSets"), "三元玄灵");
        require(gear.path("items").size() == 6 && gear.path("bonuses").size() == 3, "套装数量");
        int step = 2;
        for (var bonus : gear.path("bonuses")) {
            range(bonus, "pieces", step, step);
            switch (step) {
                case 2 -> positive(bonus, "attack");
                case 4 -> positive(bonus, "defense", "maxHp");
                case 6 -> positive(bonus, "power");
            }
            step += 2;
        }
        var weights = gear.path("qualityPpm");
        var costs = gear.path("promoteCost");
        var refunds = gear.path("essence");
        require(weights.size() == 5 && costs.size() == 4 && refunds.size() == 5, "套装经济档位");
        long sum = 0;
        for (int i = 0; i < 5; i++) {
            require(weights.path(i).isInt() && weights.path(i).asInt() > 0
                    && refunds.path(i).isInt() && refunds.get(i).asInt() > 0, "套装品质");
            sum += weights.get(i).asLong();
            if (i > 0) {
                long delta = refunds.get(i).asLong() - refunds.get(i - 1).asLong();
                require(delta > 0 && costs.path(i - 1).isInt() && costs.get(i - 1).asLong() > delta, "套装升品套利");
            }
        }
        require(sum == ONE, "套装品质概率");
        var pieces = new HashSet<String>();
        var slots = new HashSet<String>();
        for (var value : gear.path("items")) {
            String name = value.asText();
            var item = object(root.path("items"), name);
            require("三元玄灵".equals(item.path("setName").asText()) && "装备".equals(item.path("category").asText())
                    && item.path("tier").asInt() == 4 && !root.path("recipes").has(name)
                    && slots.add(item.path("slot").asText()) && pieces.add(name), "套装部位与来源");
        }
        var seal = root.at("/breakthrough/斗灵");
        positive(seal, "sealCount");
        require("三元试炼印记".equals(seal.path("seal").asText()) && root.path("items").has("三元试炼印记")
                && !root.at("/breakthrough/大斗师").has("seal"), "试炼印记");
        var layers = new HashSet<>(Set.of("熔岩深谷", "石林遗迹", "灵雾森林"));
        int bosses = 0;
        for (var z : zones) {
            String layer = z.path("layer").asText();
            if ("外围".equals(layer)) {
                require(!z.has("recommendedPower") && !z.has("gearChancePpm") && !z.has("minimumPower"), "保留外围");
                continue;
            }
            positive(z, "recommendedPower", "periodMs", "attack", "referenceHp", "minSupply");
            require(z.path("weights").size() == 3, "战力权重");
            for (var w : z.path("weights")) require(w.isInt() && w.asInt() > 0, "战力权重");
            if ("核心".equals(layer)) {
                require(!z.has("gearChancePpm") && !z.has("minimumPower"), "核心奖励");
                continue;
            }
            require("三元玄灵".equals(z.path("setName").asText()), "秘境套装");
            range(z, "gearChancePpm", 1, ONE);
            if (z.has("minimumPower")) {
                bosses++;
                positive(z, "minimumPower", "essence");
                range(z, "minStageIndex", 11, 11);
                require(z.path("requireFull").asBoolean() && !z.has("gear") && !z.has("reward")
                        && "斗灵".equals(z.path("targetRealm").asText())
                        && seal.path("seal").equals(z.path("material")), "试炼解锁与掉落");
            } else {
                range(z, "minStageIndex", 9, 9);
                positive(z, "gearPity");
                require(z.path("requireFull").isBoolean() && !z.path("requireFull").asBoolean() && !z.has("material")
                        && (layer.equals("内域") || layers.remove(layer) && !z.has("reward"))
                        && pieces.remove(z.path("gear").asText()), "定向装备来源");
            }
        }
        require(bosses == 1 && pieces.isEmpty() && layers.isEmpty(), "套装与试炼不可达");
    }

    private static boolean secretVersion(JsonNode root) {
        return Set.of("test-v10", "test-v11", "test-v12", "test-v13", "test-v14", "test-v15", "test-v16", "test-v17", "test-v18", "test-v19", "test-v20", "test-v21", "test-v22", "test-v23", "test-v24", "test-v25", "test-v26").contains(root.path("version").asText());
    }

    private static boolean difficulty(JsonNode root) {
        return secretVersion(root) || "test-v9".equals(root.path("version").asText());
    }

    private static boolean plateau(JsonNode root) {
        return difficulty(root) || "test-v8".equals(root.path("version").asText());
    }

    private static boolean hasMasterRealm(JsonNode root) {
        return plateau(root) || Set.of("test-v6", "test-v7").contains(root.path("version").asText());
    }

    private static void checkTarget(JsonNode targets, String name, String pill, Set<String> materials,
                                    Set<String> reachable) {
        var target = object(targets, name);
        var inputs = object(target, "inputs");
        require(pill.equals(target.path("pill").asText()), name + "辅助丹药");
        require(inputs.size() == materials.size() && reachable.containsAll(materials), name + "材料不可达");
        for (String material : materials) positive(inputs, material);
        probabilities(target, "successPpm", "lossPpm", "pityPpm");
    }

    private static void expand(JsonNode recipes, Set<String> reachable, Set<String> trainable) {
        int before;
        do {
            before = reachable.size();
            for (var recipe : recipes) {
                if (recipe.path("level").asInt() > 1 && !trainable.contains(recipe.path("skill").asText())) {
                    continue;
                }
                if (recipe.path("inputs").properties().stream().allMatch(e -> reachable.contains(e.getKey()))) {
                    reachable.add(recipe.path("item").asText());
                }
            }
        } while (reachable.size() != before);
    }

    private static void checkCharacter(JsonNode root) {
        if (hasMasterRealm(root) || Set.of("test-v4", "test-v5").contains(root.path("version").asText())) checkGrowth(root);
        var stages = root.path("stages");
        require(stages.isArray() && stages.size() == (secretVersion(root) ? 15 : hasMasterRealm(root) ? 9 : 6), "阶段数量");
        for (int i = 0; i < stages.size(); i++) {
            var stage = stages.get(i);
            require(List.of("斗之气", "斗者", "斗师", "大斗师", "斗灵").get(i / 3).equals(stage.path("realm").asText())
                    && List.of("前期", "中期", "后期").get(i % 3).equals(stage.path("stage").asText()), "阶段 " + i);
            positive(stage, "required", "rate", "maxHp", "maxQi", "attack", "defense");
        }
        var base = object(root, "base");
        positive(base, "attackIntervalMs");
        range(base, "critMultiplierPpm", ONE, Integer.MAX_VALUE);
        probabilities(base, "critChancePpm", "dodgePpm");
        var talents = object(base, "talents");
        require(talents.size() == 5, "天赋数量");
        for (var name : List.of("根骨", "悟性", "资质", "福缘", "灵魂力")) {
            range(talents, name, 10, 30);
        }
        var breakthrough = object(root, "breakthrough");
        if (!hasMasterRealm(root)) {
            positive(breakthrough, "quantity");
            probabilities(breakthrough, "successPpm", "lossPpm", "pityPpm");
        }
        var arts = object(root, "arts");
        probabilities(object(arts, "纳气诀"), "bonusPpm", "perLevelPpm");
        var skill = object(arts, "碎石掌");
        positive(skill, "multiplierPpm", "perLevelPpm");
        if (roundHunt(root)) {
            range(skill, "cost", 0, 0);
            range(skill, "cooldownMs", 0, 0);
        } else positive(skill, "cost", "cooldownMs");
        if (roundHunt(root) || arts.size() != 2 || root.path("version").asText().equals("test-v2")) checkMethods(root, arts);
    }

    private static boolean roundHunt(JsonNode root) {
        return hasMasterRealm(root) || Set.of("test-v3", "test-v4", "test-v5").contains(root.path("version").asText());
    }

    private static void checkGrowth(JsonNode root) {
        var g = object(root, "growth");
        positive(root.at("/items/聚灵丹"), "tier", "value");
        positive(g, "powerCap", "toxicityPerPill", "toxicityLimit", "detoxPerMinute", "refinePerMinute");
        probabilities(g, "powerBonusPpm");
        var steps = g.path("steps");
        require(steps.isArray() && !steps.isEmpty(), "经脉节点");
        int at = -1, last = 0, tier = 0;
        for (var step : steps) {
            at = range(step, "atPct", at + 1, at < 0 ? 0 : 99);
            last = range(step, "meridianPpm", last, ONE);
            tier = range(step, "tier", tier, tier + 1);
        }
        require(tier > 0, "平台节点");
        int level = 0, bonus = 0;
        require(g.path("methods").isArray() && !g.path("methods").isEmpty(), "功法节点");
        for (var row : g.path("methods")) {
            level = range(row, "level", level + 1, 10);
            bonus = range(row, "bonusPpm", bonus + 1, ONE);
        }
        int above = 0, factor = ONE;
        require(g.path("toxicity").isArray() && !g.path("toxicity").isEmpty(), "丹毒节点");
        for (var row : g.path("toxicity")) {
            above = range(row, "above", above + 1, g.path("toxicityLimit").asInt());
            factor = range(row, "factorPpm", 1, factor - 1);
        }
    }

    private static void checkInheritance(JsonNode root, JsonNode arts) {
        var tiers = root.path("inheritance");
        require(tiers.isArray() && tiers.size() == 4, "传承档位");
        int ratio = 0;
        for (int i = 0; i < tiers.size(); i++) {
            int level = List.of(3, 5, 7, 10).get(i);
            range(tiers.get(i), "level", level, level);
            ratio = range(tiers.get(i), "ratioPpm", ratio + 1, ONE - 1);
        }
        var styles = new HashSet<String>();
        for (var entry : arts.properties()) {
            var def = entry.getValue();
            if (def.has("slot") && root.has("artCurves")) continue;
            if (entry.getKey().equals("碎石掌")) {
                require(!def.has("insight"), "斗技不能提供感悟");
                continue;
            }
            var insight = object(def, "insight");
            require(Set.of("cultivation", "attack", "defense", "maxHp", "speedPpm", "coreBonusPpm")
                    .contains(insight.path("stat").asText()), entry.getKey() + "感悟属性");
            range(insight, "bonusPpm", 1, ONE);
            if (def.has("prerequisite")) {
                var pre = object(arts, def.path("prerequisite").asText());
                String style = def.path("style").asText();
                if (style.equals(pre.path("style").asText())) {
                    require((styles.add(style) || root.has("artCurves")) && def.path("requiredLevel").asInt() == 3, "传承前置");
                } else require(entry.getKey().equals("聚元诀") && "纳气诀".equals(def.path("prerequisite").asText()),
                        "跨流派前置");
            }
        }
        require(styles.equals(Set.of("烈焰","磐石","长生","疾风","雷霆","归元")), "同流派传承");
    }

    private static void checkSlots(JsonNode root, JsonNode arts, int count) {
        var slots = new HashMap<String,Integer>();
        for (String grade : List.of("玄阶低级", "玄阶中级", "玄阶高级")) {
            var curve = root.path("artCurves").path(grade);
            require(curve.isArray() && curve.size() == 9, grade);
            for (var xp : curve) require(xp.isInt() && xp.asInt() > 0, grade);
        }
        var gates = Map.of("SKILL", 0, "DEFENSE", 3, "MOVE", 6, "SECRET", 9);
        for (var e : arts.properties()) {
            var def = e.getValue();
            if (!def.has("slot")) continue;
            String slot = def.path("slot").asText();
            require(gates.containsKey(slot), "斗技槽位");
            slots.merge(slot, 1, Integer::sum);
            range(def, "stage", gates.get(slot), 14);
            if (slot.equals("SKILL")) positive(def, "multiplierPpm", "perLevelPpm");
            require(def.path("inputs").isObject() && def.path("effects").isObject(), "斗技参数");
            for (var item : def.path("inputs").properties()) {
                require(root.path("items").has(item.getKey()), "斗技材料");
                positive(def.path("inputs"), item.getKey());
            }
            for (var effect : def.path("effects").properties()) {
                require(Set.of("attack","defense","maxHp","speedPpm","savingPpm","efficiencyPpm","reduction",
                        "practicePpm","coreBonusPpm","gearBonusPpm","rewardPpm").contains(effect.getKey()), "斗技效果");
                range(def.path("effects"), effect.getKey(), -400000, ONE);
            }
        }
        require(slots.equals(count == 37 ? Map.of("SKILL",16,"DEFENSE",8)
                : Map.of("SKILL",16,"DEFENSE",8,"MOVE",8,"SECRET",8)), "斗技数量");
        if (Set.of("test-v20", "test-v21", "test-v22", "test-v23", "test-v24", "test-v25", "test-v26").contains(root.path("version").asText())) {
            for (var zone : object(root, "pageDrops").properties()) {
                require(root.path("monsters").has(zone.getKey()) || root.path("secrets").has(zone.getKey()), "残页来源");
                for (var page : zone.getValue().properties()) {
                    require(root.path("items").has(page.getKey()), "残页");
                    positive(page.getValue(), "interval");
                    probabilities(page.getValue(), "chancePpm");
                }
            }
        }
    }

    private static void checkMethods(JsonNode root, JsonNode arts) {
        int expected = switch (root.path("version").asText()) {
            case "test-v18" -> 37;
            case "test-v19", "test-v20", "test-v21", "test-v22", "test-v23", "test-v24", "test-v25", "test-v26" -> 71;
            default -> 14;
        };
        if (expected > 14) checkSlots(root, arts, expected);
        require(arts.size() == expected, "功法及斗技数量");
        if (plateau(root)) {
            var curve = root.path("artXp");
            require(curve.isArray() && curve.size() == 9, "功法门槛");
            for (var threshold : curve) {
                require(threshold.isIntegralNumber() && threshold.canConvertToInt() && threshold.asInt() > 0, "功法经验");
            }
            positive(root, "methodXpPerMinutePpm", "skillXpPerMinutePpm");
        }
        if (plateau(root) || "test-v7".equals(root.path("version").asText())) checkInheritance(root, arts);
        else require(!root.has("inheritance"), "历史配置不支持传承");
        var skill = arts.path("碎石掌");
        for (var entry : arts.properties()) {
            String name = entry.getKey();
            if (name.equals("碎石掌") || expected > 14 && entry.getValue().has("slot")) continue;
            var def = entry.getValue();
            for (String key : List.of("grade", "element", "style", "description")) {
                require(!def.path(key).asText().isBlank(), name + key);
            }
            int stage = range(def, "stage", 0, root.path("stages").size() - 1);
            probabilities(def, "bonusPpm", "perLevelPpm");
            if (def.has("requiredKills")) positive(def, "requiredKills");
            if (def.has("prerequisite")) {
                var pre = object(arts, def.path("prerequisite").asText());
                require(pre.has("grade") && pre.path("stage").asInt() < stage, name + "前置功法");
                range(def, "requiredLevel", 1, 10);
            }
            if (!name.equals("纳气诀")) {
                var inputs = object(def, "inputs");
                for (var input : inputs.properties()) {
                    require(root.path("items").has(input.getKey()), name + "材料");
                    positive(inputs, input.getKey());
                }
            }
            for (var stat : object(def, "stats").properties()) {
                require((roundHunt(root) ? Set.of("maxHp","maxQi","attack","defense","speedPpm")
                        : Set.of("maxHp","maxQi","attack","defense","skill","critChancePpm","dodgePpm"))
                        .contains(stat.getKey()), name + "属性");
                probabilities(stat.getValue(), "base", "step");
            }
            var passive = object(def, "passive");
            for (var p : passive.properties()) {
                String key = p.getKey();
                if (roundHunt(root)) {
                    if (key.equals("reduction")) positive(passive, key);
                    else {
                        require(Set.of("speedPpm","savingPpm","efficiencyPpm","extraHidePpm",
                                "coreBonusPpm","gearBonusPpm","rewardPpm").contains(key), name + "狩猎被动");
                        if (expected > 14 && Set.of("coreBonusPpm", "efficiencyPpm").contains(key)) range(passive, key, 0, 2 * ONE);
                        else probabilities(passive, key);
                    }
                    continue;
                }
                switch (key) {
                    case "costReduction" -> range(passive, key, 1, skill.path("cost").asInt() - 1);
                    case "cooldownReductionMs" -> range(passive, key, 1, skill.path("cooldownMs").asInt() - 1);
                    case "reduction" -> positive(passive, key);
                    case "critMultiplierPpm", "killHealPpm", "drainPpm", "firePpm", "reflectPpm",
                            "rewardPpm", "followChancePpm", "followMultiplierPpm" -> probabilities(passive, key);
                    default -> throw new IllegalStateException("未知功法被动 " + key);
                }
            }
            require(passive.has("followChancePpm") == passive.has("followMultiplierPpm"), name + "追击");
        }
    }

    private static void checkForge(JsonNode root, Set<String> reachable) {
        require("材料".equals(root.at("/items/炼器精华/category").asText()), "炼器精华");
        var basic = root.has("combatRating") ? List.of("铁剑", "铁甲", "狼牙坠", "铁盔", "铁戒", "铁靴")
                : List.of("铁剑", "铁甲", "狼牙坠");
        for (String code : basic) {
            var recipe = root.path("recipes").path(code);
            require(reachable.contains(code) && "炼器".equals(recipe.path("skill").asText())
                    && code.equals(recipe.path("item").asText()) && recipe.path("quantity").asInt() == 1
                    && recipe.path("successPpm").asInt() == ONE, "基础炼器 " + code);
        }
        var qualities = root.path("qualities");
        for (int i = 0; i < qualities.size(); i++) {
            var q = qualities.get(i);
            positive(q, "essence");
            if (i == qualities.size() - 1) {
                require(!q.has("promoteCost"), "传说不能继续升品");
                break;
            }
            positive(q, "promoteCost");
            long increase = qualities.get(i + 1).path("essence").asLong() - q.path("essence").asLong();
            require(increase > 0 && q.path("promoteCost").asLong() > increase, "升品与分解差额");
        }
        if (plateau(root)) require(!root.has("enhancePerLevelPpm"), "新版仅按强化等级查表");
        else range(root, "enhancePerLevelPpm", 1, ONE);
        int bonus = 0;
        var steps = root.path("enhancements");
        require(steps.isArray() && steps.size() == 5, "强化上限");
        int level = 0;
        for (var step : steps) {
            positive(step, "cost");
            if (plateau(root)) bonus = range(step, "bonusPpm", bonus + 1, ONE);
            level = range(step, "forgeLevel", level + 1, 100);
        }
    }

    private static void checkEquipment(JsonNode root) {
        var qualities = root.path("qualities");
        require(qualities.isArray() && qualities.size() == QUALITY_NAMES.size(), "品质档位");
        int sum = 0;
        for (int i = 0; i < qualities.size(); i++) {
            var quality = qualities.get(i);
            require(QUALITY_NAMES.get(i).equals(quality.path("name").asText()), "品质顺序");
            positive(quality, "multiplierPpm");
            sum += range(quality, "probabilityPpm", 0, ONE);
        }
        require(sum == ONE, "品质概率之和");
        var items = object(root, "items");
        boolean six = Set.of("test-v11", "test-v12", "test-v13", "test-v14", "test-v15", "test-v16", "test-v17", "test-v18", "test-v19", "test-v20", "test-v21", "test-v22", "test-v23", "test-v24", "test-v25", "test-v26").contains(root.path("version").asText());
        var slots = six ? Set.of("武器", "护甲", "头盔", "战靴", "戒指", "项链") : Set.of("武器", "护甲", "饰品");
        if (six) {
            var rating = object(root, "combatRating");
            positive(rating, "helmetHp", "ringSkillPpm", "neckEfficiencyPpm", "attackWeight", "defenseWeight", "hpWeight");
            Set<String> configured = new HashSet<>();
            rating.path("slots").forEach(slot -> require(configured.add(slot.asText()), "重复装备部位"));
            require(configured.equals(slots), "六部位");
        }
        for (var entry : items.properties()) {
            require(!entry.getKey().isBlank(), "物品编号");
            var item = entry.getValue();
            switch (item.path("category").asText()) {
                case "消耗品" -> positive(item, "tier", "value");
                case "装备" -> {
                    positive(item, "tier", "value");
                    require(slots.contains(item.path("slot").asText()), "装备部位");
                    require(six && "战靴".equals(item.path("slot").asText())
                            ? "exploreSpeed".equals(item.path("stat").asText())
                            : Set.of("attack", "defense", "maxHp").contains(item.path("stat").asText()), "装备属性");
                }
                case "工具" -> {
                    positive(item, "tier", "level");
                    probabilities(item, "speedPpm", "successPpm");
                    require(root.path("base").path("tools").has(item.path("slot").asText()), "工具归属技能");
                }
                case "材料" -> { }
                default -> throw new IllegalStateException("未知物品分类 " + entry.getKey());
            }
        }
        if (plateau(root)) {
            var fruit = object(items, "悟道果");
            require("消耗品".equals(fruit.path("category").asText()), "悟道果分类");
            range(fruit, "tier", 2, 2);
            positive(fruit, "durationMs");
            range(fruit, "value", ONE + 1, Integer.MAX_VALUE);
        }
        positive(items.path("凝神丹"), "durationMs");
        for (String pill : List.of("凝神丹", "聚气散")) {
            probabilities(items.path(pill), "value");
        }
    }

    private static void checkCombat(JsonNode root, JsonNode items, Set<String> reachable) {
        var combat = object(root, "combat");
        range(combat, "hpThresholdPct", 0, 99);
        range(combat, "qiThresholdPct", 0, 99);
        require(combat.path("stopOnMissing").isBoolean(), "缺药停战");
        positive(combat, "cooldownMs");
        var monsters = object(root, "monsters");
        require(monsters.has("灰狼"), "首战目标");
        if (plateau(root)) {
            require(monsters.size() == 3 && monsters.has("通灵猿") && monsters.has("噬铁兽"), "魔兽山脉");
        }
        for (var entry : monsters.properties()) {
            var monster = entry.getValue();
            boolean wolf = "灰狼".equals(entry.getKey());
            if (plateau(root)) {
                int min = wolf ? 0 : 6;
                range(monster, "minStageIndex", min, min);
                require("魔兽山脉".equals(monster.path("map").asText()), "魔兽地图");
                if ("通灵猿".equals(entry.getKey())) positive(monster.path("drops"), "悟道果");
                else require(!monster.path("drops").has("悟道果"), "悟道果来源");
            }
            if (roundHunt(root)) {
                positive(monster, "periodMs", "referenceAttack", "referenceHp", "minSupply");
                range(monster, "minPeriodMs", 1, monster.path("periodMs").asInt());
                if (!plateau(root) || wolf) require(monster.path("drops").path("魔兽皮").asInt() == ONE, "基础魔兽皮");
            }
            positive(monster, "attack", "cultivation");
            if (!plateau(root)) {
                positive(monster, "hp", "defense", "attackIntervalMs", "respawnMs");
                range(monster, "qi", 0, Integer.MAX_VALUE);
                probabilities(monster, "critChancePpm", "dodgePpm");
            }
            var drops = object(monster, "drops");
            for (var drop : drops.properties()) {
                require(items.has(drop.getKey()), "掉落引用 " + drop.getKey());
                if (range(drops, drop.getKey(), 0, ONE) == ONE) {
                    reachable.add(drop.getKey());
                }
            }
        }
    }

    private static void checkDifficulty(JsonNode table) {
        var levels = table.path("levels");
        require(levels.isArray() && levels.size() == 11 && levels.get(0).asInt() == 1
                && levels.get(10).asInt() == 100, "事项等级范围");
        int previous = 0;
        for (var level : levels) {
            require(level.isInt() && level.intValue() > previous, "事项等级顺序");
            previous = level.intValue();
        }
        var speed = table.path("speedPpm");
        require(speed.isArray() && speed.size() == levels.size() && speed.get(0).asInt() == 0, "跨阶速度档位");
        previous = -1;
        for (var value : speed) {
            require(value.isInt() && value.intValue() > previous && value.intValue() <= 59 * ONE, "跨阶速度");
            previous = value.intValue();
        }
        var rates = table.path("skillXpPpm");
        require(rates.isArray() && rates.size() == 6 && rates.get(0).asInt() == ONE && rates.get(5).asInt() == 0, "技能经验档位");
        previous = ONE + 1;
        for (var rate : rates) {
            require(rate.isInt() && rate.intValue() >= 0 && rate.intValue() < previous, "技能经验倍率");
            previous = rate.intValue();
        }
    }

    private static void checkProduction(JsonNode root) {
        var tasks = root.path("recipes");
        var materials = new HashSet<String>();
        root.path("gathering").fieldNames().forEachRemaining(materials::add);
        expand(tasks, materials, CRAFT);
        for (int tier = 1; tier <= 5; tier++) {
            int start = root.at("/productionDifficulty/levels/" + (tier - 1)).asInt();
            int end = root.at("/productionDifficulty/levels/" + tier).asInt();
            for (var skill : List.of("采药", "挖矿", "材料加工", "炼器", "炼丹")) {
                var group = GATHER.contains(skill) ? root.path("gathering") : tasks;
                long count = group.properties().stream().map(java.util.Map.Entry::getValue)
                        .filter(task -> skill.equals(task.path("skill").asText()) && task.path("level").asInt() >= start
                                && task.path("level").asInt() < end && !task.path("scroll").asBoolean()
                                && task.path("inputs").properties().stream().allMatch(e -> materials.contains(e.getKey())))
                        .count();
                require(count >= (GATHER.contains(skill) ? 3 : 1), "缺少可自给事项 " + skill + tier);
            }
        }
        for (var entry : root.path("items").properties()) {
            var item = entry.getValue();
            if (!item.has("supply") && !item.has("toxicity")) continue;
            String code = entry.getKey();
            require("消耗品".equals(item.path("category").asText())
                    && item.has("toxicity") != item.has("supply"), "高级丹药 " + code);
            if (item.has("toxicity")) {
                positive(item, "toxicity");
                range(item, "value", 1, root.at("/growth/powerCap").asInt());
            } else require(item.path("supply").isBoolean() && item.path("supply").asBoolean(), "补给丹 " + code);
            for (var key : List.of(code, code + "·进阶")) {
                var task = object(tasks, key);
                require("炼丹".equals(task.path("skill").asText()) && task.path("item").asText().equals(code)
                        && task.path("inputs").properties().stream().allMatch(e -> materials.contains(e.getKey())),
                        "丹方不可自给 " + key);
            }
        }
    }

    private static void checkTask(String code, JsonNode task, JsonNode items, Set<String> skills) {
        require(skills.contains(task.path("skill").asText()), "技能 " + code);
        require(items.has(code) && code.equals(task.path("item").asText()), "成品引用 " + code);
        range(task, "level", 1, 100);
        positive(task, "periodMs", "quantity", "skillXp", "masteryXp", "successPpm");
        probabilities(task, "successPpm", "extraPpm", "rarePpm");
        if (task.has("rareItem") || task.path("rarePpm").asInt() > 0) {
            require(items.has(task.path("rareItem").asText()), "稀有引用 " + code);
        }
        var inputs = task.path("inputs");
        require(inputs.isObject(), "原料表 " + code);
        for (var entry : inputs.properties()) {
            require(items.has(entry.getKey()), "原料引用 " + entry.getKey());
            positive(inputs, entry.getKey());
        }
    }

    private static JsonNode object(JsonNode node, String name) {
        var value = node.path(name);
        require(value.isObject() && !value.isEmpty(), name);
        return value;
    }

    private static void probabilities(JsonNode node, String... fields) {
        for (var field : fields) {
            range(node, field, 0, ONE);
        }
    }

    private static void positive(JsonNode node, String... fields) {
        for (var field : fields) {
            range(node, field, 1, Integer.MAX_VALUE);
        }
    }

    private static int range(JsonNode node, String field, int min, int max) {
        var value = node.path(field);
        require(value.isIntegralNumber() && value.canConvertToInt()
                && value.intValue() >= min && value.intValue() <= max, field);
        return value.intValue();
    }

    private static void require(boolean valid, String context) {
        if (!valid) {
            throw new IllegalStateException("配置校验失败 " + context);
        }
    }
}
