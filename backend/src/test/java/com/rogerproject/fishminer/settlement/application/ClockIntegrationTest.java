package com.rogerproject.fishminer.settlement.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rogerproject.fishminer.gamedata.GameConfig;
import com.rogerproject.fishminer.settlement.domain.GameEngine;
import com.rogerproject.fishminer.settlement.domain.GameState;
import com.rogerproject.fishminer.settlement.persistence.GameRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SPRING_PROFILES_ACTIVE", matches = "test")
@Tag("integration")
class ClockIntegrationTest {
    @Autowired GameRepository repository;
    @Autowired GameConfig config;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transactions;

    @Test void concurrentJumpAfterRollbackMatchesTwoSingleDaysAndLeavesOtherWorldAlone() throws Exception {
        assertEquals("fishminer_test", db.queryForObject("SELECT current_database()", String.class));
        long now = config.releases().lastKey();
        var player = UUID.randomUUID();
        var other = UUID.randomUUID();
        var key = UUID.randomUUID();
        var engine = new GameEngine(config.releases());
        // 仅对独立服务实例模拟云测配置，不在 test 应用注册加速路由。
        var clock = Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC);
        var service = new GameService(repository, config, clock);
        var env = new MockEnvironment().withProperty("PUBLIC_ORIGIN", "http://101.33.205.133:8081")
                .withProperty("spring.datasource.url", "jdbc:postgresql://db:5432/fishminer_dev");
        env.setActiveProfiles("dev");
        service.configureClock(env);
        transactions.executeWithoutResult(tx -> {
            db.update("INSERT INTO player(player_id,login_name,password_hash,recovery_hash,created_at,credentials_updated_at) " +
                    "VALUES(?,?,?,?,now(),now())", player, "test" + player.toString().substring(0, 8), "unused", new byte[32]);
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            var world = db.queryForObject("SELECT world_id FROM game_world WHERE code='default'", UUID.class);
            service.initialize(player, other, UUID.randomUUID(), "青岚", clock.instant());
            service.initialize(player, world, UUID.randomUUID(), "青岚", clock.instant());
            service.command(player, "activities/start", json.createObjectNode()
                    .put("type", "GATHERING").put("targetCode", "凝血草"), UUID.randomUUID());
        });
        var jump = json.createObjectNode().put("advanceMs", 172_800_000);
        var expected = transactions.execute(tx -> repository.find(player, false));
        for (int day = 1; day <= 2; day++) {
            while (!engine.advance(expected, now + day * 86_400_000L)) {
                assertNotNull(expected.catchupTargetAtMs);
            }
        }
        transactions.executeWithoutResult(tx -> {
            service.command(player, GameService.TEST_CLOCK, jump, key);
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(player, false);
            assertEquals(now, state.settledAtMs);
            assertNull(repository.operation(state, key));
        });
        var barrier = new CyclicBarrier(2);
        Callable<Integer> submit = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> service.command(player, GameService.TEST_CLOCK, jump, key).status());
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            int status = first.get(20, TimeUnit.SECONDS);
            assertEquals(status, second.get(20, TimeUnit.SECONDS));
            for (int i = 0; status == 202 && i < 100; i++) {
                status = transactions.execute(tx -> service.command(player, "game/sync", json.createObjectNode(), null).status());
            }
            assertEquals(200, status);
        }
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(player, GameService.TEST_CLOCK, jump, key).status());
            GameState actual = repository.find(player, false);
            assertEquals(now + 172_800_000, actual.testClock.gameAtMs());
            assertEquals(expected.settledAtMs, actual.settledAtMs);
            assertEquals(expected.activity.roundNo, actual.activity.roundNo);
            assertEquals(expected.activity.gains, actual.activity.gains);
            assertNull(actual.pendingJumpKey);
            assertEquals(0, db.queryForObject("SELECT count(*) FROM activity_state WHERE world_id=? " +
                    "AND payload->'testClock' IS NOT NULL", Integer.class, other));
        });
    }
}
