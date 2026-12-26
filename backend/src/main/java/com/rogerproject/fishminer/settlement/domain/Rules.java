package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

import java.time.Instant;
import java.time.ZoneId;

/** A single character under a single effective version, scoped to one command/batch. */
final class Rules {
    static final int PPM = 1_000_000;
    final GameState s;
    final JsonNode c;
    final Draw draw;

    final String methodName;
    final Map<String,String> slots;
    private final JsonNode method;
    private Map<String,Long> insightTotals;
    private Map<String,Integer> trainableLevels;
    private Target inspected;
    private Alchemy.Batch batch;

    // 同一批次中只有生产升级会改变可自给路径。空背包允许先采集，狩猎和稀有掉落不算稳定来源。
    int trainableLevel(String skill) {
        if (trainableLevels != null) return trainableLevels.getOrDefault(skill, 0);
        var levels = new HashMap<String,Integer>();
        var items = new HashSet<String>();
        int before;
        do {
            before = items.size();
            for (String group : List.of("gathering", "recipes")) {
                for (var entry : c.path(group).properties()) {
                    var task = entry.getValue();
                    String name = task.path("skill").asText();
                    int level = task.path("level").asInt();
                    if (s.skills.get(name).level < level
                            || task.path("scroll").asBoolean() && !s.learnedRecipes.contains(entry.getKey())) continue;
                    if (task.path("inputs").properties().stream().allMatch(e -> items.contains(e.getKey()))) {
                        items.add(task.path("item").asText());
                        levels.merge(name, level, Math::max);
                    }
                }
            }
        } while (items.size() > before);
        trainableLevels = levels;
        return levels.getOrDefault(skill, 0);
    }

    void productionLevelChanged() { trainableLevels = null; }

    Rules(GameState s, JsonNode config, Draw draw) {
        this(s, config, draw, s.equippedMethod);
    }

    Rules(GameState s, JsonNode config, Draw draw, String methodName) {
        this(s, config, draw, methodName, s.equippedSkills);
    }

    Rules(GameState s, JsonNode config, Draw draw, String methodName, Map<String,String> slots) {
        this.slots = slots;
        this.methodName = methodName;
        this.method = config.path("arts").path(methodName);
        this.s = s;
        this.c = config;
        this.draw = draw;
    }

    static GameRejection invalid() { return new GameRejection("INVALID_INPUT", "参数不合法"); }
    static GameRejection rejected(String reason) { return new GameRejection("REQUIREMENT_NOT_MET", reason); }
    static GameRejection missing() { return new GameRejection("RESOURCE_NOT_FOUND", "当前角色下未找到目标"); }

    JsonNode stage() { return c.path("stages").get(s.stageIndex); }
    JsonNode item(String name) { return c.path("items").path(name); }
    int talent(String key) { return s.talents.get(key) - 10; }
    Stack equipped(String slot) {
        for (var stack : s.inventory) if (slot.equals(stack.slot)) return stack;
        return null;
    }
    Stack stack(String itemCode, String variantKey) {
        for (Stack st : s.inventory) {
            if (st.slot == null && itemCode.equals(st.itemCode) && variantKey.equals(st.variantKey)) return st;
        }
        return null;
    }

    long owned(String itemCode) {
        Stack st = stack(itemCode, "");
        return st == null ? 0 : st.quantity;
    }

    void remove(Stack st, long n) {
        if (st == null || n <= 0 || st.quantity < n) throw rejected("库存不足");
        st.quantity -= n;
        if (st.quantity == 0) s.inventory.remove(st);
    }

    long qualityValue(JsonNode def, JsonNode quality) {
        return def.path("value").asLong() * quality.path("multiplierPpm").asLong() / PPM;
    }

    Stack createStack(String itemCode, int quality) {
        var def = item(itemCode);
        var newStack = new Stack();
        newStack.itemCode = itemCode;
        if ("装备".equals(def.path("category").asText())) {
            var q = c.path("qualities").get(quality);
            newStack.quality = q.path("name").asText();
            newStack.stat = def.path("stat").asText();
            newStack.value = qualityValue(def, q);
            newStack.variantKey = def.path("tier").asInt() + ":" + newStack.quality + ":" + newStack.stat + ":" + newStack.value;
        }
        return newStack;
    }

    void give(String itemCode, long n, int quality, boolean report) {
        Stack newStack = createStack(itemCode, quality);
        Stack st = stack(itemCode, newStack.variantKey);
        if (st == null) {
            st = newStack;
            s.inventory.add(st);
        }
        st.quantity = Math.addExact(st.quantity, n);
        // 背包装备升品也会重新入堆，仅真实产出的装备计入图鉴。
        if (report || st.quality == null) discover(itemCode, n);
        if (report) gain(st.quality == null ? itemCode : st.quality + itemCode, new Fraction(n));
    }

    void discover(String code, long count) {
        if (c.has("book")) s.discoveries.merge(code, count, Math::addExact);
    }

    int methodLevel() {
        var progress = s.arts.get(methodName);
        return progress == null ? 1 : progress.level;
    }

    long methodBonus(int level) {
        return method.path("bonusPpm").asLong() + (level - 1) * method.path("perLevelPpm").asLong();
    }

    long effect(String key) {
        if (!c.has("artCurves")) return 0;
        long total = 0;
        for (var name : slots.values()) {
            long value = c.path("arts").path(name).path("effects").path(key).asLong();
            if (value > 0) value = value * (10 + s.arts.get(name).level) / 20;
            total += value;
        }
        return total;
    }

    long passive(String key) {
        long value = method.path("passive").path(key).asLong() + effect(key);
        return key.equals("savingPpm") ? Math.min(900000, value) : value;
    }

    // 同一版本的一个结算批次可包含大量狩猎轮次，在功法圆满时失效。
    Map<String,Long> insights() {
        if (!c.has("inheritance")) return Map.of();
        if (insightTotals != null) return insightTotals;
        var totals = new TreeMap<String,Long>();
        var skills = new TreeMap<String,Long>();
        s.arts.forEach((name, progress) -> {
            if (progress.level != 10) return;
            var effect = c.path("arts").path(name).path("insight");
            if (effect.isObject()) (c.path("arts").path(name).has("slot") ? skills : totals).merge(effect.path("stat").asText(), effect.path("bonusPpm").asLong(), Long::sum);
        });
        skills.forEach((key, value) -> totals.merge(key, Math.min(value, c.path("skillCaps").path(key).asLong()), Long::sum));
        insightTotals = Map.copyOf(totals);
        return insightTotals;
    }

    long insight(String key) { return insights().getOrDefault(key, 0L); }

    long bonus(String key, int level) {
        var value = method.path("stats").path(key);
        return value.path("base").asLong() + (level - 1) * value.path("step").asLong();
    }

    long combatStat(String key) {
        long value = c.path("base").path(key).asLong() + bonus(key, methodLevel()) + passive(key);
        return key.equals("critMultiplierPpm") ? Math.max(PPM, value) : Math.min(PPM, value);
    }

    Map<String,Long> skill() {
        var code = slots.get("SKILL");
        var skill = c.path("arts").path(code);
        long multiplier = skill.path("multiplierPpm").asLong()
                + (s.arts.get(code).level - 1) * skill.path("perLevelPpm").asLong();
        return Map.of("effectPpm", multiplier + bonus("skill", methodLevel()),
                "cost", skill.path("cost").asLong() - passive("costReduction"),
                "cooldownMs", skill.path("cooldownMs").asLong() - passive("cooldownReductionMs"));
    }

    int enhancement(Stack st) {
        if (st == null || st.stat == null) return 0;
        return s.slotEnhancements.getOrDefault(item(st.itemCode).path("slot").asText(), 0);
    }

    // 装备快照只保存品质属性。部位加成在穿戴、预览和实际结算时各按同一公式计算。
    long contribution(Stack st, int level) {
        if (level == 0) return st.value;
        long bonus = c.has("enhancePerLevelPpm") ? level * c.path("enhancePerLevelPpm").asLong()
                : c.path("enhancements").get(level - 1).path("bonusPpm").asLong();
        return st.value * (PPM + bonus) / PPM;
    }

    CombatRating rating() {
        return c.has("combatRating") ? new CombatRating(this, null, null, 0, false) : null;
    }

    long stat(String key) { return stat(key, rating()); }

    long stat(String key, CombatRating gear) { return stat(key, null, null, 0, gear); }

    private long stat(String key, Stack omit, Stack wear, int wearLevel, CombatRating gear) {
        return stat(key, omit, wear, wearLevel, gear, 0);
    }

    long afterTempering(String key, long bonus) {
        return stat(key, null, null, 0, rating(), bonus);
    }

    private long stat(String key, Stack omit, Stack wear, int wearLevel, CombatRating gear, long added) {
        long n = stage().path(key).asLong() + added;
        for (var entry : s.temperUses.entrySet()) {
            var item = item(entry.getKey());
            if (key.equals(item.path("temperStat").asText())) n += item.path("value").asLong() * entry.getValue();
        }
        long ratio = PPM + bonus(key, methodLevel()) + insight(key) + effect(key);
        if (gear != null) {
            n += gear.fixed(key);
            ratio += gear.bonus(key);
        } else {
            for (Stack st : s.inventory) {
                if (st.slot != null && st != omit && key.equals(st.stat)) n += contribution(st, enhancement(st));
            }
            if (wear != null && key.equals(wear.stat)) n += contribution(wear, wearLevel);
        }
        if (key.equals("maxHp") || key.equals("defense")) ratio += talent("根骨") * 10_000L;
        return n * ratio / PPM;
    }

    void clamp() {
        s.hp = Math.min(s.hp, stat("maxHp"));
        s.qi = Math.min(s.qi, stat("maxQi"));
    }

    Fraction basePerMinute() {
        long bonus = methodBonus(methodLevel()) + insight("cultivation") + Garden.cultivationPpm(this);
        if (s.buffUntilMs > s.settledAtMs) bonus += item("凝神丹").path("value").asLong();
        return new Fraction(stage().path("rate").asLong() * (PPM + bonus + talent("资质") * 10_000L), PPM);
    }

    Map<String,Object> attributes() { return attributes(null, null); }

    Map<String,Object> attributes(Stack omit, Stack wear) {
        return attributes(omit, wear, enhancement(wear));
    }

    Map<String,Object> attributes(Stack omit, Stack wear, int wearLevel) {
        Map<String,Object> m = new LinkedHashMap<>();
        var gear = c.has("combatRating") ? new CombatRating(this, omit, wear, wearLevel, false) : null;
        for (var key : List.of("maxHp", "maxQi", "attack", "defense")) {
            m.put(key, stat(key, omit, wear, wearLevel, gear));
        }
        if (gear != null) gear.describe(m);
        m.put("hp", Math.min(s.hp, (Long) m.get("maxHp")));
        m.put("qi", Math.min(s.qi, (Long) m.get("maxQi")));
        m.put("attackIntervalMs", c.path("base").path("attackIntervalMs").asInt());
        for (var key : List.of("critChancePpm", "critMultiplierPpm", "dodgePpm"))
            m.put(key, (int) combatStat(key));
        m.put("cultivation", Long.toString(s.cultivation.floor()));
        m.put("requiredCultivation", stage().path("required").asText());
        m.put("reserve", Long.toString(s.reserve.floor()));
        if (c.has("growth")) {
            var growth = new Growth(this);
            m.put("growth", growth.view());
            m.put("cultivationPerMinute", growth.rate.decimal());
        } else m.put("cultivationPerMinute", basePerMinute().decimal());
        return m;
    }

    Target target(JsonNode args) {
        Target t = new Target(args.path("type").asText(), args.path("targetCode").asText(null));
        if (!valid(t)) throw invalid();
        if (args.has("formula")) {
            if (!isAlchemy(t)) throw invalid();
            var formula = Alchemy.parse(args.path("formula"));
            var recipe = new Alchemy(c, t.targetCode);
            if (!recipe.standard.equals(formula)) t.formula = formula;
            var analysis = batch(t).analysis();
            if (!analysis.valid()) throw rejected(analysis.issues().getFirst());
        }
        return t;
    }

    boolean isAlchemy(Target t) {
        return "CRAFTING".equals(t.type) && c.at("/alchemy/formulas").has(t.targetCode);
    }

    // 活动的药格在开工后不再编辑。一个结算批次内复用验方，避免长离线逐轮重建原料表。
    Alchemy.Batch batch(Target t) {
        if (t != inspected) {
            var recipe = new Alchemy(c, t.targetCode);
            batch = recipe.inspect(t.formula == null ? recipe.standard : t.formula, Alchemy.furnace(this));
            inspected = t;
        }
        return batch;
    }

    JsonNode inputs(Target t) {
        return t.formula == null ? recipe(t).path("inputs") : batch(t).inputs();
    }

    boolean valid(Target t) {
        return switch (t.type) {
            case "CULTIVATION" -> t.targetCode == null;
            case "GATHERING", "CRAFTING" -> t.targetCode != null && !recipe(t).isMissingNode();
            case "STUDY" -> t.targetCode != null && s.arts.containsKey(t.targetCode);
            case "TRADE" -> t.targetCode != null && Commerce.config(this).path("routes").has(t.targetCode);
            case "SECRET" -> t.targetCode != null && c.path("secrets").has(t.targetCode);
            case "HUNTING" -> t.targetCode != null && c.path("monsters").has(t.targetCode);
            default -> false;
        };
    }

    JsonNode recipe(Target t) {
        return c.path("GATHERING".equals(t.type) ? "gathering" : "recipes").path(t.targetCode);
    }
    boolean roundHunt() { return c.path("monsters").path("灰狼").has("minSupply"); }

    private boolean usesHuntRound(Target t) {
        return "SECRET".equals(t.type) || ("HUNTING".equals(t.type) && roundHunt());
    }

    boolean periodic(Target t) { return "GATHERING".equals(t.type) || "CRAFTING".equals(t.type); }

    boolean unlocked(Target t) {
        if ("TRADE".equals(t.type)) return s.stageIndex >= Commerce.config(this).path("routes")
                .path(t.targetCode).path("minStageIndex").asInt();
        if ("SECRET".equals(t.type)) {
            var zone = c.path("secrets").path(t.targetCode);
            return secretLock(zone).isEmpty();
        }
        if ("HUNTING".equals(t.type)) {
            return s.stageIndex >= c.path("monsters").path(t.targetCode).path("minStageIndex").asInt();
        }
        if (!periodic(t)) return true;
        var def = recipe(t);
        return s.skills.getOrDefault(def.path("skill").asText(), new Progress()).level >= def.path("level").asInt()
                && (!def.path("scroll").asBoolean() || s.learnedRecipes.contains(t.targetCode));
    }

    String secretLock(JsonNode zone) {
        int min = zone.path("minStageIndex").asInt();
        // 同境失败次数只可能在首次圆满之后出现，修为回落不重新锁定。
        if (s.stageIndex < min || s.stageIndex == min && zone.path("requireFull").asBoolean()
                && !full() && s.failures == 0) return "需达到" + zone.path("requirement").asText();
        return zone.has("minimumPower") ? rating().requirement(zone) : "";
    }

    boolean same(Target t) {
        return s.activity != null && t.type.equals(s.activity.type) && Objects.equals(t.targetCode, s.activity.targetCode);
    }

    Fraction required() { return new Fraction(stage().path("required").asLong()); }
    Fraction cap() { return required().div(5); }
    boolean full() { return s.stageIndex % 3 == 2 && s.cultivation.compareTo(required()) >= 0; }

    String reason(Target t) {
        if (!valid(t)) return "目标已下架";
        if (t.formula != null) {
            if (!isAlchemy(t)) return "丹方已下架";
            var analysis = batch(t).analysis();
            if (!analysis.valid()) return analysis.issues().getFirst();
        }
        if ("CRAFTING".equals(t.type) && ToolUpgrade.isTool(this, recipe(t))) {
            String why = ToolUpgrade.reason(this, recipe(t));
            if (!why.isEmpty()) return why;
        }
        if (!unlocked(t)) {
            return switch (t.type) {
                case "TRADE" -> "境界不足，商路尚未开放";
                case "SECRET" -> secretLock(c.path("secrets").path(t.targetCode));
                case "HUNTING" -> "需达到斗师前期";
                default -> "技能等级或配方尚未解锁";
            };
        }
        if ("TRADE".equals(t.type)) return s.commerce.reason(this, t);
        if (usesHuntRound(t)) {
            var hunt = new Hunting(this);
            var round = same(t) ? s.activity.huntRound : hunt.estimate(t.targetCode);
            if (!round.winnable()) return "LIMIT".equals(round.duel().outcome())
                    ? "回合耗尽，调整战术后再战" : "预计战败，请调整战术或装备";
            if (!hunt.available(round)) return "SECRET".equals(t.type) ? "缺药停探：回血丹" : "缺药停战：回血丹";
        }
        if (periodic(t)) {
            var def = recipe(t);
            if (Integer.valueOf(0).equals(Production.remainingPills(this, def))) return "已备足终身用量";
            if (equipped(def.path("skill").asText()) == null) return "缺少工具";
            var entries = inputs(t).fields();
            while (entries.hasNext()) {
                var e = entries.next();
                if (owned(e.getKey()) < e.getValue().asLong()) return "材料不足";
            }
        }
        if (t.type.equals("CULTIVATION") && full() && s.reserve.compareTo(cap()) >= 0) return "储备已满";
        if (t.type.equals("STUDY") && s.arts.get(t.targetCode).level >= 10) return "参悟已满级";
        return "";
    }

    Map<String,String> material(String key, long n) {
        long amount = owned(key);
        return Map.of("itemCode", key, "required", Long.toString(n), "owned", Long.toString(amount),
                "shortage", Long.toString(Math.max(0, n - amount)));
    }

    Map<String,Object> preview(Target t) {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("type", t.type);
        result.put("targetCode", t.targetCode);
        String reason = reason(t);
        result.put("available", reason.isEmpty());
        result.put("reason", reason);
        List<Map<String,String>> missing = new ArrayList<>();
        result.put("missing", missing);
        result.put("maxRounds", null);
        result.put("periodMs", 0);
        result.put("successPpm", PPM);
        result.put("extraPpm", 0);
        result.put("rarePpm", 0);
        result.put("savingPpm", 0);
        result.put("qualityPpm", Map.of());
        result.put("nextReward", "");
        result.put("effect", "");
        if ("TRADE".equals(t.type)) {
            var quote = same(t) ? s.commerce.voyage : s.commerce.plan(this, t.targetCode);
            result.put("periodMs", quote.periodMs());
            result.put("nextReward", quote.profit() + " 金币");
            result.put("effect", "冻结本金 " + quote.principal() + " 金币，停止退还");
        }
        if (usesHuntRound(t)) new Hunting(this).preview(t, result, missing);
        if (periodic(t)) new Production(this, t).preview(result, missing);
        if (isAlchemy(t)) {
            var plan = batch(t);
            result.put("inputs", plan.inputs());
            result.put("alchemy", plan.analysis());
            if (!plan.analysis().valid()) result.put("maxRounds", "0");
        }
        return result;
    }

    void start(Target t, Activity previous) {
        Activity a = new Activity();
        a.type = t.type;
        a.targetCode = t.targetCode;
        a.formula = t.formula;
        a.startedAtMs = s.settledAtMs;
        if (previous == null) {
            a.activityId = UUID.randomUUID();
            a.seed = Draw.seed();
        } else {
            byte[] bytes = Draw.hash(previous.seed, previous.activityId.toString(), Long.toString(previous.eventNo),
                    Long.toString(previous.roundNo), Long.toString(s.settledAtMs), a.type, String.valueOf(a.targetCode));
            a.activityId = UUID.nameUUIDFromBytes(bytes);
            a.seed = HexFormat.of().formatHex(bytes);
        }
        s.activity = a;
        segment(s.settledAtMs, s.settledAtMs);
        if ("TRADE".equals(a.type)) s.commerce.depart(this);
        if (usesHuntRound(a)) a.huntRound = new Hunting(this).plan(a.targetCode);
        else if ("HUNTING".equals(a.type)) new Combat(this).tick(true);
    }

    void stop(String cause, boolean auto) {
        Activity a = s.activity;
        if ("TRADE".equals(a.type)) s.commerce.refund(this);
        var def = s.defaultActivity;
        boolean restart = auto && def != null && !same(def) && reason(def).isEmpty()
                && !(c.has("duel") && usesHuntRound(a) && usesHuntRound(def))
                && !(a.type.equals("HUNTING") && def.type.equals("HUNTING"));
        segment(s.settledAtMs, s.settledAtMs).stopReason = cause;
        s.activity = null;
        if (restart) start(def, a);
    }

    void checkEnd() {
        if (s.activity == null) return;
        String reason = reason(s.activity);
        if (!reason.isEmpty()) stop(reason, true);
    }

    Segment segment(long from, long to) {
        var a = s.activity;
        var day = Instant.ofEpochMilli(from).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString();
        Segment last = s.segments.isEmpty() ? null : s.segments.get(s.segments.size() - 1);
        if (last == null || !last.activityId.equals(a.activityId) || !last.configVersion.equals(s.configVersion)
                || !last.day.equals(day)) {
            last = new Segment();
            last.type = a.type;
            last.targetCode = a.targetCode;
            last.activityId = a.activityId;
            last.startedAtMs = a.startedAtMs;
            last.day = day;
            last.configVersion = s.configVersion;
            last.fromMs = from;
            last.total.putAll(a.gains);
            s.segments.add(last);
        }
        last.toMs = to;
        return last;
    }

    void gain(String key, Fraction amount) {
        if (amount.num().signum() == 0) return;
        var seg = s.segments.get(s.segments.size() - 1);
        seg.gains.merge(key, amount, Fraction::add);
        seg.total.put(key, s.activity.gains.merge(key, amount, Fraction::add));
    }

    Fraction studyRate() {
        var base = new Fraction(100 + talent("悟性"), 6_000_000);
        return boosted() ? base.mul(item("悟道果").path("value").asLong()).div(PPM) : base;
    }

    private boolean boosted() {
        return c.has("artXp") && s.studyBoostMs.num().signum() > 0;
    }

    Fraction artExperience(JsonNode def, Progress p, Fraction xp) {
        if (p.level >= 10) return Fraction.ZERO;
        var overflow = advanceLevel(p, xp, level -> Progression.artRequired(c, def, level));
        if (p.level == 10) insightTotals = null;
        return xp.sub(overflow);
    }

    long nextTime(long end) {
        Activity a = s.activity;
        if (a == null) return end;
        Fraction delay;
        switch (a.type) {
            case "TRADE" -> delay = Fraction.ONE.sub(a.progress).mul(s.commerce.voyage.periodMs());
            case "HUNTING", "SECRET" -> {
                if (!roundHunt()) return new Combat(this).nextTime(end);
                delay = Fraction.ONE.sub(a.progress).mul(a.huntRound.periodMs());
            }
            case "CULTIVATION" -> delay = c.has("growth") ? new Growth(this).durationMs()
                    : (full() ? cap().sub(s.reserve).mul(2) : required().sub(s.cultivation))
                    .mul(60_000).div(basePerMinute());
            case "STUDY" -> {
                var p = s.arts.get(a.targetCode);
                delay = new Fraction(Progression.artRequired(c, c.path("arts").path(a.targetCode), p.level)).sub(p.xp).div(studyRate());
                if (boosted() && delay.compareTo(s.studyBoostMs) > 0) delay = s.studyBoostMs;
            }
            default -> delay = Fraction.ONE.sub(a.progress).mul(new Production(this, a).period());
        }
        return Math.min(end, s.settledAtMs + Math.max(1, delay.ceil()));
    }

    // An entire millisecond is committed together. Fractional time left after a round
    // uses the new speed and, when necessary, the activity that naturally followed it.
    int accrue(long end) {
        long start = s.settledAtMs;
        Activity a = s.activity;
        if (a == null) { s.settledAtMs = end; return 1; }
        segment(start, end);
        Fraction remaining = new Fraction(end - start);
        int count = 0;
        while (s.activity != null && remaining.compareTo(Fraction.ZERO) > 0) {
            a = s.activity;
            count++;
            if (a.type.equals("TRADE")) {
                long period = s.commerce.voyage.periodMs();
                var need = Fraction.ONE.sub(a.progress).mul(period);
                if (remaining.compareTo(need) < 0) {
                    a.progress = a.progress.add(remaining.div(period));
                    break;
                }
                remaining = remaining.sub(need);
                s.settledAtMs = end;
                a.progress = Fraction.ZERO;
                segment(end, end);
                s.commerce.complete(this);
            } else if (a.type.equals("HUNTING") || a.type.equals("SECRET")) {
                if (!roundHunt()) break;
                var need = Fraction.ONE.sub(a.progress).mul(a.huntRound.periodMs());
                if (remaining.compareTo(need) < 0) {
                    a.progress = a.progress.add(remaining.div(a.huntRound.periodMs()));
                    break;
                }
                remaining = remaining.sub(need);
                s.settledAtMs = end;
                a.progress = Fraction.ZERO;
                if (remaining.equals(Fraction.ZERO)) segment(end, end);
                new Hunting(this).complete();
            } else if (a.type.equals("CULTIVATION") && c.has("growth")) {
                remaining = new Growth(this).accrue(remaining);
                // 同一毫秒内先处理完换档后的余量，避免提前移除到期增益。
                if (!full() || s.reserve.compareTo(cap()) < 0) continue;
            } else if (a.type.equals("CULTIVATION")) {
                Fraction normal = basePerMinute().div(60_000);
                Fraction potential = remaining.mul(normal);
                Fraction accepted = cultivation(potential, true);
                remaining = potential.sub(accepted).div(normal);
            } else if (a.type.equals("STUDY")) {
                var p = s.arts.get(a.targetCode);
                // 尾毫秒可能同时跨过果效耗尽和圆满，只扣实际参悟的分数时间。
                var rate = studyRate();
                var span = boosted() && remaining.compareTo(s.studyBoostMs) > 0 ? s.studyBoostMs : remaining;
                var earned = artExperience(c.path("arts").path(a.targetCode), p, span.mul(rate));
                var used = earned.div(rate);
                if (boosted()) s.studyBoostMs = s.studyBoostMs.sub(used);
                gain(a.targetCode + "经验", earned);
                remaining = remaining.sub(used);
            } else {
                var production = new Production(this, a);
                Fraction duration = production.period();
                Fraction need = Fraction.ONE.sub(a.progress).mul(duration);
                if (remaining.compareTo(need) < 0) {
                    a.progress = a.progress.add(remaining.div(duration));
                    break;
                }
                remaining = remaining.sub(need);
                a.progress = Fraction.ZERO;
                a.roundNo++;
                if (remaining.equals(Fraction.ZERO)) segment(end, end);
                production.complete();
                if (production.upgrade) {
                    s.settledAtMs = end;
                    stop("升阶完成", true);
                }
            }
            if (remaining.compareTo(Fraction.ZERO) > 0) {
                s.settledAtMs = end;
                checkEnd();
            }
        }
        s.settledAtMs = end;
        return Math.max(1, count);
    }

    // Returns the accepted amount in normal cultivation units (two units per reserve point).
    Fraction cultivation(Fraction amount, boolean training) {
        Fraction left = amount;
        while (!full() && left.compareTo(Fraction.ZERO) > 0) {
            Fraction need = required().sub(s.cultivation);
            Fraction n = left.compareTo(need) < 0 ? left : need;
            s.cultivation = s.cultivation.add(n);
            left = left.sub(n);
            if (training) gain("修为", n);
            if (s.stageIndex % 3 < 2 && s.cultivation.equals(required())) {
                s.stageIndex++;
                s.cultivation = Fraction.ZERO;
                clamp();
            }
        }
        if (training && left.compareTo(Fraction.ZERO) > 0) {
            var need = cap().sub(s.reserve);
            var n = left.div(2).compareTo(need) < 0 ? left.div(2) : need;
            s.reserve = s.reserve.add(n);
            left = left.sub(n.mul(2));
            gain("储备", n);
        }
        return amount.sub(left);
    }

    static Fraction level(Progress p, Fraction amount, boolean art, boolean gathering, boolean mastery) {
        return advanceLevel(p, amount, level -> Progression.requiredXp(art, gathering, mastery, level));
    }

    private static Fraction advanceLevel(Progress p, Fraction amount, java.util.function.IntToLongFunction threshold) {
        p.xp = p.xp.add(amount);
        while (true) {
            long n = threshold.applyAsLong(p.level);
            if (n == 0) {
                Fraction overflow = p.xp;
                p.xp = Fraction.ZERO;
                return overflow;
            }
            if (p.xp.compareTo(new Fraction(n)) < 0) return Fraction.ZERO;
            p.xp = p.xp.sub(new Fraction(n));
            p.level++;
        }
    }
}
