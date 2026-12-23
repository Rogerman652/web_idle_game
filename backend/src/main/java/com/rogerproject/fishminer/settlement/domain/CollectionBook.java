package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 已点亮状态从不会回退的累计值和已学功法推导，查看快照无需额外写入。 */
public final class CollectionBook {
    private CollectionBook() {}

    record Entry(String name, String category, String count) {}
    record Achievement(String name, String metric, long goal, String progress, boolean unlocked) {}
    record View(List<Entry> entries, List<Achievement> achievements, String title,
                Map<String,List<String>> drops) {}

    public static void validate(JsonNode c) {
        var definitions = c.at("/book/achievements");
        if (!definitions.isObject() || definitions.isEmpty()) throw new IllegalStateException("缺少图鉴成就");
        var limits = new HashMap<String,Long>();
        for (var item : c.path("items")) limits.merge(item.path("category").asText() + "种数", 1L, Long::sum);
        long items = c.path("items").size(), arts = c.path("arts").size(), zones = c.path("secrets").size();
        limits.put("物品种数", items);
        limits.put("已学功法斗技数", arts);
        limits.put("圆满功法斗技数", arts);
        limits.put("已通秘境关数", zones);
        limits.put("击败魔兽次数", Long.MAX_VALUE);
        limits.put("图鉴点亮数", items + arts + zones + c.path("monsters").size());
        for (var definition : definitions.properties()) {
            var goal = definition.getValue().path("goal");
            String metric = definition.getValue().path("metric").asText();
            if (definition.getKey().isBlank() || !goal.isIntegralNumber() || !goal.canConvertToLong()
                    || goal.asLong() < 1 || goal.asLong() > limits.getOrDefault(metric, 0L)) {
                throw new IllegalStateException("图鉴成就配置无效 " + definition.getKey());
            }
        }
    }

    static View view(Rules r) {
        var entries = new ArrayList<Entry>();
        var metrics = new HashMap<String,Long>();
        var drops = new LinkedHashMap<String,List<String>>();
        for (var item : r.c.path("items").properties()) {
            String category = item.getValue().path("category").asText();
            long count = r.s.discoveries.getOrDefault(item.getKey(), 0L);
            entries.add(new Entry(item.getKey(), category, Long.toString(count)));
            if (count > 0) {
                metrics.merge(category + "种数", 1L, Long::sum);
                metrics.merge("物品种数", 1L, Long::sum);
            }
        }
        for (var art : r.c.path("arts").properties()) {
            var learned = r.s.arts.get(art.getKey());
            entries.add(new Entry(art.getKey(), "功法斗技", learned == null ? "0" : Integer.toString(learned.level)));
            if (learned == null) continue;
            metrics.merge("已学功法斗技数", 1L, Long::sum);
            if (Progression.artRequired(r.c, learned.level) == 0) metrics.merge("圆满功法斗技数", 1L, Long::sum);
        }
        for (var monster : r.c.path("monsters").properties()) {
            long count = r.s.kills.getOrDefault(monster.getKey(), 0L);
            entries.add(new Entry(monster.getKey(), "魔兽", Long.toString(count)));
            metrics.merge("击败魔兽次数", count, Math::addExact);
            drops.put(monster.getKey(), monster.getValue().path("drops").properties().stream()
                    .map(Map.Entry::getKey).toList());
        }
        for (var zone : r.c.path("secrets").properties()) {
            long count = r.s.kills.getOrDefault(zone.getKey(), 0L);
            entries.add(new Entry(zone.getKey(), "秘境", Long.toString(count)));
            if (count > 0) metrics.merge("已通秘境关数", 1L, Long::sum);
        }
        for (var source : r.c.path("pageDrops").properties()) {
            var items = new ArrayList<>(drops.getOrDefault(source.getKey(), List.of()));
            source.getValue().fieldNames().forEachRemaining(items::add);
            drops.put(source.getKey(), items);
        }
        metrics.put("图鉴点亮数", entries.stream().filter(e -> !"0".equals(e.count())).count());
        var achievements = new ArrayList<Achievement>();
        for (var definition : r.c.at("/book/achievements").properties()) {
            String metric = definition.getValue().path("metric").asText();
            long goal = definition.getValue().path("goal").asLong();
            long progress = metrics.getOrDefault(metric, 0L);
            achievements.add(new Achievement(definition.getKey(), metric, goal, Long.toString(progress), progress >= goal));
        }
        return new View(entries, achievements, Objects.toString(r.s.title, ""), drops);
    }

    static void act(Rules r, String action, String target, long quantity) {
        if (!r.c.has("book") || quantity != 1 || target == null || target.isBlank()) throw invalid();
        if ("book.clear".equals(action)) {
            if (!target.equals(r.s.title)) throw rejected("佩戴的称号已变化，请重新选择");
            r.s.title = "";
        } else if ("book.wear".equals(action)) {
            var achievement = view(r).achievements().stream()
                    .filter(a -> a.name().equals(target)).findFirst().orElseThrow(Rules::invalid);
            if (!achievement.unlocked()) throw rejected("尚未达成该成就");
            r.s.title = target;
        } else throw invalid();
    }
}
