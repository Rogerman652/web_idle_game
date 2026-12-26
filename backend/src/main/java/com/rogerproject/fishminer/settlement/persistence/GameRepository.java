package com.rogerproject.fishminer.settlement.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import com.rogerproject.fishminer.settlement.domain.Fraction;
import com.rogerproject.fishminer.settlement.domain.GameRejection;
import com.rogerproject.fishminer.settlement.domain.GameState;
import com.rogerproject.fishminer.settlement.domain.GameState.Segment;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class GameRepository {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final GameMapper mapper;
    private final ObjectMapper json;
    private final GameConfig config;

    public GameRepository(GameMapper mapper, ObjectMapper json, GameConfig config) {
        this.config = config;
        this.mapper = mapper;
        this.json = json;
    }

    public GameState find(UUID playerId, boolean lock) {
        if (lock && mapper.lock(playerId) == null) return null;
        String row = mapper.load(playerId);
        if (row == null) {
            if (lock) throw new IllegalStateException("存档缺少必要的关联数据");
            return null;
        }
        ObjectNode state = decode(row, ObjectNode.class);
        if (state.path("format").asInt() != 1) {
            throw new GameRejection("CONFIG_UNAVAILABLE", "此存档的扩展格式尚未支持");
        }
        state.remove("format");
        var loaded = json.convertValue(state, GameState.class);
        if (lock && loaded.inventory.stream().anyMatch(st -> st.slot == null
                && config.isTool(loaded.configVersion, st.itemCode))) {
            loaded.toolHistory = mapper.toolHistory(loaded).stream().map(line -> decode(line, Segment.class)).toList();
        }
        return loaded;
    }

    public void insert(GameState state) {
        if (mapper.insertCharacter(state) != 1) throw new IllegalStateException("角色写入失败");
        persist(state);
    }

    public void save(GameState state) {
        // 写入过程中有任何一项失败，由上层事务一并回滚属性、背包、分段、版本和请求结果。
        if (mapper.updateCharacter(state) != 1) throw new IllegalStateException("角色归属或状态版本已变更");
        persist(state);
    }

    private void persist(GameState state) {
        mapper.saveStats(state, encode(state.talents));
        mapper.saveActivity(state, encode(activityPayload(state)));
        String items = encode(state.inventory);
        mapper.removeOldStacks(state, items);
        if (mapper.saveStacks(state, items) != state.inventory.size()) {
            throw new IllegalStateException("物品实例归属或变体不匹配");
        }
        mapper.clearPreviousMethod(state);
        mapper.saveProgress(state, encode(state.skills), encode(state.mastery),
                encode(state.arts), encode(state.learnedRecipes), encode(config.gatheringCodes(state.configVersion)));
        mapper.saveCombat(state);
        // 先关闭已取消、过期或已执行的预览，释放唯一索引，再写入新的待确认预览。
        for (var attempt : state.attempts.values()) {
            mapper.saveAttempt(state, attempt, attempt.result == null ? null : encode(attempt.result));
        }
        if (state.attempt != null) mapper.saveAttempt(state, state.attempt, null);
        if (!state.segments.isEmpty()) {
            Map<UUID, Segment> latest = new LinkedHashMap<>();
            for (Segment segment : state.segments) latest.put(segment.activityId, segment);
            for (Segment segment : latest.values()) mapper.saveRun(state, segment, encode(segment.total));
            mapper.appendSegments(state, encode(state.segments));
        }
    }

    private ObjectNode activityPayload(GameState state) {
        ObjectNode payload = json.createObjectNode().put("format", 1).put("supplyCenti", state.supplyCenti);
        if (state.testClock != null) payload.set("testClock", json.valueToTree(state.testClock));
        if (state.pendingJumpKey != null) payload.put("pendingJumpKey", state.pendingJumpKey.toString());
        payload.set("power", json.valueToTree(state.power));
        payload.set("toxicity", json.valueToTree(state.toxicity));
        payload.set("temperUses", json.valueToTree(state.temperUses));
        payload.set("secretMisses", json.valueToTree(state.secretMisses));
        payload.set("slotEnhancements", json.valueToTree(state.slotEnhancements));
        if (state.guardRounds != 0 || !state.savedFormulas.isEmpty()) {
            var alchemy = payload.putObject("alchemy").put("guardRounds", state.guardRounds);
            alchemy.set("savedFormulas", json.valueToTree(state.savedFormulas));
        }
        if (state.defaultActivity != null && state.defaultActivity.formula != null)
            payload.set("defaultFormula", json.valueToTree(state.defaultActivity.formula));
        if (!state.battlePlans.isEmpty() || state.lastBattle != null) {
            var duels = payload.putObject("duels");
            duels.set("battlePlans", json.valueToTree(state.battlePlans));
            if (state.lastBattle != null) duels.set("lastBattle", json.valueToTree(state.lastBattle));
        }
        if (config.hasEstate(state.configVersion)) {
            var estate = payload.putObject("estate").put("coins", state.coins).put("title", state.title);
            estate.set("discoveries", json.valueToTree(state.discoveries));
            estate.set("kills", json.valueToTree(state.kills));
            estate.set("purchases", json.valueToTree(state.purchases));
            estate.set("buildings", json.valueToTree(state.buildings));
            if (state.commerce.active()) estate.set("commerce", json.valueToTree(state.commerce));
            if (state.gardenReserve != 0) estate.put("gardenReserve", state.gardenReserve);
            if (!state.gardenSell.isEmpty()) estate.set("gardenSell", json.valueToTree(state.gardenSell));
            if (!state.gardenAuto.isEmpty()) estate.set("gardenAuto", json.valueToTree(state.gardenAuto));
            estate.set("plots", json.valueToTree(state.plots));
        }
        var a = state.activity;
        if (a == null) return payload;
        if (a.formula != null) payload.set("formula", json.valueToTree(a.formula));
        payload.set("gains", json.valueToTree(a.gains));
        if (a.huntRound != null) {
            ObjectNode round = json.valueToTree(a.huntRound);
            round.remove("methodCode");
            round.remove("skillCode");
            payload.set("huntRound", round);
        }
        payload.set("events", json.valueToTree(a.events));
        return payload.put("enemyHp", a.enemyHp).put("nextPlayerAtMs", a.nextPlayerAtMs)
                .put("nextEnemyAtMs", a.nextEnemyAtMs).put("respawnAtMs", a.respawnAtMs)
                .put("kills", a.kills).put("eventSeq", a.eventSeq);
    }

    public StoredOperation operation(GameState state, UUID key) {
        String row = mapper.operation(state, key);
        return row == null ? null : decode(row, StoredOperation.class);
    }

    public void recordOperation(GameState state, UUID key, String action, byte[] hash, int status,
                                String code, String message, Map<String, Object> data) {
        ObjectNode result = json.createObjectNode().put("code", code).put("message", message);
        result.set("data", json.valueToTree(data));
        String terminal = status == 202 ? null : encode(result);
        if (mapper.recordOperation(state, key, action, hash, status, terminal) != 1) {
            throw new IllegalStateException("操作指纹不匹配或终态被覆盖");
        }
    }

    public Map<String, Object> report(GameState s, String scope) {
        var day = Instant.ofEpochMilli(s.settledAtMs).atZone(SHANGHAI).toLocalDate();
        long from;
        long to = s.settledAtMs;
        boolean empty = false;
        switch (scope) {
            case "current" -> {
                empty = s.activity == null;
                from = empty ? to : s.activity.startedAtMs;
            }
            case "offline" -> {
                empty = s.offlineFromMs == null;
                from = empty ? to : s.offlineFromMs;
                if (!empty) to = s.offlineToMs;
            }
            case "today" -> from = day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli();
            default -> throw new GameRejection("INVALID_INPUT", "无效的挂机报告范围");
        }

        // 同一活动可能被许多次轮询切成小段，只合并同实例，并在累计后统一格式化余量。
        Map<UUID, Segment> grouped = new LinkedHashMap<>();
        Map<String, Fraction> totals = new TreeMap<>();
        if (!empty) {
            for (String row : segments(s, scope, day)) {
                Segment next = decode(row, Segment.class);
                Segment first = grouped.putIfAbsent(next.activityId, next);
                next.gains.forEach((name, amount) -> totals.merge(name, amount, Fraction::add));
                if (first != null) {
                    first.toMs = next.toMs;
                    first.stopReason = next.stopReason;
                    next.gains.forEach((name, amount) -> first.gains.merge(name, amount, Fraction::add));
                }
            }
        }
        return Map.of("scope", scope, "fromMs", from, "toMs", to, "totals", amounts(totals),
                "segments", grouped.values().stream().map(GameRepository::reportLine).toList());
    }

    protected List<String> segments(GameState state, String scope, LocalDate day) {
        return mapper.segments(state, scope, day);
    }

    private static Map<String, Object> reportLine(Segment segment) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("activityId", segment.activityId.toString());
        line.put("type", segment.type);
        line.put("targetCode", segment.targetCode);
        line.put("fromMs", segment.fromMs);
        line.put("toMs", segment.toMs);
        line.put("stopReason", segment.stopReason);
        line.put("gains", amounts(segment.gains));
        return line;
    }

    private static Map<String, String> amounts(Map<String, Fraction> values) {
        Map<String, String> result = new LinkedHashMap<>();
        values.forEach((key, value) -> result.put(key, value.decimal()));
        return result;
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("存档编码失败", e);
        }
    }

    private <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("存档解码失败", e);
        }
    }
}
