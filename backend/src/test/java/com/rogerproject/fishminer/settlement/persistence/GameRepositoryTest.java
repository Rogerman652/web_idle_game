package com.rogerproject.fishminer.settlement.persistence;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.settlement.domain.Fraction;
import com.rogerproject.fishminer.settlement.domain.GameRejection;
import com.rogerproject.fishminer.settlement.domain.GameState;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GameRepositoryTest {
    private final GameMapper mapper = mock(GameMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final GameRepository repository = new GameRepository(mapper, json,
            mock(com.rogerproject.fishminer.gamedata.GameConfig.class));

    @Test
    void readRejectsUnknownFormatAndPreservesFractions() {
        GameState state = new GameState();
        state.playerId = UUID.randomUUID();
        state.cultivation = new Fraction(1, 3);
        state.activity = new GameState.Activity();
        state.activity.progress = new Fraction(2, 7);
        ObjectNode row = json.valueToTree(state);
        when(mapper.load(state.playerId)).thenReturn(row.put("format", 1).toString(), row.put("format", 2).toString());
        GameState loaded = repository.find(state.playerId, false);
        assertEquals(state.cultivation, loaded.cultivation);
        assertEquals(state.activity.progress, loaded.activity.progress);
        var error = assertThrows(GameRejection.class, () -> repository.find(state.playerId, false));
        assertEquals("CONFIG_UNAVAILABLE", error.code);
    }

    @Test
    void exactTotalsAcrossBatchesRemainSeparateAcrossActivities() throws Exception {
        GameState s = new GameState();
        s.settledAtMs = 30_000;
        var segment = new GameState.Segment();
        segment.activityId = UUID.randomUUID();
        segment.type = "CULTIVATION";
        segment.toMs = 10_000;
        segment.gains.put("修为", new Fraction(1, 3));
        String first = json.writeValueAsString(segment);
        segment.fromMs = 10_000;
        segment.toMs = 20_000;
        segment.gains.put("修为", new Fraction(2, 3));
        segment.stopReason = "切换活动";
        String second = json.writeValueAsString(segment);
        segment.activityId = UUID.randomUUID();
        segment.type = "CRAFTING";
        segment.targetCode = "回血丹";
        segment.stopReason = null;
        segment.gains = Map.of("消耗-凝血草", new Fraction(-3));
        segment.fromMs = 20_000;
        segment.toMs = s.settledAtMs;
        when(mapper.segments(s,"today", LocalDate.of(1970,1,1)))
                .thenReturn(List.of(first, second, json.writeValueAsString(segment)));
        var report = json.valueToTree(repository.report(s, "today"));
        assertEquals(2, report.path("segments").size());
        assertEquals("1", report.at("/segments/0/gains/修为").asText());
        assertEquals("切换活动", report.at("/segments/0/stopReason").asText());
        assertEquals(20_000, report.at("/segments/0/toMs").asLong());
        assertEquals("-3", report.at("/totals/消耗-凝血草").asText());
        assertEquals(List.of(), repository.report(s,"current").get("segments"));
        assertEquals(Map.of(), repository.report(s,"offline").get("totals"));
        assertThrows(GameRejection.class, () -> repository.report(s,"other"));
    }

    @Test
    void allMapperStatementsBindForIdleAndActiveSnapshots() throws Exception {
        var config = new MybatisConfiguration();
        config.addMapper(GameMapper.class);
        var state = new GameState();
        state.playerId = UUID.randomUUID();
        state.worldId = UUID.randomUUID();
        state.characterId = UUID.randomUUID();
        state.name = "青岚";
        state.defaultActivity = null;

        Map<String,Object> args = new HashMap<>();
        args.put("s", state);
        args.put("a", new GameState.Attempt());
        args.put("r", new GameState.Segment());
        args.put("key", UUID.randomUUID());
        args.put("playerId", state.playerId);
        args.put("hash", new byte[32]);
        args.put("day", LocalDate.of(2026,12,12));
        args.put("status", 202);
        args.put("scope", "offline");
        args.put("action", "activities/stop");
        for (var arg : List.of("items","payload","talents","skills","arts","mastery","recipes","gathering","result","gains","rows")) {
            args.put(arg, "{}");
        }
        for (int pass = 0; pass < 2; pass++) {
            for (var method : GameMapper.class.getDeclaredMethods()) {
                var query = config.getMappedStatement(GameMapper.class.getName() + "." + method.getName());
                var sql = query.getBoundSql(args);
                assertFalse(sql.getSql().contains("#{"));
                config.newParameterHandler(query,args,sql).setParameters(mock(PreparedStatement.class));
            }
            state.activity = new GameState.Activity();
            state.activity.activityId = UUID.randomUUID();
            state.defaultActivity = new GameState.Target("CULTIVATION",null);
            state.buffUntilMs = 60_000;
            args.put("scope","current");
            args.put("status",200);
        }
    }
}
