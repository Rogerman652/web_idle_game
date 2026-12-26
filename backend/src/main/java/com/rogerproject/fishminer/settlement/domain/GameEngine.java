package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

import java.time.Instant;
import java.time.ZoneId;
import java.util.function.LongSupplier;

/** Stateless façade. Callers own the character lock, transaction and version increment. */
public final class GameEngine {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final NavigableMap<Long,JsonNode> releases;
    private final LongSupplier nanoClock;
    private final int maxEvents;
    private final Draw draw;

    public GameEngine(JsonNode config) {
        this(new TreeMap<>(Map.of(Long.MIN_VALUE, config)));
    }

    public GameEngine(NavigableMap<Long,JsonNode> releases) {
        this(releases, System::nanoTime, 10_000, Draw::sample);
    }

    GameEngine(NavigableMap<Long,JsonNode> releases, LongSupplier nanoClock, int maxEvents, Draw draw) {
        this.releases = new TreeMap<>(releases);
        this.nanoClock = nanoClock;
        this.maxEvents = maxEvents;
        this.draw = draw;
    }

    private JsonNode at(long time) {
        var entry = releases.floorEntry(time);
        if (entry == null) throw unavailable();
        return entry.getValue();
    }

    private Rules rules(GameState state) {
        var config = at(state.settledAtMs);
        // 旧进程可能已提交发布边界之后的区间，查询仍使用存档版本，写入从旧结算点切换。
        if (lateUpgrade(state, config)) config = history(state);
        if (!config.path("version").asText().equals(state.configVersion)
                || state.activity != null && state.activity.algorithmVersion != 1) throw unavailable();
        return new Rules(state, config, draw);
    }

    private JsonNode history(GameState state) {
        return releases.headMap(state.settledAtMs, true).values().stream()
                .filter(v -> state.configVersion.equals(v.path("version").asText()))
                .findFirst().orElseThrow(GameEngine::unavailable);
    }

    private boolean lateUpgrade(GameState state, JsonNode config) {
        String next = config.path("version").asText();
        return "test-v1".equals(state.configVersion) && "test-v2".equals(next)
                || ("test-v1".equals(state.configVersion) || "test-v2".equals(state.configVersion))
                && "test-v3".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3").contains(state.configVersion)
                && "test-v4".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3", "test-v4").contains(state.configVersion)
                && "test-v5".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3", "test-v4", "test-v5").contains(state.configVersion)
                && "test-v6".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3", "test-v4", "test-v5", "test-v6").contains(state.configVersion)
                && "test-v7".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3", "test-v4", "test-v5", "test-v6", "test-v7")
                .contains(state.configVersion) && "test-v8".equals(next)
                || Set.of("test-v1", "test-v2", "test-v3", "test-v4", "test-v5", "test-v6", "test-v7", "test-v8")
                .contains(state.configVersion) && "test-v9".equals(next)
                || "test-v10".equals(next) && state.configVersion.matches("test-v[1-9]")
                || "test-v11".equals(next) && state.configVersion.matches("test-v([1-9]|10)")
                || "test-v12".equals(next) && state.configVersion.matches("test-v([1-9]|1[01])")
                || next.matches("test-v(1[3-9]|2[0-6])") && state.configVersion.matches("test-v([1-9]|1[0-9]|2[0-5])")
                && Integer.parseInt(next.substring(6)) > Integer.parseInt(state.configVersion.substring(6));
    }

    // 旧档已结算的区间不重放。跨入周期版时丢弃未完成的战场，保留计数和累计收益。
    private Rules upgrade(GameState s) {
        var next = at(s.settledAtMs);
        var old = history(s);
        if (next.has("growth") && !old.has("growth")) {
            // 仅换算存量进度，已结算的活动报告和在途狩猎参数保持原值。
            var oldStages = old.path("stages");
            var stages = next.path("stages");
            int last = s.stageIndex / 3 * 3 + 2;
            s.cultivation = s.cultivation.mul(stages.get(s.stageIndex).path("required").asLong())
                    .div(oldStages.get(s.stageIndex).path("required").asLong());
            s.reserve = s.reserve.mul(stages.get(last).path("required").asLong())
                    .div(oldStages.get(last).path("required").asLong());
        }
        if (next.has("artXp") && !old.has("artXp")) {
            for (var p : s.arts.values()) {
                if (p.level < 10) p.xp = p.xp.mul(Progression.artRequired(next, p.level))
                        .div(Progression.artRequired(old, p.level));
            }
        }
        if (next.has("combatRating") && !old.has("combatRating")) {
            Integer level = s.slotEnhancements.remove("饰品");
            if (level != null) s.slotEnhancements.put("项链", level);
            for (var item : s.inventory) {
                if ("饰品".equals(item.slot)) item.slot = "项链";
            }
        }
        if (next.has("book") && !old.has("book")) initializeBook(s, next);
        s.configVersion = next.path("version").asText();
        Rules r = rules(s);
        initializeProgress(s);
        r.clamp();
        var a = s.activity;
        if (r.roundHunt() && a != null && "HUNTING".equals(a.type) && a.huntRound == null && r.valid(a)) {
            a.enemyHp = a.nextPlayerAtMs = a.nextEnemyAtMs = a.respawnAtMs = 0;
            a.events.clear();
            a.progress = Fraction.ZERO;
            a.huntRound = new Hunting(r).plan(a.targetCode);
            r.checkEnd();
        }
        return r;
    }

    public String studyXpPerMinute(GameState state) {
        return rules(state).studyRate().mul(60_000).decimal();
    }

    public GameState.HuntRound hunt(GameState s) {
        var r = rules(s);
        return r.roundHunt() ? new Hunting(r).estimate("灰狼") : null;
    }

    private static GameRejection unavailable() {
        return new GameRejection("CONFIG_UNAVAILABLE", "缺少历史配置或不支持此存档的随机算法");
    }

    public GameState newGame(long now) {
        var s = new GameState();
        s.createdAtMs = s.settledAtMs = s.lastCompletedAtMs = now;
        var c = at(now);
        s.configVersion = c.path("version").asText();
        c.path("base").path("talents").fields().forEachRemaining(e -> s.talents.put(e.getKey(), e.getValue().asInt()));
        c.path("base").path("tools").fields().forEachRemaining(e -> {
            var stack = new Stack();
            stack.itemCode = e.getValue().asText();
            stack.quantity = 1;
            stack.slot = e.getKey();
            s.inventory.add(stack);
        });
        if (c.has("book")) initializeBook(s, c);
        s.arts.put("纳气诀", new Progress());
        s.arts.put("碎石掌", new Progress());
        initializeProgress(s);
        var combat = c.path("combat");
        s.hpThresholdPct = combat.path("hpThresholdPct").asInt();
        s.qiThresholdPct = combat.path("qiThresholdPct").asInt();
        s.stopOnMissing = combat.path("stopOnMissing").asBoolean();
        Rules r = rules(s);
        s.hp = r.stat("maxHp");
        s.qi = r.stat("maxQi");
        return s;
    }

    // 只在建角或首次进入图鉴版本时补录，不能在每次读取快照时重算。
    private static void initializeBook(GameState s, JsonNode config) {
        for (var item : s.inventory) s.discoveries.merge(item.itemCode, item.quantity, Math::addExact);
        s.temperUses.forEach((code, used) -> s.discoveries.merge(code, used.longValue(), Math::addExact));
        if (s.wolfKills > 0) s.kills.put("灰狼", s.wolfKills);
        for (int i = 3; i <= s.stageIndex; i += 3) {
            String realm = config.path("stages").get(i).path("realm").asText();
            String item = config.path("breakthrough").path(realm).path("crystal").textValue();
            if (item != null) s.discoveries.putIfAbsent(item, 1L);
        }
    }

    public Map<String,Object> estate(GameState s) {
        var r = rules(s);
        if (!r.c.has("book")) return Map.of();
        Map<String,Object> view = new LinkedHashMap<>();
        view.put("book", CollectionBook.view(r));
        view.put("market", Market.view(r));
        view.put("garden", Garden.view(r));
        if (r.c.has("commerce")) view.put("commerce", s.commerce.view(r));
        return view;
    }

    public Map<String,Object> methodCatalog(GameState s) { return new Methods(rules(s)).catalog(); }

    public Map<String,Object> alchemy(GameState state) { return Alchemy.view(rules(state)); }

    public Map<String,Long> insights(GameState s) { return rules(s).insights(); }

    public DuelReport.Summary huntSummary(GameState s, String name) {
        var r = rules(s);
        return new Hunting(r).summary(name, r.rating());
    }

    public Map<String,Object> secretSummary(GameState s, GameState.Target target) {
        var r = rules(s);
        var hunt = new Hunting(r);
        var round = r.same(target) ? s.activity.huntRound : hunt.estimate(target.targetCode);
        return Map.of("unlocked", r.unlocked(target), "secret", hunt.secretDetails(target.targetCode, round));
    }

    public Map<String,Long> skill(GameState s) { return rules(s).skill(); }

    public Map<String,Object> attributes(GameState s) { return rules(s).attributes(); }

    /** M1 存档可能缺少成长明细。只补齐缺失的记录，不重置经验或补发工具。 */
    public void initializeProgress(GameState s) {
        JsonNode c = rules(s).c;
        if (c.has("combatRating")) {
            for (var slot : c.at("/combatRating/slots")) s.slotEnhancements.putIfAbsent(slot.asText(), 0);
        } else if (c.has("enhancements")) {
            for (var slot : List.of("武器", "护甲", "饰品")) s.slotEnhancements.putIfAbsent(slot, 0);
        }
        c.path("base").path("tools").fieldNames()
                .forEachRemaining(k -> s.skills.computeIfAbsent(k, key -> new Progress()));
        for (String group : List.of("gathering", "recipes")) {
            c.path(group).fieldNames().forEachRemaining(k -> s.mastery.computeIfAbsent(k, key -> new Progress()));
        }
    }

    public boolean advance(GameState s, long now) {
        Rules r = rules(s);
        s.segments.clear();
        if (lateUpgrade(s, at(s.settledAtMs))) r = upgrade(s);
        else initializeProgress(s);
        var items = r.c.path("items");
        if (s.inventory.stream().anyMatch(st -> st.slot == null &&
                "工具".equals(items.path(st.itemCode).path("category").asText()))) {
            Map<String,JsonNode> versions = new HashMap<>();
            releases.values().forEach(v -> versions.put(v.path("version").asText(), v));
            ToolUpgrade.reconcile(r, versions);
        }
        if (s.activity != null && "CRAFTING".equals(s.activity.type) && ToolUpgrade.isTool(r, r.recipe(s.activity)))
            r.checkEnd();
        if (s.activity != null && s.activity.formula != null) r.checkEnd();
        if (s.catchupTargetAtMs == null) s.catchupTargetAtMs = Math.max(now, s.settledAtMs);
        long target = s.catchupTargetAtMs;
        long started = nanoClock.getAsLong();
        int count = 0;
        while (s.settledAtMs < target) {
            Long nextVersion = releases.higherKey(s.settledAtMs);
            long end = nextVersion == null ? target : Math.min(target, nextVersion);
            if (s.buffUntilMs > s.settledAtMs) end = Math.min(end, s.buffUntilMs);
            if (s.activity != null) {
                var day = Instant.ofEpochMilli(s.settledAtMs).atZone(SHANGHAI).toLocalDate();
                end = Math.min(end, day.plusDays(1).atStartOfDay(SHANGHAI).toInstant().toEpochMilli());
            }
            end = Garden.nextTime(r, r.nextTime(end));
            var before = s.activity;
            long previousRound = before == null ? 0 : before.roundNo;
            count += r.accrue(end);
            if (s.buffUntilMs <= end) s.buffUntilMs = 0;
            if (nextVersion != null && nextVersion == end) {
                r = upgrade(s);
                // 恰在生效点完成旧轮时，新一轮从此刻起按新版锁定。已提交的在途轮不受影响。
                if (r.c.has("artXp") && before != null && before == s.activity && before.huntRound != null
                        && before.roundNo != previousRound) {
                    before.huntRound = new Hunting(r).plan(before.targetCode);
                }
                if ("test-v22".equals(s.configVersion) && before != null && before == s.activity
                        && "TRADE".equals(before.type) && before.roundNo != previousRound) {
                    s.commerce.voyage = s.commerce.plan(r, before.targetCode);
                }
            }
            if (s.activity != null && "HUNTING".equals(s.activity.type) && !r.roundHunt() && r.valid(s.activity)) {
                count += new Combat(r).tick(false);
            }
            r.checkEnd();
            count += Garden.settle(r);
            if (count >= maxEvents || nanoClock.getAsLong() - started >= 100_000_000L) break;
        }
        if (s.settledAtMs == target) s.catchupTargetAtMs = null;
        return s.catchupTargetAtMs == null;
    }

    public Map<String,Object> productionSummary(GameState state, Target target) {
        return new Production(rules(state), target).summary();
    }

    /** 当前活动包含自己的药格。只用目标编号查询会拿到标准方的库存与消耗。 */
    public Map<String,Object> currentPreview(GameState state) {
        return rules(state).preview(state.activity);
    }

    public Map<String,Object> execute(GameState s, String action, JsonNode args) {
        Rules r = rules(s);
        if (action.equals("activities/preview")) return r.preview(r.target(args));
        if (action.equals("alchemy/preview")) return Alchemy.process(r, args, false);
        if (action.equals("inventory/use-preview")) return new Operations(r).previewPill(args);
        if (action.equals("combat/preview")) return BattleTactics.process(r, args, false);
        if (action.equals("equipment/preview")) return new Operations(r).gear(args, args.path("action").asText(), true);
        if (action.equals("equipment/dismantle-batch/preview"))
            return Map.of("returns", new Operations(r).dismantle(args.path("items"), true));
        if (s.catchupTargetAtMs != null) throw new GameRejection("SETTLING", "仍在结算");
        if (action.startsWith("breakthrough/")) return new Operations(r).breakthrough(action, args);
        switch (action) {
            case "alchemy/save" -> { return Alchemy.process(r, args, true); }
            case "combat/tactics" -> { return BattleTactics.process(r, args, true); }
            case "estate/action" -> {
                if (!r.c.has("book")) throw rejected("当前版本尚未开放");
                String op = args.path("action").asText(), target = args.path("target").asText();
                long quantity = args.path("quantity").asLong();
                if (quantity < 1 || target.isBlank()) throw invalid();
                switch (op) {
                    case "book.wear", "book.clear" -> CollectionBook.act(r, op, target, quantity);
                    case "guild.accept", "guild.drop", "guild.deliver", "guild.build" ->
                            s.commerce.act(r, op, target, quantity);
                    case "market.fill" -> Market.fill(r, target, quantity);
                    case "market.sell", "market.buy", "market.upgrade" -> Market.act(r, op, target, quantity);
                    case "garden.plant", "garden.harvest", "garden.upgrade", "garden.auto", "garden.reserve", "garden.sell" -> Garden.act(r, op, target, quantity);
                    default -> throw invalid();
                }
            }
            case "activities/start" -> {
                Target target = r.target(args);
                if (!r.same(target) || !Objects.equals(target.formula, s.activity.formula)) {
                    var preview = r.preview(target);
                    if (!Boolean.TRUE.equals(preview.get("available"))) {
                        throw new GameRejection("REQUIREMENT_NOT_MET", preview.get("reason").toString(),
                                Map.of("missing", preview.get("missing")));
                    }
                    if (s.activity != null) r.stop("切换活动", false);
                    r.start(target, null);
                }
            }
            case "activities/stop" -> {
                if (s.activity == null || !s.activity.activityId.toString().equals(args.path("activityId").asText())) {
                    throw new GameRejection("ACTIVITY_CHANGED", "活动已改变");
                }
                r.stop("主动停止", false);
            }
            case "activities/default" -> {
                var def = args.path("defaultActivity");
                var target = def.isNull() ? null : r.target(def);
                if (target != null && !r.unlocked(target)) throw rejected("目标尚未解锁");
                if (target != null && r.isAlchemy(target)
                        && Integer.valueOf(0).equals(Production.remainingPills(r, r.recipe(target))))
                    throw rejected("已备足终身用量");
                if (target != null && "CRAFTING".equals(target.type) && ToolUpgrade.isTool(r, r.recipe(target))) {
                    String reason = ToolUpgrade.reason(r, r.recipe(target));
                    if (!reason.isEmpty()) throw rejected(reason);
                }
                s.defaultActivity = target;
            }
            case "arts/learn", "arts/equip" ->
                    new Methods(r).change(args.path("targetCode").asText(), action.equals("arts/learn"));
            case "inventory/use" -> {
                new Operations(r).use(args);
                if (r.roundHunt()) r.checkEnd();
            }
            case "equipment/dismantle-batch" -> {
                return Map.of("returns", new Operations(r).dismantle(args.path("items"), false));
            }
            case "equipment/equip", "equipment/unequip", "equipment/dismantle",
                 "equipment/promote", "equipment/enhance" -> {
                return new Operations(r).gear(args, action.substring("equipment/".length()).toUpperCase(Locale.ROOT), false);
            }
            case "combat/settings" -> {
                int hp = args.path("hpThresholdPct").asInt(-1), qi = args.path("qiThresholdPct").asInt(-1);
                if (hp < 0 || qi < 0 || hp > 99 || qi > 99 || !args.path("stopOnMissing").isBoolean()) throw invalid();
                s.hpThresholdPct = hp;
                s.qiThresholdPct = qi;
                s.stopOnMissing = args.path("stopOnMissing").asBoolean();
            }
            default -> throw invalid();
        }
        return Map.of();
    }
}
