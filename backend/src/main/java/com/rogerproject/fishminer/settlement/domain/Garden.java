package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.rogerproject.fishminer.settlement.domain.Rules.invalid;
import static com.rogerproject.fishminer.settlement.domain.Rules.rejected;

public final class Garden {
    private static final String FIELD = "灵田", ROOM = "修炼室", WELL = "聚灵井";
    private static final Set<String> BUILDINGS = Set.of(FIELD, ROOM, WELL);

    public record Building(String name, int level, int nextPrice) {}
    public record Crop(String item, int level, int cost, int minutes, int quantity) {}
    public record View(String coins, int herbalLevel, int fieldCount, int cultivationPpmPerLevel,
                       List<Building> buildings, List<Crop> crops, Map<String, Plot> plots) {}

    private Garden() {}

    public static void validate(JsonNode c) {
        var config = c.path("garden");
        var prices = config.path("prices");
        if (!prices.isObject() || prices.size() != BUILDINGS.size()
                || !positive(config.path("baseYield"), 10000)
                || !positive(config.path("cultivationPpmPerLevel"), Rules.PPM))
            throw new IllegalStateException("洞府配置无效");
        for (String name : BUILDINGS) {
            var levels = prices.path(name);
            if (!levels.isArray() || levels.isEmpty() || levels.size() > 100)
                throw new IllegalStateException("洞府建筑等级无效 " + name);
            for (var price : levels) {
                if (!positive(price, Integer.MAX_VALUE)) throw new IllegalStateException("洞府升级价格无效 " + name);
            }
        }
        for (var row : c.path("gathering").properties()) {
            if (!isHerb(row.getValue())) continue;
            String key = row.getKey();
            var tier = c.path("items").path(key).path("tier");
            var seed = config.path("tiers").path(tier.asText());
            if (!key.equals(row.getValue().path("item").asText()) || key.contains(":")
                    || !positive(tier, Integer.MAX_VALUE) || !positive(seed.path("cost"), Integer.MAX_VALUE)
                    || !positive(seed.path("minutes"), Integer.MAX_VALUE))
                throw new IllegalStateException("灵田种苗配置无效 " + key);
        }
    }

    private static boolean positive(JsonNode n, int max) {
        return n.isIntegralNumber() && n.canConvertToInt() && n.asInt() > 0 && n.asInt() <= max;
    }

    private static boolean isHerb(JsonNode task) {
        return "采药".equals(task.path("skill").asText());
    }

    static long cultivationPpm(Rules r) {
        return r.c.path("garden").path("cultivationPpmPerLevel").asLong() * r.s.buildings.getOrDefault(ROOM, 0);
    }

    private static int fields(Rules r) {
        return 1 + r.s.buildings.getOrDefault(FIELD, 0);
    }

    private static Crop crop(Rules r, String item) {
        var task = r.c.path("gathering").path(item);
        if (!isHerb(task)) throw invalid();
        var garden = r.c.path("garden");
        var tier = garden.path("tiers").path(r.item(item).path("tier").asText());
        return new Crop(item, task.path("level").asInt(), tier.path("cost").asInt(), tier.path("minutes").asInt(),
                garden.path("baseYield").asInt() + r.s.buildings.getOrDefault(WELL, 0));
    }

    static View view(Rules r) {
        var config = r.c.path("garden");
        var buildings = new ArrayList<Building>();
        for (var entry : config.path("prices").properties()) {
            int level = r.s.buildings.getOrDefault(entry.getKey(), 0);
            buildings.add(new Building(entry.getKey(), level, entry.getValue().path(level).asInt()));
        }
        var crops = new ArrayList<Crop>();
        for (var task : r.c.path("gathering").properties()) {
            if (isHerb(task.getValue())) crops.add(crop(r, task.getKey()));
        }
        return new View(Long.toString(r.s.coins), r.s.skills.get("采药").level, fields(r),
                config.path("cultivationPpmPerLevel").asInt(), buildings, crops, Map.copyOf(r.s.plots));
    }

    static void act(Rules r, String action, String target, long quantity) {
        if (!r.c.has("garden") || quantity != 1 || target == null) throw invalid();
        int cut = target.indexOf(':');
        if (cut <= 0 || cut == target.length() - 1) throw invalid();
        String key = target.substring(0, cut);
        String value = target.substring(cut + 1);
        if ("garden.upgrade".equals(action)) {
            upgrade(r, key, value);
            return;
        }
        if (!key.matches("[1-9][0-9]{0,2}") || Integer.parseInt(key) > fields(r)) throw invalid();
        switch (action) {
            case "garden.plant" -> plant(r, key, value);
            case "garden.harvest" -> harvest(r, key, value);
            default -> throw invalid();
        }
    }

    private static void pay(GameState s, int cost) {
        if (s.coins < cost) throw rejected("金币不足，还差 " + (cost - s.coins) + " 金币");
        s.coins -= cost;
    }

    private static void upgrade(Rules r, String name, String value) {
        if (!BUILDINGS.contains(name)) throw invalid();
        int level = r.s.buildings.getOrDefault(name, 0);
        var prices = r.c.path("garden").path("prices").path(name);
        if (level >= prices.size()) throw rejected(name + "已满级");
        if (!Integer.toString(level + 1).equals(value)) throw rejected("建筑等级已变化，请重新确认");
        pay(r.s, prices.get(level).asInt());
        r.s.buildings.put(name, level + 1);
    }

    private static void plant(Rules r, String field, String item) {
        if (r.s.plots.containsKey(field)) throw rejected("该地块已有作物");
        var crop = crop(r, item);
        if (r.s.skills.get("采药").level < crop.level()) throw rejected("需要采药 Lv." + crop.level());
        long planted = r.s.settledAtMs;
        long ready = Math.addExact(planted, crop.minutes() * 60_000L);
        pay(r.s, crop.cost());
        r.s.plots.put(field, new Plot(item, planted, ready, crop.quantity()));
    }

    private static void harvest(Rules r, String field, String planted) {
        var plot = r.s.plots.get(field);
        if (plot == null || !Long.toString(plot.plantedAtMs()).equals(planted))
            throw rejected("该批药材已收获，请查看当前地块");
        if (r.s.settledAtMs < plot.readyAtMs()) throw rejected("药材尚未成熟");
        if (Long.MAX_VALUE - r.owned(plot.item()) < plot.quantity()) throw rejected("背包数量超出上限");
        // 手动领取走背包和发现记录，不写入同时运行的主挂机收益。
        if (Long.MAX_VALUE - r.owned(plot.item()) < plot.quantity()
                || Long.MAX_VALUE - r.s.discoveries.getOrDefault(plot.item(), 0L) < plot.quantity())
            throw rejected("药材数量超出上限");
        r.give(plot.item(), plot.quantity(), 0, false);
        r.s.plots.remove(field);
    }
}
