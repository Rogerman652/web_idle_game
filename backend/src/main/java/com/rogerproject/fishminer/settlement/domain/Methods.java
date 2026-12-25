package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 装备对比与实际结算共用同一份配置和角色进度，预览不改角色。 */
final class Methods {
    private final Rules r;
    private final GameState s;
    private final JsonNode arts;

    Methods(Rules rules) {
        r = rules;
        s = r.s;
        arts = r.c.path("arts");
    }

    private record Requirements(String stage, boolean stageMet, String prerequisite, int requiredLevel,
                                int ownedLevel, int requiredKills, List<Map<String,String>> materials) {
        List<Map<String,String>> missingItems() {
            return materials.stream().filter(item -> !"0".equals(item.get("shortage"))).toList();
        }

        String rejection(long kills) {
            if (!stageMet) return "需达到" + stage;
            if (ownedLevel < requiredLevel) return "需" + prerequisite + " Lv." + requiredLevel;
            if (kills < requiredKills) return "需累计击败灰狼 " + requiredKills + " 只";
            return missingItems().isEmpty() ? "" : "学习材料不足";
        }
    }

    private Requirements requirements(JsonNode def) {
        int index = def.path("stage").asInt();
        var stage = r.c.path("stages").get(index);
        String pre = def.path("prerequisite").asText("");
        var materials = new ArrayList<Map<String,String>>();
        for (var item : def.path("inputs").properties()) {
            materials.add(r.material(item.getKey(), item.getValue().asLong()));
        }
        return new Requirements(stage.path("realm").asText() + stage.path("stage").asText(),
                s.stageIndex >= index, pre, def.path("requiredLevel").asInt(),
                s.arts.containsKey(pre) ? s.arts.get(pre).level : 0, def.path("requiredKills").asInt(), materials);
    }

    private record Inheritance(int ratioPpm, Fraction totalXp, GameState.Progress start) {
        Map<String,Object> preview(JsonNode config, JsonNode def) {
            return Map.of("ratioPpm", ratioPpm, "totalXp", totalXp.decimal(), "level", start.level,
                    "xp", start.xp.decimal(), "requiredXp", Long.toString(Progression.artRequired(config, def, start.level)));
        }
    }

    // 预览和扣料后的初始进度共用参悟的逐级扣除规则，前置功法本身不变。
    private Inheritance inheritance(JsonNode def, Requirements req) {
        if (!r.c.has("inheritance") || req.prerequisite().isEmpty()
                || !def.path("style").equals(arts.path(req.prerequisite()).path("style"))) return null;
        int ratio = 0;
        for (var tier : r.c.path("inheritance")) {
            if (req.ownedLevel() >= tier.path("level").asInt()) ratio = tier.path("ratioPpm").asInt();
        }
        var xp = new Fraction(Progression.totalArtXp(r.c, def), PPM).mul(ratio);
        var start = new GameState.Progress();
        r.artExperience(def, start, xp);
        return new Inheritance(ratio, xp, start);
    }

    private long kills(JsonNode def) {
        if (!def.has("achievement")) return s.wolfKills;
        return r.c.path("monsters").properties().stream()
                .mapToLong(e -> s.kills.getOrDefault(e.getKey(), 0L)).sum();
    }

    Rules preview(String name) {
        var def = arts.path(name);
        if (!def.has("slot")) return new Rules(s, r.c, r.draw, name);
        var slots = new TreeMap<>(s.equippedSkills);
        if (s.arts.containsKey(name)) slots.put(def.path("slot").asText(), name);
        return new Rules(s, r.c, r.draw, s.equippedMethod, slots);
    }

    // 先校验整套，再一次变更，避免中间搭配触发试炼失格。
    private void equip(String name) {
        var next = new TreeMap<>(s.equippedSkills);
        String method = s.equippedMethod;
        if (name.startsWith("搭配|") && r.c.has("skillCaps")) {
            String[] parts = name.split("[|]", -1);
            if (parts.length != 6) throw invalid();
            method = parts[1];
            next.clear();
            var keys = List.of("SKILL", "DEFENSE", "MOVE", "SECRET");
            for (int i = 0; i < keys.size(); i++) {
                if (!parts[i + 2].isEmpty()) next.put(keys.get(i), parts[i + 2]);
            }
        } else {
            var def = arts.path(name);
            if (!def.has("grade")) throw missing();
            if (def.has("slot")) next.put(def.path("slot").asText(), name);
            else method = name;
        }
        if (!s.arts.containsKey(method) || !arts.path(method).has("grade") || arts.path(method).has("slot")
                || !next.containsKey("SKILL")) throw rejected("请使用已学功法和攻击斗技");
        if (r.c.has("artCurves")) next.forEach((slot, code) -> {
            var def = arts.path(code);
            if (!s.arts.containsKey(code) || !slot.equals(def.path("slot").asText())
                    || s.stageIndex < def.path("stage").asInt()) throw rejected("斗技未学会或槽位不可用");
        });
        s.equippedMethod = method;
        s.equippedSkills = next;
        var updated = new Rules(s, r.c, r.draw);
        updated.clamp();
        if (s.activity != null && "SECRET".equals(s.activity.type)) updated.checkEnd();
    }

    void change(String name, boolean learn) {
        if (!learn) {
            equip(name);
            return;
        }
        var def = arts.path(name);
        if (!def.has("grade")) throw missing();

        if (s.arts.containsKey(name)) throw rejected(def.has("slot") ? "已学习该斗技" : "已学习该功法");
        var req = requirements(def);
        String reason = req.rejection(kills(def));
        if (!reason.isEmpty()) {
            if (def.has("achievement")) reason = "需达成山中猎手";
            throw new GameRejection("REQUIREMENT_NOT_MET", reason, Map.of("missing", req.missingItems()));
        }
        for (var item : def.path("inputs").properties()) {
            r.remove(r.stack(item.getKey(), ""), item.getValue().asLong());
        }
        var inherited = inheritance(def, req);
        s.arts.put(name, inherited == null ? new GameState.Progress() : inherited.start());
        r.checkEnd();
    }

    Map<String,Object> catalog() {
        var result = new LinkedHashMap<String,Object>();
        for (var entry : arts.properties()) {
            String name = entry.getKey();
            var def = entry.getValue();
            if (!def.has("grade")) continue;
            var req = requirements(def);
            boolean learned = s.arts.containsKey(name);
            var preview = preview(name);
            int level = learned ? s.arts.get(name).level : 1, next = Math.min(10, level + 1);
            var row = new LinkedHashMap<String,Object>();
            for (String field : List.of("grade", "element", "style")) row.put(field, def.path(field).asText());
            if (def.has("slot")) {
                row.put("slot", def.path("slot").asText());
                row.put("source", def.path("source").asText());
                row.put("effects", def.path("effects"));
                if (def.has("achievement")) row.put("kills", kills(def));
            }
            row.put("passive", def.path("description").asText());
            if (r.c.has("duel")) row.put("combatArt", BattleTactics.art(r.c, name));
            row.put("learned", learned);
            row.put("available", !learned && req.rejection(kills(def)).isEmpty());
            row.put("stage", req.stage());
            row.put("stageMet", req.stageMet());
            row.put("prerequisite", req.prerequisite());
            row.put("requiredLevel", req.requiredLevel());
            row.put("ownedLevel", req.ownedLevel());
            row.put("requiredKills", req.requiredKills());
            row.put("materials", req.materials());
            if (def.has("insight")) {
                var effect = def.path("insight");
                row.put("insight", Map.of("stat", effect.path("stat").asText(), "bonusPpm", effect.path("bonusPpm").asInt(),
                        "active", learned && level == 10));
                var inherited = learned ? null : inheritance(def, req);
                if (inherited != null) row.put("inheritance", inherited.preview(r.c, def));
            }
            long base = def.path("multiplierPpm").asLong(def.path("bonusPpm").asLong());
            long step = def.path("perLevelPpm").asLong();
            row.put("effectPpm", base + step * (level - 1));
            row.put("nextEffectPpm", base + step * (next - 1));
            row.put("bonuses", bonuses(preview, def, level));
            row.put("nextBonuses", bonuses(preview, def, next));
            row.put("after", learned ? preview.attributes() : null);
            if (r.roundHunt()) row.put("hunt", learned ? new Hunting(preview).estimate("灰狼") : null);
            row.put("skill", preview.skill());
            result.put(name, row);
        }
        return result;
    }

    private Map<String,Long> bonuses(Rules preview, JsonNode def, int level) {
        var values = new LinkedHashMap<String,Long>();
        def.path("stats").fieldNames().forEachRemaining(key -> values.put(key, preview.bonus(key, level)));
        return values;
    }
}
