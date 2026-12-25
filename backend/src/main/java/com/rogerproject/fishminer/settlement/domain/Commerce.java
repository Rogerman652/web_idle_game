package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 角色经营存档。冻结本金独立于可用余额，任何入账都必须留出退本空间。 */
public final class Commerce {
    static final int MAX_DISCOUNT = 10;
    public record Voyage(int principal, long periodMs, long profit, int reputation) {}
    public record Entry(long atMs, String label, String amount, String balance) {}
    public Voyage voyage;
    public int reputation;
    public long batch;
    public Set<Integer> taken = new TreeSet<>();
    public Map<String,OrderBoard.Order> accepted = new LinkedHashMap<>();
    public Map<String,Integer> projects = new TreeMap<>();
    public List<Entry> ledger = new ArrayList<>();
    public String day = "";
    public BigInteger income = BigInteger.ZERO, expense = BigInteger.ZERO;

    static void validate(JsonNode root) {
        var c = root.path("commerce");
        String version = root.path("version").asText();
        check(c.path("special").size() == 12 && c.path("routes").size() == 5);
        for (var e : c.path("special").properties()) {
            var def = e.getValue();
            check(root.path("items").has(e.getKey()) && root.at("/market/buy").has(e.getKey())
                    && !root.at("/market/sell").has(e.getKey())
                    && Set.of("炼器阁", "丹药阁", "破境阁").contains(def.path("section").asText()));
            if (def.path("section").asText().equals("破境阁")) {
                var zone = root.path("secrets").path(def.path("zone").asText());
                check(zone.isObject() && e.getKey().equals(zone.path("material").asText()));
            }
        }
        int stage = 0;
        for (var route : c.path("routes")) {
            check(route.path("minStageIndex").asInt(-1) == stage);
            stage += 3;
            for (String key : List.of("profit", "periodMs", "principal"))
                check(route.path(key).isInt() && route.path(key).asInt() > 0);
            check(route.path("reputation").asInt(-1) >= 0);
        }
        check(c.has("guild") == !version.equals("test-v14") && c.has("projects") == version.matches("test-v(1[6-9]|2[0-4])"));
        if (c.has("guild")) {
            var g = c.path("guild");
            check(g.path("thresholds").size() == 10 && g.path("titles").size() == 10
                    && g.path("thresholds").path(0).asInt(-1) == 0 && g.path("grades").size() == 5
                    && g.path("grades").path(0).path("level").asInt() == 1 && g.path("hours").asInt() == 6
                    && g.path("slots").asInt() == 6 && g.path("clients").size() == 6
                    && g.path("capacity").asInt() > 0 && g.path("gatherCount").asInt() > 0 && g.path("craftCount").asInt() > 0);
            int prior = -1;
            for (var value : g.path("thresholds")) {
                check(value.isInt() && value.asInt() > prior);
                prior = value.asInt();
            }
            for (var grade : g.path("grades"))
                check(grade.path("percent").asInt() > 100 && grade.path("reputation").asInt() > 0);
        }
        if (c.has("projects")) {
            check(c.path("ledgerLimit").asInt() == 50 && c.path("projects").size() == 6);
            for (var def : c.path("projects")) {
                check(def.path("prices").size() > 0 && def.path("values").size() == def.path("prices").size()+1);
                for (var price : def.path("prices")) check(price.isInt() && price.asInt() > 0);
                for (var value : def.path("values")) check(value.isInt() && value.asInt() >= 0 && value.asInt() < 100);
            }
            for (var value : c.at("/projects/贵宾身份/values")) check(value.asInt() <= MAX_DISCOUNT);
        }
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalStateException("商会参数无效");
    }

    public boolean active() {
        return voyage != null || reputation > 0 || !taken.isEmpty() || !accepted.isEmpty()
                || !projects.isEmpty() || !ledger.isEmpty();
    }

    static JsonNode config(Rules r) { return r.c.path("commerce"); }
    static JsonNode guild(Rules r) { return config(r).path("guild"); }
    private static String day(Rules r) {
        return Instant.ofEpochMilli(r.s.settledAtMs).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString();
    }

    long held() { return voyage == null ? 0 : voyage.principal(); }
    long room(Rules r) { return Long.MAX_VALUE - held() - r.s.coins; }

    void change(Rules r, long amount, String label) { change(r, amount, label, true); }

    long incomeRoom(Rules r) {
        // 其他入账不得挤占已锁定的本轮利润，否则下一次离线结算可能无法完成。
        return room(r) - (voyage == null ? 0 : voyage.profit());
    }

    private void change(Rules r, long amount, String label, boolean operating) {
        if (amount > 0 && amount > incomeRoom(r)) throw rejected("金币超出上限");
        if (amount < -r.s.coins) throw rejected("金币不足，还差 " + (-amount - r.s.coins) + " 金币");
        r.s.coins += amount;
        int limit = config(r).path("ledgerLimit").asInt();
        if (limit == 0) return;
        if (!day.equals(day(r))) {
            day = day(r);
            income = expense = BigInteger.ZERO;
        }
        if (operating) {
            if (amount > 0) income = income.add(BigInteger.valueOf(amount));
            else expense = expense.subtract(BigInteger.valueOf(amount));
        }
        ledger.addFirst(new Entry(r.s.settledAtMs, label, Long.toString(amount), Long.toString(r.s.coins)));
        if (ledger.size() > limit) ledger.removeLast();
    }

    int level(Rules r) {
        int level = 0;
        for (var threshold : guild(r).path("thresholds")) if (reputation >= threshold.asInt()) level++;
        return level;
    }

    void earn(Rules r, int points) {
        var thresholds = guild(r).path("thresholds");
        if (!thresholds.isEmpty()) reputation = Math.min(thresholds.path(thresholds.size()-1).asInt(), reputation + points);
    }

    int bonus(Rules r, String name) {
        return config(r).path("projects").path(name).path("values").path(projects.getOrDefault(name, 0)).asInt();
    }

    int capacity(Rules r) {
        int capacity = guild(r).path("capacity").asInt() + bonus(r, "商会仓库");
        for (var min : config(r).path("capacityLevels")) if (level(r) >= min.asInt()) capacity++;
        return capacity;
    }

    Voyage plan(Rules r, String name) {
        var route = config(r).path("routes").path(name);
        int bonus = bonus(r, "商队规模") + bonus(r, "商队掌柜") + (level(r)-1) * config(r).path("rankBonus").asInt();
        return new Voyage(route.path("principal").asInt(),
                Math.ceilDiv(route.path("periodMs").asLong() * (100 - bonus(r, "高级马车")), 100),
                route.path("profit").asLong() * (100 + bonus) / 100, route.path("reputation").asInt());
    }

    String reason(Rules r, GameState.Target target) {
        Voyage quote = r.same(target) && voyage != null ? voyage : plan(r, target.targetCode);
        if (r.s.coins + held() < quote.principal()) return "贸易本金不足";
        return room(r) < quote.profit() ? "金币将超出上限" : "";
    }

    void depart(Rules r) {
        var next = plan(r, r.s.activity.targetCode);
        change(r, -next.principal(), "冻结本金", false);
        voyage = next;
    }

    void refund(Rules r) {
        long principal = held();
        voyage = null;
        change(r, principal, "退还本金", false);
    }

    void complete(Rules r) {
        var a = r.s.activity;
        var completed = voyage;
        voyage = null;
        change(r, completed.profit(), "贸易 · " + a.targetCode);
        r.gain("金币", new Fraction(completed.profit()));
        earn(r, completed.reputation());
        a.roundNo++;
        voyage = plan(r, a.targetCode);
    }

    private Map<String,Object> project(Rules r, String name) {
        var def = config(r).path("projects").path(name);
        int index = projects.getOrDefault(name, 0);
        return Map.of("name", name, "level", index + 1, "description", def.path("description").asText(),
                "current", bonus(r, name), "next", def.path("values").path(index+1).asInt(),
                "cost", def.path("prices").path(index).asInt());
    }

    void act(Rules r, String action, String target, long quantity) {
        if (!config(r).has("guild") || quantity != 1) throw invalid();
        if (!action.equals("guild.build")) {
            new OrderBoard(r).act(action, target);
            return;
        }
        int cut = target.indexOf(':');
        if (cut <= 0) throw invalid();
        String name = target.substring(0, cut);
        int index = projects.getOrDefault(name, 0);
        var prices = config(r).path("projects").path(name).path("prices");
        if (!prices.isArray()) throw invalid();
        if (index >= prices.size() || !target.equals(name + ":" + (index+2))) throw rejected("建设等级已变化或已满级");
        change(r, -prices.get(index).asLong(), "建设 · " + name);
        projects.put(name, index+1);
    }

    Map<String,Object> view(Rules r) {
        var c = config(r);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("voyage", voyage);
        result.put("routes", c.path("routes").properties().stream().map(e -> {
            int stage = e.getValue().path("minStageIndex").asInt();
            return Map.of("name", e.getKey(), "realm", r.c.path("stages").get(stage).path("realm").asText(),
                    "unlocked", r.s.stageIndex >= stage, "quote", plan(r, e.getKey()));
        }).toList());
        if (c.has("guild")) {
            int level = level(r);
            var board = new OrderBoard(r);
            result.put("level", level);
            result.put("title", guild(r).path("titles").path(level-1).asText());
            result.put("reputation", reputation);
            result.put("next", guild(r).path("thresholds").path(level).asInt());
            result.put("capacity", capacity(r));
            result.put("offers", board.offers());
            result.put("accepted", List.copyOf(accepted.values()));
            result.put("refreshAtMs", board.refreshAtMs());
        }
        if (c.has("projects")) {
            result.put("projects", c.path("projects").properties().stream().map(e -> project(r, e.getKey())).toList());
            result.put("ledger", List.copyOf(ledger));
            result.put("income", day.equals(day(r)) ? income.toString() : "0");
            result.put("expense", day.equals(day(r)) ? expense.toString() : "0");
        }
        return result;
    }
}
