package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** NPC 固定报价。仅对当前角色可用的普通堆叠收购，成交前在已结算的状态上复核。 */
public final class Market {
    private Market() {}

    public record Good(String name, int sell, int buy, String stock, String reserved,
                       String section, Integer tier, String requiredRealm, Boolean unlocked, String lockReason) {}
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
        boolean expanded = expanded(c);
        boolean commerce = c.path("version").asText().matches("test-v(1[4-9]|2[0-2])");
        if (commerce) Commerce.validate(c);
        if (expanded && (sell.size() != (c.has("pageDrops") ? 77 : 59) || buy.size() != (c.has("pageDrops") ? 76 : commerce ? 71 : 59)))
            throw new IllegalStateException("坊市供应清单不完整");
        for (var entry : buy.properties()) {
            String code = entry.getKey();
            boolean special = commerce && c.at("/commerce/special").has(code);
            if ((!sell.has(code) && !special) || (expanded ? tier(c, code) < 1 || tier(c, code) > 5
                    : !Set.of("凝血草", "聚灵草", "铁矿石").contains(code))
                    || !positive(entry.getValue()) || entry.getValue().asInt() <= sell.path(code).asInt())
                throw new IllegalStateException("商店供应配置无效 " + code);
        }
        for (String skill : List.of("采药", "挖矿", "材料加工", "炼丹", "炼器")) {
            if (!positive(upgrades.path(skill))) throw new IllegalStateException("永久升级配置无效 " + skill);
        }
    }

    private static boolean expanded(JsonNode c) {
        return c.has("commerce") || "test-v13".equals(c.path("version").asText());
    }

    static int tier(JsonNode c, String name) {
        if (c.at("/commerce/special").has(name)) return c.at("/commerce/special").path(name).path("tier").asInt();
        if (Set.of("魔兽皮", "精制兽皮", "铁锭").contains(name)) return 1;
        return c.path("items").path(name).path("tier").asInt();
    }

    private static String section(JsonNode c, String name) {
        if (c.at("/commerce/special").has(name)) return c.at("/commerce/special").path(name).path("section").asText();
        return switch (c.path("gathering").path(name).path("skill").asText()) {
            case "采药" -> "百草阁";
            case "挖矿" -> "矿石坊";
            default -> "消耗品".equals(c.path("items").path(name).path("category").asText())
                    ? "丹药阁" : "杂货铺";
        };
    }

    private static int firstStage(int tier) {
        return (tier - 1) * 3;
    }

    private static boolean positive(JsonNode n) {
        return n.isInt() && n.asInt() > 0;
    }

    static int speedPpm(Rules r, String skill) {
        if (!r.s.purchases.contains(skill)) return 0;
        var market = r.c.path("market");
        return market.path("upgrades").has(skill) ? market.path("speedPpm").asInt() : 0;
    }

    static int price(Rules r, String name) {
        var market = r.c.path("market");
        int base = market.path("buy").path(name).asInt();
        if (!market.path("sell").has(name)) return base;
        return (int) Math.ceilDiv((long) base * (100 - r.s.commerce.bonus(r, "贵宾身份")), 100);
    }

    private static String lock(Rules r, String name) {
        if (!expanded(r.c)) return "";
        int stage = firstStage(tier(r.c, name));
        if (r.s.stageIndex < stage) return r.c.path("stages").get(stage).path("realm").asText() + "解锁";
        String zone = r.c.at("/commerce/special").path(name).path("zone").textValue();
        if (zone == null) return "";
        if ("三元试炼印记".equals(name)) {
            return r.s.kills.getOrDefault(zone, 0L) > 0 || r.owned(name) > 0 || r.s.stageIndex >= 12
                    ? "" : "首次通关三元试炼塔解锁";
        }
        return r.secretLock(r.c.path("secrets").path(zone));
    }

    static View view(Rules r) {
        var market = r.c.path("market");
        var codes = new java.util.LinkedHashSet<String>();
        market.path(expanded(r.c) ? "buy" : "sell").fieldNames().forEachRemaining(codes::add);
        market.path("sell").fieldNames().forEachRemaining(codes::add);
        var goods = codes.stream().map(name -> {
            Integer tier = expanded(r.c) ? tier(r.c, name) : null;
            String reason = lock(r, name);
            return new Good(name, market.path("sell").path(name).asInt(), price(r, name),
                    Long.toString(r.owned(name)), Long.toString(reserved(r, name)),
                    tier == null ? null : section(r.c, name), tier,
                    tier == null ? null : r.c.path("stages").get(firstStage(tier)).path("realm").asText(),
                    tier == null ? null : reason.isEmpty(), r.c.has("commerce") ? reason : null);
        }).toList();
        var upgrades = market.path("upgrades").properties().stream()
                .map(e -> new Upgrade(e.getKey(), e.getValue().asInt(),
                        market.path("speedPpm").asInt(), r.s.purchases.contains(e.getKey())))
                .toList();
        return new View(Long.toString(r.s.coins), market.path("limit").asInt(), goods, upgrades);
    }

    // 配方结算和锁定战斗都在轮末扣物品，不能在出售时提前取走当轮消耗。
    static long reserved(Rules r, String name) {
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
        long price = group.equals("buy") ? price(r, target) : market.path(group).path(target).asLong();
        if (price <= 0) throw invalid();
        if ("market.buy".equals(action) && !lock(r, target).isEmpty()) throw rejected(lock(r, target));
        long total = price * quantity;
        if ("market.sell".equals(action)) {
            if (r.owned(target) < quantity) throw rejected("背包中可出售的物品不足");
            if (r.owned(target) - quantity < reserved(r, target)) throw rejected("请保留当前挂机一轮的用量");
            r.s.commerce.change(r, total, "出售 · " + target);
            r.remove(r.stack(target, ""), quantity);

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
        r.s.commerce.change(r, -total, (upgrade ? "升级 · " : "购买 · ") + target);
    }

    // 用原装备或破境预览重建清单，不信任客户端传入的单价、数量或用途。
    static void fill(Rules r, String token, long quantity) {
        if (!r.c.has("commerce") || quantity != 1) throw invalid();
        String[] parts = token.split(";", -1);
        if (parts.length != 4) throw invalid();
        var args = JsonNodeFactory.instance.objectNode();
        var ops = new Operations(r);
        List<?> rows;
        switch (parts[0]) {
            case "BREAK" -> {
                if (!parts[1].isEmpty()) args.put("pillCode", parts[1]);
                rows = (List<?>) ops.breakthrough("quote", args).get("missing");
            }
            case "ENHANCE", "PROMOTE" -> {
                args.put("stackId", parts[1]);
                rows = List.of(ops.gear(args, parts[0], true).get("material"));
            }
            default -> throw invalid();
        }
        if (rows == null || rows.isEmpty()) throw rejected("暂无缺少的材料");
        var cart = new LinkedHashMap<String,Long>();
        var lines = new StringJoiner(",");
        long total = 0;
        for (var row : rows) {
            var material = (Map<?,?>) row;
            String name = (String) material.get("itemCode");
            long count = Long.parseLong((String) material.get("shortage"));
            int unit = price(r, name);
            if (unit <= 0 || count < 1 || count > r.c.at("/market/limit").asInt()) throw rejected("请重新预览材料");
            if (!lock(r, name).isEmpty()) throw rejected(lock(r, name));
            if (Long.MAX_VALUE - count < Math.max(r.owned(name), r.s.discoveries.getOrDefault(name, 0L)))
                throw rejected("数量超出上限");
            cart.put(name, count);
            lines.add(name + ":" + count + ":" + unit);
            total = Math.addExact(total, unit * count);
        }
        if (!lines.toString().equals(parts[2]) || !Long.toString(total).equals(parts[3]))
            throw rejected("材料或报价已变化，请重新预览");
        r.s.commerce.change(r, -total, "补齐 · " + String.join("、", cart.keySet()));
        cart.forEach((name, count) -> r.give(name, count, 0, false));
    }
}
