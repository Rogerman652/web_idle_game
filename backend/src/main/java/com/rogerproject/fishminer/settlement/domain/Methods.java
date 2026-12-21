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
        Map<String,Object> preview(JsonNode config) {
            return Map.of("ratioPpm", ratioPpm, "totalXp", totalXp.decimal(), "level", start.level,
                    "xp", start.xp.decimal(), "requiredXp", Long.toString(Progression.artRequired(config, start.level)));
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
        var xp = new Fraction(Progression.totalArtXp(r.c), PPM).mul(ratio);
        var start = new GameState.Progress();
        r.artExperience(start, xp);
        return new Inheritance(ratio, xp, start);
    }

    void change(String name, boolean learn) {
        var def = arts.path(name);
        if (!def.has("grade")) throw missing();
        if (!learn) {
            if (!s.arts.containsKey(name)) throw rejected("尚未学习该功法");
            s.equippedMethod = name;
            var updated = new Rules(s, r.c, r.draw);
            updated.clamp();
            if (s.activity != null && "SECRET".equals(s.activity.type)) updated.checkEnd();
            return;
        }
        if (s.arts.containsKey(name)) throw rejected("已学习该功法");
        var req = requirements(def);
        String reason = req.rejection(s.wolfKills);
        if (!reason.isEmpty()) {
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
            var preview = new Rules(s, r.c, r.draw, name);
            int level = preview.methodLevel(), next = Math.min(10, level + 1);
            var row = new LinkedHashMap<String,Object>();
            for (String field : List.of("grade", "element", "style")) row.put(field, def.path(field).asText());
            row.put("passive", def.path("description").asText());
            row.put("learned", learned);
            row.put("available", !learned && req.rejection(s.wolfKills).isEmpty());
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
                if (inherited != null) row.put("inheritance", inherited.preview(r.c));
            }
            row.put("effectPpm", preview.methodBonus(level));
            row.put("nextEffectPpm", preview.methodBonus(next));
            row.put("bonuses", bonuses(preview, def, level));
            row.put("nextBonuses", bonuses(preview, def, next));
            row.put("after", learned ? preview.attributes() : null);
            if (r.roundHunt()) row.put("hunt", learned ? new Hunting(preview).plan("灰狼") : null);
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
