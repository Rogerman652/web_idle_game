package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.rogerproject.fishminer.settlement.domain.Rules.invalid;
import static com.rogerproject.fishminer.settlement.domain.Rules.rejected;

public final class Garden {
    private static final String FIELD = "灵田", ROOM = "修炼室", WELL = "聚灵井";
    private static final String PUPPET = "灵植傀儡", HARVEST = "harvest";
    private static final Set<String> BUILDINGS = Set.of(FIELD, ROOM, WELL);
    public record Automation(String mode, boolean paused) {}

    public record Building(String name, int level, int nextPrice) {}
    public record Crop(String item, int level, int cost, int minutes, int quantity) {}
    public record View(String coins, int herbalLevel, int fieldCount, int cultivationPpmPerLevel,
                       List<Building> buildings, List<Crop> crops, Map<String, Plot> plots,
                       String reserve, Map<String, Automation> auto,
                       @JsonInclude(JsonInclude.Include.NON_NULL)
                       Map<String, String> sell) {}

    private Garden() {}

    public static void validate(JsonNode c) {
        var config = c.path("garden");
        if (supportsSale(c) && config.has("baseYield") || !supportsSale(c) && !config.has("baseYield"))
            throw new IllegalStateException("灵田产量版本不匹配");
        var prices = config.path("prices");
        boolean automated = c.path("version").asText().matches("test-v(1[7-9]|2[0-6])");
        var names = automated ? Set.of(FIELD, ROOM, WELL, PUPPET) : BUILDINGS;
        if (!prices.isObject() || prices.size() != names.size()
                || automated && prices.path(PUPPET).size() != 2
                || !positive(config.path("cultivationPpmPerLevel"), Rules.PPM))
            throw new IllegalStateException("洞府配置无效");
        for (String name : names) {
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
                    || !positive(seed.path("minutes"), Integer.MAX_VALUE)
                    || supportsSale(c) && (!positive(c.at("/market/sell").path(key), Integer.MAX_VALUE)
                        || seed.path("baseYield").asLong() + prices.path(WELL).size() > c.at("/market/limit").asLong())
                    || !positive(baseYield(config, seed), 10000))
                throw new IllegalStateException("灵田种苗配置无效 " + key);
        }
    }

    private static boolean supportsSale(JsonNode config) {
        return config.path("version").asText().matches("test-v2[1-6]");
    }

    private static JsonNode baseYield(JsonNode garden, JsonNode tier) {
        // 历史配置全阶共用同一个产量，跨版补算时仍按播种时的配置读取。
        return garden.has("baseYield") ? garden.path("baseYield") : tier.path("baseYield");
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
                baseYield(garden, tier).asInt() + r.s.buildings.getOrDefault(WELL, 0));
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
        var sell = new java.util.TreeMap<String, String>();
        r.s.gardenSell.forEach((item, count) -> sell.put(item, count.toString()));
        return new View(Long.toString(r.s.coins), r.s.skills.get("采药").level, fields(r),
                config.path("cultivationPpmPerLevel").asInt(), buildings, crops, Map.copyOf(r.s.plots),
                Long.toString(r.s.gardenReserve), Map.copyOf(r.s.gardenAuto), supportsSale(r.c) ? sell : null);
    }

    private static long parseReserve(String value) {
        if (!value.matches("0|[1-9][0-9]{0,18}")) throw invalid();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            throw invalid();
        }
    }

    static void act(Rules r, String action, String target, long quantity) {
        if (!r.c.has("garden") || quantity != 1 || target == null) throw invalid();
        if ("garden.reserve".equals(action)) {
            requireLevel(r, 2);
            r.s.gardenReserve = parseReserve(target);
            return;
        }
        int cut = target.indexOf(':');
        if (cut <= 0 || cut == target.length() - 1) throw invalid();
        String key = target.substring(0, cut);
        String value = target.substring(cut + 1);
        if ("garden.sell".equals(action)) {
            if (!supportsSale(r.c)) throw invalid();
            requireLevel(r, 2);
            unlockedCrop(r, key);
            if ("off".equals(value)) r.s.gardenSell.remove(key);
            else r.s.gardenSell.put(key, parseReserve(value));
            return;
        }
        if ("garden.upgrade".equals(action)) {
            upgrade(r, key, value);
            return;
        }
        if (!key.matches("[1-9][0-9]{0,2}") || Integer.parseInt(key) > fields(r)) throw invalid();
        switch (action) {
            case "garden.auto" -> configure(r, key, value);
            case "garden.plant" -> plant(r, key, value);
            case "garden.harvest" -> harvest(r, key, value);
            default -> throw invalid();
        }
    }

    private static void upgrade(Rules r, String name, String value) {
        if (!r.c.at("/garden/prices").has(name)) throw invalid();
        int level = r.s.buildings.getOrDefault(name, 0);
        var prices = r.c.path("garden").path("prices").path(name);
        if (level >= prices.size()) throw rejected(name + "已满级");
        if (!Integer.toString(level + 1).equals(value)) throw rejected("建筑等级已变化，请重新确认");
        r.s.commerce.change(r, -prices.get(level).asLong(), "洞府 · " + name);
        r.s.buildings.put(name, level + 1);
    }

    private static void requireLevel(Rules r, int level) {
        if (!r.c.at("/garden/prices").has(PUPPET) || r.s.buildings.getOrDefault(PUPPET, 0) < level)
            throw rejected("需要灵植傀儡 Lv." + level);
    }

    private static void configure(Rules r, String field, String mode) {
        requireLevel(r, 1);
        if ("off".equals(mode)) {
            r.s.gardenAuto.remove(field);
            return;
        }
        if (!HARVEST.equals(mode)) {
            requireLevel(r, 2);
            unlockedCrop(r, mode);
        }
        r.s.gardenAuto.put(field, new Automation(mode, false));
        tend(r, field, mode);
    }

    static long nextTime(Rules r, long end) {
        if (r.s.gardenAuto.isEmpty()) return end;
        for (var entry : r.s.gardenAuto.entrySet()) {
            var plot = r.s.plots.get(entry.getKey());
            if (plot != null && !entry.getValue().paused()) end = Math.min(end, plot.readyAtMs());
        }
        return end;
    }

    static int settle(Rules r) {
        if (r.s.gardenAuto.isEmpty()) return 0;
        int count = 0;
        // 同刻主活动已结算。按地块编号分配可用金币，避免依赖存档映射的遍历顺序。
        for (int i = 1; i <= fields(r); i++) {
            String field = Integer.toString(i);
            var auto = r.s.gardenAuto.get(field);
            var plot = r.s.plots.get(field);
            if (auto != null && !auto.paused() && plot != null && plot.readyAtMs() <= r.s.settledAtMs) {
                tend(r, field, auto.mode());
                count++;
            }
        }
        return count;
    }

    private static void tend(Rules r, String field, String mode) {
        var plot = r.s.plots.get(field);
        if (plot != null) {
            if (plot.readyAtMs() > r.s.settledAtMs) return;
            if (!canReceive(r, plot)) {
                r.s.gardenAuto.put(field, new Automation(mode, true));
                return;
            }
            harvest(r, field, Long.toString(plot.plantedAtMs()));
            if (!sellHarvest(r, plot)) {
                r.s.gardenAuto.put(field, new Automation(mode, true));
                return;
            }
        }
        if (HARVEST.equals(mode)) return;
        if (r.s.coins - r.s.gardenReserve < crop(r, mode).cost()) {
            r.s.gardenAuto.put(field, new Automation(mode, true));
            return;
        }
        plant(r, field, mode);
    }

    private static boolean sellHarvest(Rules r, Plot plot) {
        String item = plot.item();
        Long keep = r.s.gardenSell.get(item);
        if (keep == null || !supportsSale(r.c)) return true;
        // 先全量入包记图鉴，再以本批为上限，避免卖出旧库存或同刻主活动产物。
        long surplus = r.owned(item) - Math.max(keep, Market.reserved(r, item));
        long count = Math.min(plot.quantity(), surplus);
        if (count <= 0) return true;
        if (count * r.c.at("/market/sell").path(item).asLong() > r.s.commerce.incomeRoom(r)) return false;
        Market.act(r, "market.sell", item, count);
        return true;
    }

    private static Crop unlockedCrop(Rules r, String item) {
        var crop = crop(r, item);
        if (r.s.skills.get("采药").level < crop.level()) throw rejected("需要采药 Lv." + crop.level());
        return crop;
    }

    private static void plant(Rules r, String field, String item) {
        if (r.s.plots.containsKey(field)) throw rejected("该地块已有作物");
        var crop = unlockedCrop(r, item);
        long planted = r.s.settledAtMs;
        long ready = Math.addExact(planted, crop.minutes() * 60_000L);
        r.s.commerce.change(r, -crop.cost(), "播种 · " + item);
        r.s.plots.put(field, new Plot(item, planted, ready, crop.quantity()));
    }

    private static void harvest(Rules r, String field, String planted) {
        var plot = r.s.plots.get(field);
        if (plot == null || !Long.toString(plot.plantedAtMs()).equals(planted))
            throw rejected("该批药材已收获，请查看当前地块");
        if (r.s.settledAtMs < plot.readyAtMs()) throw rejected("药材尚未成熟");
        if (!canReceive(r, plot)) throw rejected("药材数量超出上限");
        // 手动和自动收获均不写入主挂机报告。
        r.give(plot.item(), plot.quantity(), 0, false);
        r.s.plots.remove(field);
    }

    private static boolean canReceive(Rules r, Plot plot) {
        return Long.MAX_VALUE - r.owned(plot.item()) >= plot.quantity()
                && Long.MAX_VALUE - r.s.discoveries.getOrDefault(plot.item(), 0L) >= plot.quantity();
    }
}
