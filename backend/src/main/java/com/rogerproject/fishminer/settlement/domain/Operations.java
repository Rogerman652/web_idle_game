package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import com.rogerproject.fishminer.settlement.domain.GameState.*;
import com.rogerproject.fishminer.settlement.domain.GameState.Stack;
import static com.rogerproject.fishminer.settlement.domain.Rules.*;

/** Inventory, gear and breakthrough checks run on the already settled character. */
final class Operations {
    private final Rules r;
    private final GameState s;

    Operations(Rules r) {
        this.r = r;
        s = r.s;
    }

    private Stack stack(JsonNode args) {
        String id = args.path("stackId").asText();
        return s.inventory.stream().filter(st -> st.stackId.toString().equals(id)).findFirst()
                .orElseThrow(Rules::missing);
    }

    private long quantity(JsonNode args) {
        String n = args.path("quantity").asText();
        if (!n.matches("[1-9][0-9]{0,18}")) throw invalid();
        try {
            return Long.parseLong(n);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    void restore(Stack st) {
        boolean hp = st.itemCode.equals("回血丹");
        if (s.potionReadyAtMs > s.settledAtMs) throw rejected("用药冷却中");
        long max = r.stat(hp ? "maxHp" : "maxQi");
        long current = hp ? s.hp : s.qi;
        if (current >= max) throw rejected(hp ? "生命已满" : "斗气已满");
        long result = Math.min(max, current + r.item(st.itemCode).path("value").asLong());
        r.remove(st, 1);
        if (hp) s.hp = result;
        else s.qi = result;
        s.potionReadyAtMs = s.settledAtMs + r.c.path("combat").path("cooldownMs").asLong();
    }

    void use(JsonNode args) {
        Stack st = stack(args);
        long n = quantity(args);
        if (st.slot != null) throw rejected("不能直接使用已装备物品");
        var item = r.item(st.itemCode);
        if (item.has("temperStat")) {
            int used = s.temperUses.getOrDefault(st.itemCode, 0);
            if (n > item.path("limit").asInt() - used) throw rejected("超过该淬体物终身使用上限");
            r.remove(st, n);
            s.temperUses.put(st.itemCode, used + (int)n);
        } else if ("悟道果".equals(st.itemCode) && r.c.has("artXp")) {
            var balance = s.studyBoostMs.add(new Fraction(item.path("durationMs").asLong()).mul(n));
            if (balance.compareTo(new Fraction(Long.MAX_VALUE)) > 0) throw invalid();
            r.remove(st, n);
            s.studyBoostMs = balance;
        } else if (item.path("supply").asBoolean()) {
            // 只在玩家明确用药后转入余额，留作进阶的成丹不参与自动补给。
            long perPill = item.path("value").asLong() * 100;
            if (n > (9_007_199_254_740_991L - s.supplyCenti) / perPill) throw invalid();
            r.remove(st, n);
            s.supplyCenti += perPill * n;
        } else if ("聚灵丹".equals(st.itemCode) || item.has("toxicity")) {
            if (r.c.has("growth")) {
                new Growth(r).take(st, n);
                return;
            }
            int decay = Math.max(0, s.stageIndex / 3 + 1 - item.path("tier").asInt());
            long dose = Math.max(1, item.path("value").asLong() >> decay);
            Fraction capacity = r.required().sub(s.cultivation);
            for (int i = s.stageIndex + 1; i / 3 == s.stageIndex / 3; i++) {
                capacity = capacity.add(new Fraction(r.c.path("stages").get(i).path("required").asLong()));
            }
            long limit = capacity.div(dose).floor();
            if (n > limit) throw new GameRejection("CULTIVATION_OVERFLOW", "修为会溢出",
                    Map.of("maxUsable", Long.toString(Math.min(st.quantity, limit))));
            r.remove(st, n);
            r.cultivation(new Fraction(dose).mul(n), false);
        } else if ("凝神丹".equals(st.itemCode)) {
            long duration = item.path("durationMs").asLong();
            long from = Math.max(s.settledAtMs, s.buffUntilMs);
            if (n > (Long.MAX_VALUE - from) / duration) throw invalid();
            r.remove(st, n);
            s.buffUntilMs = from + n * duration;
        } else if ("回血丹".equals(st.itemCode) || "回气丹".equals(st.itemCode)) {
            if (n != 1) throw rejected("恢复丹药每次只能使用一颗");
            restore(st);
        } else if (item.has("recipe")) {
            String recipe = item.path("recipe").asText();
            if (n != 1 || s.learnedRecipes.contains(recipe)) throw rejected("该配方只可学习一次");
            r.remove(st, 1);
            s.learnedRecipes.add(recipe);
        } else throw rejected("该物品不能直接使用");
    }

    private void release(Stack worn) {
        var other = r.stack(worn.itemCode, worn.variantKey);
        if (other == null) worn.slot = null;
        else {
            other.quantity = Math.addExact(other.quantity, 1);
            s.inventory.remove(worn);
        }
    }

    private int qualityIndex(Stack st) {
        var qualities = r.c.path("qualities");
        for (int i = 0; i < qualities.size(); i++) {
            if (qualities.get(i).path("name").asText().equals(st.quality)) return i;
        }
        throw new IllegalStateException("未知装备品质");
    }

    private long qualityCost(Stack st, int index, String key) {
        var def = r.item(st.itemCode);
        if (def.has("setName")) {
            return r.c.path("gearSets").path(def.path("setName").asText()).path(key).path(index).asLong();
        }
        return r.c.path("qualities").get(index).path(key).asLong("essence".equals(key) ? 1 : 0);
    }

    Map<String,String> dismantle(Iterable<JsonNode> items, boolean preview) {
        String refund = r.c.has("enhancements") ? "炼器精华" : "铁矿石";
        long capacity = Long.MAX_VALUE - r.owned(refund);
        long amount = 0;
        Map<Stack,Long> selected = new LinkedHashMap<>();
        for (JsonNode item : items) {
            Stack st = stack(item);
            long n = quantity(item);
            if (selected.putIfAbsent(st, n) != null) throw invalid();
            if (st.slot != null || !"装备".equals(r.item(st.itemCode).path("category").asText()) || st.quantity < n)
                throw rejected("仅能分解足量的未穿戴战斗装备");
            long unit = qualityCost(st, qualityIndex(st), "essence");
            if (n > (capacity - amount) / unit) throw rejected("分解返还数量超出上限");
            amount += unit * n;
        }
        if (selected.isEmpty()) throw invalid();
        // 业务拒绝会保留本次结算收益，须在整批复核完成后才能修改库存。
        if (!preview) {
            selected.forEach(r::remove);
            r.give(refund, amount, 0, false);
            r.clamp();
            r.checkEnd();
        }
        return Map.of(refund, Long.toString(amount));
    }

    Map<String,Object> gear(JsonNode args, String action, boolean preview) {
        Stack st = stack(args);
        JsonNode def = r.item(st.itemCode);
        String slot = def.path("slot").asText(null);
        String category = def.path("category").asText();
        if ("工具".equals(category)) throw rejected("工具只能通过升阶提升");
        if (slot == null) throw rejected("不是装备");
        if (action.equals("PROMOTE") || action.equals("ENHANCE")) {
            if (!"装备".equals(category) || !r.c.has("enhancements")) throw rejected("仅可培养战斗装备");
            if (args.has("quantity") && quantity(args) != 1) throw invalid();
            return improve(st, slot, args, action.equals("ENHANCE"), preview);
        }
        boolean dismantle = action.equals("DISMANTLE");
        boolean equip = action.equals("EQUIP");
        if (!dismantle && !equip && !action.equals("UNEQUIP")) throw invalid();
        if (!preview && !dismantle && !slot.equals(args.path("slot").asText())) throw invalid();
        Stack old = r.equipped(slot);
        if (equip) {
            if (st.slot != null) throw rejected("已穿戴此装备");
            if (category.equals("装备") && s.stageIndex / 3 + 1 < def.path("tier").asInt())
                throw rejected("境界不足");
        } else if (!dismantle && old != st) throw rejected("穿戴状态已变");
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("stackId", st.stackId);
        result.put("slot", slot);
        result.put("before", r.attributes());
        result.put("after", dismantle ? r.attributes() : r.attributes(old, equip ? st : null));
        if (preview && !dismantle && r.c.has("duel")) {
            result.put("huntChanges", new Hunting(r).compareGear(old, equip ? st : null, r.enhancement(st)));
        }
        result.put("returns", dismantle ? dismantle(List.of(args), preview) : Map.of());
        if (preview || dismantle) return result;
        if (equip) {
            Stack wear = new Stack();
            wear.itemCode = st.itemCode;
            wear.variantKey = st.variantKey;
            wear.quality = st.quality;
            wear.stat = st.stat;
            wear.value = st.value;
            wear.slot = slot;
            wear.quantity = 1;
            r.remove(st, 1);
            if (old != null) release(old);
            s.inventory.add(wear);
        } else release(old);
        r.clamp();
        r.checkEnd();
        return result;
    }

    private Map<String,Object> improve(Stack st, String slot, JsonNode args, boolean enhance, boolean preview) {
        int level = r.enhancement(st);
        if (!preview && (!slot.equals(args.path("slot").asText()) || level != args.path("level").asInt(-1)
                || !st.quality.equals(args.path("quality").asText()))) throw rejected("装备已变化，请重新预览");
        if (enhance && r.equipped(slot) != st) throw rejected("请先穿戴该部位的装备");

        int index = qualityIndex(st);
        var qualities = r.c.path("qualities");
        var steps = r.c.path("enhancements");
        boolean full = enhance ? level >= steps.size() : index == qualities.size() - 1;
        var step = enhance ? steps.path(level) : qualities.get(index);
        int required = step.path("forgeLevel").asInt();
        long cost = enhance ? step.path("cost").asLong() : qualityCost(st, index, "promoteCost");
        int nextLevel = enhance && !full ? level + 1 : level;
        Stack next = enhance || full ? st : r.createStack(st.itemCode, index + 1);
        String reason = full ? (enhance ? "该部位已强化满级" : "已达传说品质")
                : s.skills.get("炼器").level < required ? "需要炼器 Lv." + required
                : r.owned("炼器精华") < cost ? "炼器精华不足" : "";
        if (!preview && !reason.isEmpty()) throw rejected(reason);

        var result = new LinkedHashMap<String,Object>();
        result.put("stackId", st.stackId);
        result.put("slot", slot);
        result.put("quality", st.quality);
        result.put("nextQuality", next.quality);
        result.put("level", level);
        result.put("nextLevel", nextLevel);
        result.put("requiredLevel", required);
        result.put("material", r.material("炼器精华", cost));
        result.put("available", reason.isEmpty());
        result.put("reason", reason);
        result.put("value", r.contribution(st, level));
        result.put("nextValue", r.contribution(next, nextLevel));
        result.put("before", r.attributes());
        result.put("after", st.slot == null ? result.get("before") : r.attributes(st, next, nextLevel));
        if (preview && st.slot != null && r.c.has("duel")) {
            result.put("huntChanges", new Hunting(r).compareGear(st, next, nextLevel));
        }
        result.put("returns", Map.of());
        if (preview) return result;

        // 穿戴件以新快照原位替换，背包件只拆出一件，原堆中其他装备保持不变。
        if (!enhance && st.slot == null) {
            var target = r.stack(st.itemCode, next.variantKey);
            if (target != null && target.quantity == Long.MAX_VALUE) throw rejected("目标装备数量超出上限");
        }
        r.remove(r.stack("炼器精华", ""), cost);
        if (enhance) s.slotEnhancements.put(slot, nextLevel);
        else if (st.slot == null) {
            r.remove(st, 1);
            r.give(st.itemCode, 1, index + 1, false);
        } else {
            next.slot = slot;
            next.quantity = 1;
            s.inventory.set(s.inventory.indexOf(st), next);
        }
        r.clamp();
        r.checkEnd();
        return result;
    }

    private void archive(String status) {
        if (s.attempt != null) {
            s.attempt.status = status;
            s.attempts.put(s.attempt.attemptId, s.attempt);
            s.attempt = null;
        }
    }

    private GameRejection changed() {
        return new GameRejection("ATTEMPT_CHANGED", "突破条件已改变，请重新预览");
    }

    private Map<String,Object> closedBreakthrough() {
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("attemptId", null);
        out.put("targetRealm", "");
        out.put("pillCode", null);
        for (String key : List.of("successPpm", "basePpm", "pityPpm", "pillPpm")) out.put(key, 0);
        out.put("loss", "0");
        out.put("requiredCultivation", "0");
        out.put("materials", List.of());
        out.put("missing", List.of());
        out.put("available", false);
        out.put("reason", "暂未开放后续突破");
        return out;
    }

    Map<String,Object> breakthrough(String action, JsonNode args) {
        boolean quote = action.equals("quote");
        boolean preview = quote || action.equals("breakthrough/preview");
        boolean confirm = action.equals("breakthrough/confirm");
        if (!preview) {
            if (!confirm && !action.equals("breakthrough/cancel")) throw invalid();
            UUID id;
            try { id = UUID.fromString(args.path("attemptId").asText()); }
            catch (IllegalArgumentException e) { throw invalid(); }
            Attempt previous = s.attempts.get(id);
            if (previous != null && previous.status.equals("DONE") && confirm) return previous.result;
            if (s.attempt == null || !id.equals(s.attempt.attemptId)) throw changed();
            if (!confirm) {
                archive("CANCELLED");
                return Map.of("attemptId", id);
            }
        }
        var stages = r.c.path("stages");
        int next = (s.stageIndex / 3 + 1) * 3;
        if (next >= stages.size()) {
            if (!preview) throw changed();
            return closedBreakthrough();
        }
        String target = stages.get(next).path("realm").asText();
        JsonNode targets = r.c.path("breakthrough");
        JsonNode config = targets.has("item") ? targets : targets.path(target);
        String pill = preview ? args.path("pillCode").asText(null) : s.attempt.pillCode;
        if (pill != null && !config.path("pill").asText().equals(pill)) throw invalid();
        Map<String,Long> inputs = new LinkedHashMap<>();
        String crystal = config.path("crystal").textValue();
        boolean formed = crystal != null && r.owned(crystal) > 0;
        if (formed) inputs.put(crystal, 1L);
        else if (config.has("item")) inputs.put(config.path("item").asText(), config.path("quantity").asLong());
        else config.path("inputs").properties().forEach(e -> inputs.put(e.getKey(), e.getValue().asLong()));
        List<Map<String,String>> materials = new ArrayList<>();
        inputs.forEach((item, count) -> materials.add(r.material(item, count)));
        // 成品仅替代灵晶。印记独立校验，重试时保留，成功才扣除。
        String seal = config.path("seal").textValue();
        int sealCount = config.path("sealCount").asInt();
        if (seal != null) materials.add(r.material(seal, sealCount));
        if (pill != null) materials.add(r.material(pill, 1));
        var missing = materials.stream().filter(m -> !m.get("shortage").equals("0")).toList();
        if (quote) return Map.of("missing", missing);
        String reason = !r.full() ? "修为不足"
                : missing.isEmpty() ? "" : "材料不足";
        long required = stages.get(next - 1).path("required").asLong();
        long loss = new Fraction(required * config.path("lossPpm").asLong(), PPM).ceil();
        int base = config.path("successPpm").asInt();
        int bonus = pill != null ? r.item(pill).path("value").asInt() : 0;
        int step = config.path("pityPpm").asInt();
        int probability = Math.min(PPM, base + bonus + s.failures * step);
        String fingerprint = String.join("|", s.configVersion, target,
                inputs.entrySet().stream().map(e -> e.getKey() + "|" + e.getValue())
                        .collect(java.util.stream.Collectors.joining("|")),
                String.valueOf(pill), Long.toString(required), Integer.toString(probability), Integer.toString(s.failures));
        if (!reason.isEmpty() || s.attempt != null && !s.attempt.fingerprint.equals(fingerprint)) archive("INVALID");
        if (preview) {
            if (reason.isEmpty() && s.attempt == null) {
                s.attempt = new Attempt();
                s.attempt.targetRealm = target;
                s.attempt.pillCode = pill;
                s.attempt.fingerprint = fingerprint;
                s.attempt.seed = Draw.seed();
            }
            Map<String,Object> out = new LinkedHashMap<>();
            out.put("attemptId", s.attempt == null ? null : s.attempt.attemptId);
            out.put("targetRealm", target);
            out.put("pillCode", pill);
            out.put("successPpm", probability);
            out.put("basePpm", base);
            out.put("pityPpm", s.failures * step);
            out.put("pillPpm", bonus);
            out.put("loss", Long.toString(loss));
            out.put("requiredCultivation", Long.toString(required));
            if (crystal != null) out.put("crystal", crystal);
            out.put("materials", materials);
            out.put("missing", missing);
            out.put("available", reason.isEmpty());
            out.put("reason", reason);
            return out;
        }
        if (s.attempt == null) throw changed();
        boolean success = probability >= PPM || r.draw.roll(s.attempt.seed, 1, "breakthrough") < probability;
        // 仅有效确认时凝聚。重试优先复用已返还的成品，避免重复扣除三处原料。
        if (success && seal != null) r.remove(r.stack(seal, ""), sealCount);
        if (success || !formed) inputs.forEach((item, count) -> r.remove(r.stack(item, ""), count));
        if (crystal != null && !formed) {
            if (success) r.discover(crystal, 1);
            else r.give(crystal, 1, 0, false);
        }
        if (pill != null) r.remove(r.stack(pill, ""), 1);
        Fraction restored = s.reserve;
        if (success) {
            s.stageIndex++;
            s.cultivation = s.reserve;
            s.reserve = Fraction.ZERO;
            s.failures = 0;
            r.clamp();
        } else {
            if (restored.compareTo(new Fraction(loss)) > 0) restored = new Fraction(loss);
            s.cultivation = s.cultivation.sub(new Fraction(loss)).add(restored);
            s.reserve = s.reserve.sub(restored);
            s.failures++;
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("attemptId", s.attempt.attemptId);
        result.put("success", success);
        result.put("loss", success ? "0" : Long.toString(loss));
        result.put("restored", restored.decimal());
        result.put("nextSuccessPpm", success ? 0 : Math.min(PPM, base + s.failures * step));
        if (crystal != null) result.put("crystal", crystal);
        result.put("materials", materials);
        s.attempt.result = result;
        archive("DONE");
        r.checkEnd();
        return result;
    }
}
