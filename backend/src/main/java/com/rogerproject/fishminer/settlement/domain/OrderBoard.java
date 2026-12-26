package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 按角色和六小时时段重建报价，接单后仅使用锁定的交付条件。 */
final class OrderBoard {
    public record Order(String id, int slot, String client, String grade, String item, int quantity,
                        long reward, int reputation) {}
    private final Rules r;
    private final Commerce account;
    private final JsonNode guild;
    private final long batch, span;
    private final Map<String,Integer> costs = new HashMap<>();

    OrderBoard(Rules r) {
        this.r = r;
        account = r.s.commerce;
        guild = Commerce.guild(r);
        span = guild.path("hours").asLong() * 3_600_000;
        batch = Math.floorDiv(r.s.settledAtMs + 8 * 3_600_000L, span);
    }

    long refreshAtMs() { return (batch + 1) * span - 8 * 3_600_000L; }

    // 考虑满级折扣和替代配方，避免接单后再升级贵宾身份套取差价。
    int cost(String item) {
        if (costs.containsKey(item)) return costs.get(item);
        int base = r.c.at("/market/buy").path(item).asInt();
        if (base == 0) return Integer.MAX_VALUE;
        int best = Math.toIntExact(Math.ceilDiv((long) base * (100 - Commerce.MAX_DISCOUNT), 100));
        for (var entry : r.c.path("recipes").properties()) {
            var recipe = entry.getValue();
            if (!item.equals(recipe.path("item").asText())) continue;
            if (r.c.at("/alchemy/formulas").has(entry.getKey())) {
                var route = new Alchemy(r.c, entry.getKey());
                long materials = inputCost(route.fixed) + herbCost(route, "main") + herbCost(route, "assistant");
                materials += route.lockedGuide ? cost(route.standard.get("guide").itemCode()) : herbCost(route, "guide");
                best = (int) Math.min(best, materials / (recipe.path("quantity").asLong() + 1));
                continue;
            }
            best = (int) Math.min(best, inputCost(recipe.path("inputs")) / recipe.path("quantity").asInt());
        }
        costs.put(item, best);
        return best;
    }

    private long inputCost(JsonNode inputs) {
        long sum = 0;
        for (var input : inputs.properties()) sum += input.getValue().asLong() * cost(input.getKey());
        return sum;
    }

    // 放宽炉格、容量与寒热，只按药效和最低药力做完全背包。此下界也覆盖玩家尚未保存的组合。
    private long herbCost(Alchemy route, String role) {
        int need = route.minimum(role);
        var dp = new long[need + 1];
        Arrays.fill(dp, 1, dp.length, Integer.MAX_VALUE);
        for (var entry : route.herbs.properties()) {
            var herb = entry.getValue();
            if (!"guide".equals(role) && !route.effect(role).equals(herb.path(role).asText())) continue;
            int price = cost(entry.getKey());
            int power = herb.path("power").asInt();
            for (int n = 1; n <= need; n++) dp[n] = Math.min(dp[n], price + dp[Math.max(0, n - power)]);
        }
        return dp[need];
    }

    List<Order> offers() {
        var items = r.c.at("/market/sell").properties().stream().map(Map.Entry::getKey)
                .filter(name -> Market.tier(r.c, name) <= r.s.stageIndex / 3 + 1)
                .filter(name -> r.c.path("gathering").has(name) || r.c.path("recipes").has(name)).toList();
        var basic = items.stream().filter(name -> r.c.path("gathering").path(name).path("level").asInt() == 1).toList();
        int unlocked = 0;
        for (var grade : guild.path("grades")) if (grade.path("level").asInt() <= account.level(r)) unlocked++;
        var offers = new ArrayList<Order>();
        var used = new HashSet<String>();
        for (int slot = 0; slot < guild.path("slots").asInt(); slot++) {
            var random = new SplittableRandom(Objects.hash(r.s.characterId, batch, slot));
            var pool = (slot == 0 ? basic : items).stream().filter(n -> !used.contains(n)).toList();
            String item = pool.get(random.nextInt(pool.size()));
            used.add(item);
            if (batch == account.batch && account.taken.contains(slot)) continue;
            int index = random.nextInt(unlocked);
            if (random.nextInt(100) < account.bonus(r, "商路情报")) index = Math.min(index + 1, unlocked-1);
            var grade = guild.path("grades").path(index);
            int count = guild.path(r.c.path("gathering").has(item) ? "gatherCount" : "craftCount").asInt();
            int unit = Math.min(cost(item) - 1,
                    r.c.at("/market/sell").path(item).asInt() * grade.path("percent").asInt() / 100);
            String id = batch + ":" + slot + ":" + item + ":" + index + ":" + unit + ":" + count;
            offers.add(new Order(id, slot, guild.path("clients").path(slot).asText(), grade.path("name").asText(),
                    item, count, (long) unit * count, grade.path("reputation").asInt()));
        }
        return offers;
    }

    void act(String action, String target) {
        if ("guild.accept".equals(action)) {
            if (account.accepted.size() >= account.capacity(r)) throw rejected("订单保留位已满");
            var order = offers().stream().filter(o -> o.id().equals(target)).findFirst()
                    .orElseThrow(() -> rejected("订单已接取或已刷新"));
            if (account.batch != batch) account.taken.clear();
            account.batch = batch;
            account.taken.add(order.slot());
            account.accepted.put(target, order);
            return;
        }
        var order = account.accepted.get(target);
        if (order == null) throw rejected("未持有该订单");
        if ("guild.deliver".equals(action)) {
            String item = order.item();
            if (r.owned(item) - Market.reserved(r, item) < order.quantity()) throw rejected("保留挂机用量后库存不足");
            account.change(r, order.reward(), "交付 · " + item);
            r.remove(r.stack(item, ""), order.quantity());
            account.earn(r, order.reputation());
        } else if (!"guild.drop".equals(action)) throw invalid();
        account.accepted.remove(target);
    }
}
