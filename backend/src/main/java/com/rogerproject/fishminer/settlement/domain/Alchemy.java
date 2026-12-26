package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** 标准方同时是药效和最低药力的来源。验方不读写角色，库存和解锁另由生产流程校验。 */
public final class Alchemy {
    public static final int MAX_UNITS = 24;
    private static final Set<String> REQUIRED = Set.of("main", "assistant", "guide");
    private static final Set<String> SLOTS = Set.of("main", "main2", "assistant", "assistant2", "guide");

    public record Dose(String itemCode, int quantity) {}
    public record Furnace(String name, int capacity, int mainSlots, int assistantSlots) {}
    public record Strength(String effect, int required, int actual) {
        int excess() { return Math.max(0, actual - required); }
    }
    public record Analysis(Map<String,Dose> formula, JsonNode fixed, Strength main, Strength assistant,
                           Strength guide, boolean lockedGuide, int heat, int units, int excess,
                           List<String> issues, boolean valid) {}
    record Batch(Analysis analysis, ObjectNode inputs) {}

    final Map<String,Dose> standard;
    final JsonNode herbs, fixed;
    final boolean lockedGuide;

    public static void validate(JsonNode config) {
        AlchemyValidation.check(config);
    }

    Alchemy(JsonNode config, String code) {
        var table = config.path("alchemy");
        var row = table.path("formulas").path(code);
        if (row.isMissingNode()) throw invalid();
        herbs = table.path("herbs");
        fixed = row.path("fixed");
        standard = parse(row.path("standard"));
        lockedGuide = !herbs.has(standard.get("guide").itemCode());
    }

    public static Map<String,Dose> parse(JsonNode source) {
        if (!source.isObject() || source.size() > SLOTS.size()) throw invalid();
        var formula = new LinkedHashMap<String,Dose>();
        for (var entry : source.properties()) {
            var part = entry.getValue();
            var count = part.path("quantity");
            String name = part.path("itemCode").textValue();
            if (!SLOTS.contains(entry.getKey()) || !part.isObject() || part.size() != 2
                    || name == null || name.isBlank() || !count.isInt()
                    || count.intValue() < 1 || count.intValue() > MAX_UNITS) throw invalid();
            formula.put(entry.getKey(), new Dose(name, count.intValue()));
        }
        if (!formula.keySet().containsAll(REQUIRED)) throw invalid();
        return Collections.unmodifiableMap(formula);
    }

    static Furnace furnace(Rules r) {
        var tool = r.equipped("炼丹");
        String name = tool == null ? "" : tool.itemCode;
        var row = r.c.at("/alchemy/furnaces").path(name);
        return new Furnace(name, row.path("capacity").asInt(), row.path("mainSlots").asInt(),
                row.path("assistantSlots").asInt());
    }

    static Map<String,Object> view(Rules r) {
        var data = r.c.path("alchemy");
        var rows = new LinkedHashMap<String,Object>();
        for (var entry : data.path("formulas").properties()) {
            var row = entry.getValue();
            Map<String,Object> info = new LinkedHashMap<>();
            info.put("kind", row.path("kind").asText());
            info.put("standard", row.path("standard"));
            var saved = r.s.savedFormulas.get(entry.getKey());
            if (saved != null) info.put("saved", saved);
            rows.put(entry.getKey(), info);
        }
        var guard = r.item("护心丹");
        return Map.of("herbs", data.path("herbs"), "furnace", furnace(r), "formulas", rows,
                "guardRounds", r.s.guardRounds, "guardLimit", guard.path("guardLimit").asInt(),
                "guardShield", guard.path("value").asInt());
    }

    String effect(String role) {
        return herbs.path(standard.get(role).itemCode()).path(role).asText();
    }

    int minimum(String role) {
        return power(standard.get(role));
    }

    private int power(Dose part) {
        return part.quantity() * herbs.path(part.itemCode()).path("power").asInt(1);
    }

    private static int heat(JsonNode herb) {
        return switch (herb.path("nature").asText()) {
            case "热" -> 1;
            case "寒" -> -1;
            default -> 0;
        };
    }

    private Strength strength(Map<String,Dose> formula, String role, String label, List<String> issues) {
        String expected = effect(role);
        int actual = 0;
        for (String slot : List.of(role, role + "2")) {
            var part = formula.get(slot);
            if (part == null) continue;
            if (!expected.equals(herbs.path(part.itemCode()).path(role).asText())) {
                issues.add(part.itemCode() + "作" + label + "不具备「" + expected + "」药效");
            } else actual += power(part);
        }
        int need = minimum(role);
        if (actual < need) issues.add(label + "还差 " + (need - actual) + " 点" + expected + "药力");
        return new Strength(expected, need, actual);
    }

    Batch inspect(Map<String,Dose> formula, Furnace furnace) {
        var issues = new ArrayList<String>();
        var inputs = (ObjectNode) fixed.deepCopy();
        int heat = 0, units = 0;
        if (formula.containsKey("main2") && furnace.mainSlots() < 2) issues.add("当前丹炉没有第二主药格");
        if (formula.containsKey("assistant2") && furnace.assistantSlots() < 2) issues.add("当前丹炉没有第二辅药格");
        for (var entry : formula.entrySet()) {
            Dose part = entry.getValue();
            String item = part.itemCode();
            boolean guide = "guide".equals(entry.getKey());
            if (!herbs.has(item) && !(guide && lockedGuide && standard.get("guide").itemCode().equals(item)))
                throw invalid();
            // 寒热按格计算。同味跨格时，药力、容量和库存仍然逐份相加。
            if (!guide) heat += heat(herbs.path(item));
            units += part.quantity();
            inputs.put(item, inputs.path(item).asInt() + part.quantity());
        }
        if (units > furnace.capacity()) issues.add("超出炉容量 " + (units - furnace.capacity()) + " 份");
        var main = strength(formula, "main", "主药", issues);
        var assistant = strength(formula, "assistant", "辅药", issues);
        var part = formula.get("guide");
        if (lockedGuide && !standard.get("guide").equals(part))
            issues.add("丹引须用" + standard.get("guide").itemCode() + " ×1");
        String nature = heat > 0 ? "寒" : heat < 0 ? "热" : "平";
        if (lockedGuide && heat != 0) {
            issues.add("丹引固定性平，请调整主辅药材使寒热相抵");
        } else if (!lockedGuide && heat(herbs.path(part.itemCode())) != -Integer.signum(heat)) {
            issues.add((heat > 0 ? "主辅偏热" : heat < 0 ? "主辅偏寒" : "主辅相平") + "，需性" + nature + "药引");
        }
        var guide = new Strength(nature, minimum("guide"), power(part));
        if (guide.actual() < guide.required()) issues.add("药引还差 " + (guide.required() - guide.actual()) + " 点药力");
        int excess = main.excess() + assistant.excess() + guide.excess();
        return new Batch(new Analysis(formula, fixed, main, assistant, guide, lockedGuide, heat, units, excess,
                List.copyOf(issues), issues.isEmpty()), inputs);
    }

    private List<Dose> candidates(Rules r, String role) {
        if (lockedGuide && "guide".equals(role)) return List.of(standard.get(role));
        var options = new ArrayList<Dose>();
        for (var entry : herbs.properties()) {
            var herb = entry.getValue();
            if (!"guide".equals(role) && !effect(role).equals(herb.path(role).asText())) continue;
            int units = Math.ceilDiv(minimum(role), herb.path("power").asInt());
            if (units <= MAX_UNITS && r.owned(entry.getKey()) >= units) options.add(new Dose(entry.getKey(), units));
        }
        return options;
    }

    // 只搜索一主一辅一引。每种组合均要合并同名库存，不能把同一株草同时分给三格。
    private Map<String,Dose> recommend(Rules r) {
        var furnace = furnace(r);
        var mains = candidates(r, "main");
        var assistants = candidates(r, "assistant");
        var guides = candidates(r, "guide");
        Analysis best = null;
        long most = 0;
        for (var main : mains) for (var assistant : assistants) for (var guide : guides) {
            var batch = inspect(Map.of("main", main, "assistant", assistant, "guide", guide), furnace);
            var result = batch.analysis();
            if (!result.valid()) continue;
            long rounds = Production.maxRounds(r, batch.inputs(), null);
            if (rounds == 0) continue;
            if (best == null || rounds > most || rounds == most && (result.excess() < best.excess()
                    || result.excess() == best.excess() && result.units() < best.units())) {
                most = rounds;
                best = result;
            }
        }
        return best == null ? null : best.formula();
    }

    static Map<String,Object> process(Rules r, JsonNode args, boolean save) {
        if (!r.c.has("alchemy")) throw rejected("当前版本尚未开放调方");
        String code = args.path("targetCode").textValue();
        if (code == null) throw invalid();
        var recipe = new Alchemy(r.c, code);
        boolean recommend = args.path("recommend").asBoolean();
        var formula = recommend ? recipe.recommend(r) : args.has("formula") ? parse(args.get("formula")) : null;
        if (save) {
            if (formula == null) throw invalid();
            var analysis = recipe.inspect(formula, furnace(r)).analysis();
            if (!analysis.valid()) throw rejected(analysis.issues().getFirst());
            if (formula.equals(recipe.standard)) r.s.savedFormulas.remove(code);
            else r.s.savedFormulas.put(code, formula);
            return Map.of();
        }
        var target = new GameState.Target("CRAFTING", code);
        target.formula = formula;
        var result = r.preview(target);
        if (recommend) result.put("recommended", formula != null);
        return result;
    }
}
