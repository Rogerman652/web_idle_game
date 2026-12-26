package com.rogerproject.fishminer.settlement.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.rogerproject.fishminer.settlement.domain.*;

import java.util.*;

/** Explicit projection: a save contains private seeds, attempt fingerprints and ownership IDs. */
final class GameView {
    private final GameState state;
    private final GameEngine engine;
    private final JsonNode config;

    GameView(GameState state, GameEngine engine, JsonNode config) {
        engine.initializeProgress(state);
        this.state = state;
        this.engine = engine;
        this.config = config;
    }

    Map<String,Object> snapshot(boolean testClockEnabled) {
        var stage = config.path("stages").get(state.stageIndex);
        var end = config.path("stages").get(state.stageIndex / 3 * 3 + 2);
        var monster = config.path("monsters").path("灰狼").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) monster).put("name", "灰狼");
        var result = fields(
            "characterId", state.characterId, "worldCode", "default", "name", state.name,
            "stateVersion", Long.toString(state.stateVersion), "settledAtMs", state.settledAtMs,
            "realm", stage.path("realm").asText(), "stage", stage.path("stage").asText(),
            "attributes", engine.attributes(state), "talents", state.talents,
            "hunt", engine.hunt(state), "supplyCenti", state.supplyCenti,
            "pillCenti", config.at("/items/回血丹/value").asLong() * 100,
            "methodCatalog", engine.methodCatalog(state), "wolfKills", Long.toString(state.wolfKills),
            "equippedMethod", state.equippedMethod, "equippedSkill", state.equippedSkills.get("SKILL"),
            "tools", state.inventory.stream().filter(i -> i.slot != null && "工具".equals(category(i)))
                .map(i -> i.itemCode).toList(),
            "activity", activity(), "defaultActivity", state.defaultActivity, "availableActivities", options(),
            "skills", levels(state.skills, false, false), "arts", levels(state.arts, true, false),
            "masteries", levels(state.mastery, false, true), "inventory", inventory(),
            "reserveCap", Long.toString(end.path("required").asLong() / 5),
            "failures", state.failures, "buffUntilMs", deadline(state.buffUntilMs),
            "stopReason", reason(), "monster", monster,
            "combatSettings", fields("hpThresholdPct", state.hpThresholdPct, "qiThresholdPct", state.qiThresholdPct,
                "stopOnMissing", state.stopOnMissing, "skillReadyAtMs", deadline(state.skillReadyAtMs),
                "medicineReadyAtMs", deadline(state.potionReadyAtMs)));
        result.putAll(engine.estate(state));
        if (config.has("alchemy")) result.put("alchemy", engine.alchemy(state));
        if (state.lastBattle != null) result.put("lastBattle", state.lastBattle);
        if (config.has("artCurves")) result.put("equippedSkills", state.equippedSkills);
        if (config.has("skillCaps")) result.put("skillCaps", config.path("skillCaps"));
        if (testClockEnabled) {
            int speed = state.testClock == null ? 1 : state.testClock.speed();
            result.put("testSpeedPpm", speed * CharacterClock.PPM_SCALE);
        }
        if (config.has("artXp")) {
            result.put("studyBoostMs", state.studyBoostMs.decimal());
            result.put("studyXpPerMinute", engine.studyXpPerMinute(state));
        }
        if (config.has("secrets")) {
            var tempering = new LinkedHashMap<String,Object>();
            config.path("items").properties().forEach(entry -> {
                var item = entry.getValue();
                if (item.has("temperStat")) tempering.put(entry.getKey(), fields(
                        "stat", item.path("temperStat").asText(), "value", item.path("value").asInt(),
                        "limit", item.path("limit").asInt(), "used", state.temperUses.getOrDefault(entry.getKey(), 0)));
            });
            result.put("tempering", tempering);
        }
        if (config.has("enhancements")) result.put("slotEnhancements", Map.copyOf(state.slotEnhancements));
        if (config.has("inheritance")) result.put("insights", engine.insights(state));
        return result;
    }

    private Long deadline(long ms) {
        return ms > state.settledAtMs ? ms : null;
    }

    private String reason() {
        for (var segment : state.segments.reversed()) {
            if (segment.stopReason != null) return segment.stopReason;
        }
        return null;
    }

    private Map<String,Object> activity() {
        var a = state.activity;
        if (a == null) return null;
        Map<String,Object> preview = a.huntRound == null ? engine.currentPreview(state) : Map.of();
        var period = a.huntRound != null ? a.huntRound.periodMs()
                : preview.getOrDefault("periodMs", 0);
        var combat = "HUNTING".equals(a.type)
            ? fields("enemyHp", a.enemyHp, "enemyQi", 0, "playerNextAtMs", a.nextPlayerAtMs,
                "enemyNextAtMs", a.nextEnemyAtMs, "respawnAtMs", deadline(a.respawnAtMs),
                "kills", Long.toString(a.kills))
            : null;
        var result = fields("activityId", a.activityId, "type", a.type, "targetCode", a.targetCode,
            "startedAtMs", a.startedAtMs, "progressPpm", a.progress.mul(1_000_000).floor(),
            "periodMs", period, "roundNo", Long.toString(a.roundNo),
            "gains", gains(a.gains), "combat", combat, "huntRound", a.huntRound);
        if (a.formula != null) result.put("formula", a.formula);
        if (preview.containsKey("alchemy")) {
            result.put("inputs", preview.get("inputs"));
            result.put("maxRounds", preview.get("maxRounds"));
        }
        return result;
    }

    private List<Map<String,Object>> options() {
        List<Map<String,Object>> result = new ArrayList<>();
        result.add(option("CULTIVATION", null, JsonNodeFactory.instance.objectNode()));
        var groups = Map.of("arts", "STUDY", "gathering", "GATHERING", "recipes", "CRAFTING", "monsters", "HUNTING", "secrets", "SECRET");
        for (var name : List.of("arts", "gathering", "recipes", "monsters", "secrets")) {
            for (var entry : config.path(name).properties()) {
                if (name.equals("arts") && !state.arts.containsKey(entry.getKey())) continue;
                result.add(option(groups.get(name), entry.getKey(), entry.getValue()));
            }
        }
        for (var entry : config.at("/commerce/routes").properties()) {
            result.add(option("TRADE", entry.getKey(), entry.getValue()));
        }
        return result;
    }

    private Map<String,Object> option(String type, String key, JsonNode definition) {
        String skill = definition.path("skill").asText("");
        int level = definition.path("level").asInt(1);
        boolean unlocked = skill.isEmpty() || state.skills.getOrDefault(skill, new GameState.Progress()).level >= level;
        var option = fields("type", type, "targetCode", key, "skill", skill, "level", level,
            "periodMs", definition.path("periodMs").asLong(), "quantity", definition.path("quantity").asInt(),
            "inputs", definition.has("inputs") ? definition.get("inputs") : Map.of(),
            "rareItem", definition.path("rareItem").textValue(), "unlocked", unlocked);
        if ("GATHERING".equals(type) || "CRAFTING".equals(type)) {
            option.putAll(engine.productionSummary(state, new GameState.Target(type, key)));
        }
        if (definition.has("minStageIndex")) {
            int min = definition.path("minStageIndex").asInt();
            option.put("minStageIndex", min);
            option.put("unlocked", state.stageIndex >= min);
        }
        if ("SECRET".equals(type)) option.putAll(engine.secretSummary(state, new GameState.Target(type, key)));
        if ("HUNTING".equals(type) && config.has("duel")) option.put("duelSummary", engine.huntSummary(state, key));
        return option;
    }

    private Map<String,Object> levels(Map<String,GameState.Progress> source, boolean art, boolean mastery) {
        var result = new LinkedHashMap<String,Object>();
        source.forEach((name, p) -> {
            boolean gather = mastery ? config.path("gathering").has(name) : name.equals("采药") || name.equals("挖矿");
            long required = art ? Progression.artRequired(config, config.path("arts").path(name), p.level)
                    : Progression.requiredXp(false, gather, mastery, p.level);
            var row = fields("level", p.level, "xp", p.xp.decimal(), "requiredXp", Long.toString(required));
            if (art) {
                var def = config.path("arts").get(name);
                int step = def.path("perLevelPpm").asInt();
                int base = def.path("bonusPpm").asInt(def.path("multiplierPpm").asInt());
                int current = base + step * (p.level - 1);
                row.put("effectPpm", current);
                row.put("nextEffectPpm", required == 0 ? current : current + step);
                row.put("cost", def.path("cost").asInt());
                row.put("cooldownMs", def.path("cooldownMs").asLong());
                if (name.equals(state.equippedSkills.get("SKILL"))) {
                    var skill = engine.skill(state);
                    row.putAll(skill);
                    row.put("nextEffectPpm", skill.get("effectPpm") + (required == 0 ? 0 : step));
                }
            }
            result.put(name, row);
        });
        return result;
    }

    private String category(GameState.Stack item) {
        return config.path("items").path(item.itemCode).path("category").asText();
    }

    private List<Map<String,Object>> inventory() {
        return state.inventory.stream().sorted(Comparator.comparing((GameState.Stack i) -> i.itemCode)
            .thenComparing(i -> i.stackId)).map(i -> {
            var def = config.path("items").path(i.itemCode);
            return fields("stackId", i.stackId, "itemCode", i.itemCode, "name", i.itemCode,
                "category", category(i), "quantity", Long.toString(i.quantity), "slot", i.slot,
                "equipSlot", def.path("slot").textValue(), "setName", def.path("setName").textValue(), "quality", i.quality, "stat", i.stat,
                "value", i.stat == null ? def.path("value").asLong() : i.value,
                "tier", def.path("tier").asInt(), "speedPpm", def.path("speedPpm").asInt(),
                "successPpm", def.path("successPpm").asInt());
        }).toList();
    }

    Map<String,Object> inventoryPage(JsonNode args) {
        String category = args.path("category").asText(""), name = args.path("name").asText("");
        int size = args.path("size").asInt(20), page = args.path("page").asInt(1);
        var rows = inventory().stream()
            .filter(i -> category.isEmpty() || category.equals(i.get("category")))
            .filter(i -> i.get("name").toString().contains(name)).toList();
        int start = (int) Math.min((long) (page - 1) * size, rows.size());
        return fields("items", rows.subList(start, Math.min(rows.size(), start + size)),
            "total", rows.size(), "page", page, "size", size);
    }

    void syncDetails(Map<String,Object> data, JsonNode args, boolean resume) {
        var a = state.activity;
        boolean fighting = a != null && "HUNTING".equals(a.type);
        long latest = fighting ? a.eventSeq : 0;
        long cursor = args.path("afterEventSeq").asLong(0);
        boolean reset = resume || !fighting || !a.activityId.toString().equals(args.path("activityId").textValue())
            || cursor > latest || (cursor < latest && (a.events.isEmpty() || cursor < a.events.getFirst().seq() - 1));
        data.put("eventSeq", Long.toString(latest));
        data.put("resetEvents", reset);
        data.put("events", reset ? List.of() : a.events.stream().filter(e -> e.seq() > cursor)
            .map(e -> fields("seq", Long.toString(e.seq()), "atMs", e.atMs(), "text", e.message())).toList());
        Map<String,Fraction> totals = new TreeMap<>();
        for (var segment : state.segments) {
            segment.gains.forEach((key, amount) -> totals.merge(key, amount, Fraction::add));
        }
        data.put("gains", gains(totals));
        data.put("stopReason", reason());
    }

    private static Map<String,String> gains(Map<String,Fraction> values) {
        var result = new LinkedHashMap<String,String>();
        values.forEach((key, amount) -> result.put(key, amount.decimal()));
        return result;
    }

    private static Map<String,Object> fields(Object... pairs) {
        var map = new LinkedHashMap<String,Object>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }
}
