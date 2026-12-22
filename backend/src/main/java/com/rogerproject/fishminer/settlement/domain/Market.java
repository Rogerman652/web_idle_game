package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** NPC 固定报价。仅对当前角色可用的普通堆叠收购，成交前在已结算的状态上复核。 */
public final class Market {
    private Market() {}

    public record Good(String name, int sell, int buy, String stock, String reserved) {}
    public record Upgrade(String skill, int price, int speedPpm, boolean acquired) {}
    public record View(String coins, int limit, List<Good> goods, List<Upgrade> upgrades) {}

    public static void validate(JsonNode c) {
        var market = c.path("market");
        var sell = market.path("sell");
        var buy = market.path("buy");
        var upgrades = market.path("upgrades");
        if (!sell.isObject() || sell.isEmpty() || !buy.isObject() || buy.isEmpty()
                || !upgrades.isObject() || upgrades.size() != 5
                || !positive(market.path("limit")) || market.path("limit").asInt() > 9999
                || !positive(market.path("speedPpm")) || market.path("speedPpm").asInt() > PPM)
            throw new IllegalStateException("商店配置缺失或超出范围");
        for (var entry : sell.properties()) {
            String category = c.path("items").path(entry.getKey()).path("category").asText();
            if (!Set.of("材料", "消耗品").contains(category) || !positive(entry.getValue()))
                throw new IllegalStateException("商店收购配置无效 " + entry.getKey());
        }
        for (var entry : buy.properties()) {
            String code = entry.getKey();
            if (!sell.has(code) || !Set.of("凝血草", "聚灵草", "铁矿石").contains(code)
                    || !positive(entry.getValue()) || entry.getValue().asInt() <= sell.path(code).asInt())
                throw new IllegalStateException("商店供应配置无效 " + code);
        }
        for (String skill : List.of("采药", "挖矿", "材料加工", "炼丹", "炼器")) {
            if (!positive(upgrades.path(skill))) throw new IllegalStateException("永久升级配置无效 " + skill);
        }
    }

    private static boolean positive(JsonNode n) {
        return n.isInt() && n.asInt() > 0;
    }

    static int speedPpm(Rules r, String skill) {
        if (!r.s.purchases.contains(skill)) return 0;
        var market = r.c.path("market");
        return market.path("upgrades").has(skill) ? market.path("speedPpm").asInt() : 0;
    }

    static View view(Rules r) {
        var market = r.c.path("market");
        var goods = market.path("sell").properties().stream().map(entry -> {
            String name = entry.getKey();
            return new Good(name, entry.getValue().asInt(), market.path("buy").path(name).asInt(),
                    Long.toString(r.owned(name)), Long.toString(reserved(r, name)));
        }).toList();
        var upgrades = market.path("upgrades").properties().stream()
                .map(e -> new Upgrade(e.getKey(), e.getValue().asInt(),
                        market.path("speedPpm").asInt(), r.s.purchases.contains(e.getKey())))
                .toList();
        return new View(Long.toString(r.s.coins), market.path("limit").asInt(), goods, upgrades);
    }

    // 配方结算和锁定战斗都在轮末扣物品，不能在出售时提前取走当轮消耗。
    private static long reserved(Rules r, String name) {
        var activity = r.s.activity;
        if (activity == null) return 0;
        if ("CRAFTING".equals(activity.type)) return r.recipe(activity).path("inputs").path(name).asLong();
        if (activity.huntRound != null && "回血丹".equals(name))
            return new Hunting(r).pills(activity.huntRound);
        return 0;
    }

    static void act(Rules r, String action, String target, long quantity) {
        var market = r.c.path("market");
        if (quantity < 1 || quantity > market.path("limit").asInt()) throw invalid();
        String group = switch (action) {
            case "market.sell" -> "sell";
            case "market.buy" -> "buy";
            case "market.upgrade" -> "upgrades";
            default -> throw invalid();
        };
        long price = market.path(group).path(target).asLong();
        if (price <= 0) throw invalid();
        long total = price * quantity;
        if ("market.sell".equals(action)) {
            if (r.owned(target) < quantity) throw rejected("背包中可出售的物品不足");
            if (r.owned(target) - quantity < reserved(r, target)) throw rejected("请保留当前挂机一轮的用量");
            if (Long.MAX_VALUE - r.s.coins < total) throw rejected("金币超出上限");
            r.remove(r.stack(target, ""), quantity);
            r.s.coins += total;
            return;
        }
        boolean upgrade = "market.upgrade".equals(action);
        if (upgrade && quantity != 1) throw invalid();
        if (upgrade && r.s.purchases.contains(target)) throw rejected("此项永久升级已购入");
        if (r.s.coins < total) throw rejected("金币不足，还差 " + (total - r.s.coins) + " 金币");
        if (upgrade) {
            r.s.purchases.add(target);
        } else {
            if (Long.MAX_VALUE - r.owned(target) < quantity) throw rejected("背包数量超出上限");
            if (Long.MAX_VALUE - r.s.discoveries.getOrDefault(target, 0L) < quantity)
                throw rejected("图鉴累计量超出上限");
            r.give(target, quantity, 0, false);
        }
        r.s.coins -= total;
    }
}
