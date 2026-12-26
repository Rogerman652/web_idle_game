package com.rogerproject.fishminer.settlement.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rogerproject.fishminer.gamedata.GameConfig;
import com.rogerproject.fishminer.settlement.application.GameService;
import com.rogerproject.fishminer.settlement.domain.Fraction;
import com.rogerproject.fishminer.settlement.domain.GameEngine;
import com.rogerproject.fishminer.settlement.domain.GameState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SPRING_PROFILES_ACTIVE", matches = "test")
@Tag("integration")
class GamePersistenceIntegrationTest {
    @Autowired GameRepository repository;
    @Autowired GameService service;
    @Autowired GameConfig config;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transactions;

    private static final long MIDNIGHT = Instant.parse("2026-12-11T16:00:00Z").toEpochMilli();
    private static final byte[] HASH = new byte[32];
    private final UUID key = UUID.randomUUID();
    private GameEngine engine;
    private UUID world;

    @BeforeEach
    void checkDatabase() {
        assertEquals("fishminer_test", db.queryForObject("SELECT current_database()", String.class));
        world = db.queryForObject("SELECT world_id FROM game_world WHERE code='default'", UUID.class);
        engine = new GameEngine(config.releases());
    }

    private UUID player() {
        UUID id = UUID.randomUUID();
        db.update("""
            INSERT INTO player(player_id,login_name,password_hash,recovery_hash,created_at,credentials_updated_at)
            VALUES (?,?,?,?,now(),now())
            """, id, "test" + id.toString().substring(0,8), "unusable", HASH);
        return id;
    }

    private GameState create(UUID player, UUID worldId) {
        var state = engine.newGame(MIDNIGHT - 30_000);
        state.playerId = player;
        state.worldId = worldId;
        state.characterId = UUID.randomUUID();
        state.name = "青岚";
        repository.insert(state);
        return state;
    }

    @Test void customAlchemySurvivesRollbackConcurrentSettlementAndWorldIsolation() throws Exception {
        long now = config.releases().lastKey();
        var other = UUID.randomUUID();
        var recipe = json.createObjectNode().put("targetCode", "回血丹");
        var draft = recipe.putObject("formula");
        for (String pos : List.of("main", "assistant", "guide")) {
            draft.putObject(pos).put("quantity", 1).put("itemCode", pos.equals("guide") ? "聚灵草" : "凝血草");
        }
        var target = recipe.deepCopy().put("type", "CRAFTING");
        var owner = transactions.execute(tx -> {
            var id = player();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(id, other);
            var state = create(id, world);
            assertTrue(engine.advance(state, now));
            for (var code : List.of("凝血草", "聚灵草", "护心丹")) {
                var stack = new GameState.Stack();
                stack.itemCode = code;
                stack.quantity = 5;
                state.inventory.add(stack);
                if (code.equals("护心丹")) engine.execute(state, "inventory/use",
                        json.createObjectNode().put("stackId", stack.stackId.toString()).put("quantity", "1"));
            }
            engine.execute(state, "alchemy/save", recipe);
            engine.execute(state, "activities/start", target);
            engine.execute(state, "activities/default", json.createObjectNode().set("defaultActivity", target));
            assertTrue(engine.advance(state, now + 30_000));
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertEquals(draft, json.valueToTree(state.activity.formula));
            assertEquals(draft, json.valueToTree(state.defaultActivity.formula));
            assertEquals(draft, json.valueToTree(state.savedFormulas.get("回血丹")));
            assertEquals(new Fraction(1, 2), state.activity.progress);
            assertEquals(12, state.guardRounds);
            assertTrue(engine.advance(state, now + 60_000));
            assertEquals(1, state.discoveries.get("回血丹"));
            state.stateVersion++;
            repository.save(state);
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Long> settle = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var state = repository.find(owner, true);
                assertTrue(engine.advance(state, now + 60_000));
                state.stateVersion++;
                repository.save(state);
                return state.activity.roundNo;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(settle);
            var b = pool.submit(settle);
            assertEquals(1L, a.get(15, TimeUnit.SECONDS));
            assertEquals(1L, b.get(15, TimeUnit.SECONDS));
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertEquals(1L, state.discoveries.get("回血丹"));
            var debits = state.activity.gains;
            assertEquals(new Fraction(-2), debits.get("消耗-凝血草"));
            assertEquals(new Fraction(-1), debits.get("消耗-聚灵草"));
            assertEquals(3, state.inventory.stream().filter(i -> i.itemCode.equals("凝血草")).findFirst().orElseThrow().quantity);
            engine.execute(state, "activities/stop", json.createObjectNode().put("activityId", state.activity.activityId.toString()));
            state.stateVersion++;
            repository.save(state);
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertNull(state.activity);
            assertEquals(12, state.guardRounds);
            assertEquals(draft, json.valueToTree(state.defaultActivity.formula));
            assertEquals(draft, json.valueToTree(state.savedFormulas.get("回血丹")));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM activity_state WHERE world_id=? " +
                    "AND (payload->'alchemy' IS NOT NULL OR payload->'defaultFormula' IS NOT NULL)", Integer.class, other));
        });
    }

    @Test void repeatedPillUseIsCommittedOnceAndTheLastLockedShieldReloads() throws Exception {
        var use = json.createObjectNode().put("quantity", "1");
        long now = System.currentTimeMillis();
        UUID owner = transactions.execute(tx -> {
            var id = player();
            var state = create(id, world);
            assertTrue(engine.advance(state, now));
            var stack = new GameState.Stack();
            stack.itemCode = "护心丹";
            stack.quantity = 2;
            state.inventory.add(stack);
            use.put("stackId", stack.stackId.toString());
            state.supplyCenti = 10_000;
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        var barrier = new CyclicBarrier(2);
        Callable<GameService.Result> take = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return service.command(owner, "inventory/use", use, key);
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(take);
            var b = pool.submit(take);
            assertEquals(200, a.get(15, TimeUnit.SECONDS).status());
            assertEquals(200, b.get(15, TimeUnit.SECONDS).status());
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertEquals(12, state.guardRounds);
            assertEquals(1, state.inventory.stream().filter(i -> i.itemCode.equals("护心丹")).findFirst().orElseThrow().quantity);
            engine.execute(state, "activities/start", json.createObjectNode().put("type", "HUNTING").put("targetCode", "灰狼"));
            assertTrue(engine.advance(state, state.settledAtMs + 11 * state.activity.huntRound.periodMs()));
            assertEquals(1, state.guardRounds);
            state.stateVersion++;
            repository.save(state);
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertEquals(6, state.activity.huntRound.duel().openingShield());
            assertEquals(0, engine.hunt(state).duel().openingShield());
            assertTrue(engine.advance(state, state.settledAtMs + state.activity.huntRound.periodMs()));
            assertEquals(0, state.guardRounds);
            assertEquals(6, state.lastBattle.duel().openingShield());
            assertEquals(0, state.activity.huntRound.duel().openingShield());
            state.stateVersion++;
            repository.save(state);
        });
    }

    @Test
    void concurrentUpgradeAfterRollbackChargesOnceInTheCorrectWorld() throws Exception {
        long now = config.releases().lastKey();
        UUID other = UUID.randomUUID();
        UUID owner = transactions.execute(tx -> {
            UUID id = player();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(id, other);
            var state = create(id, world);
            assertTrue(engine.advance(state, now));
            state.skills.get("炼器").level = 10;
            state.skills.get("炼丹").level = 10;
            var stock = new GameState.Stack();
            stock.itemCode = "铁锭";
            stock.quantity = 50;
            state.inventory.add(stock);
            engine.execute(state, "activities/start", json.createObjectNode()
                    .put("type", "CRAFTING").put("targetCode", "二阶丹炉"));
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertTrue(engine.advance(state, now + 120000));
            state.stateVersion++;
            repository.save(state);
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Long> settle = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var state = repository.find(owner, true);
                assertTrue(engine.advance(state, now + 120000));
                assertEquals("CULTIVATION", state.activity.type);
                assertEquals(1L, state.discoveries.get("二阶丹炉"));
                state.stateVersion++;
                repository.save(state);
                return state.inventory.stream().filter(i -> "铁锭".equals(i.itemCode))
                        .findFirst().orElseThrow().quantity;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(settle);
            var b = pool.submit(settle);
            assertEquals(45L, a.get(15, TimeUnit.SECONDS));
            assertEquals(45L, b.get(15, TimeUnit.SECONDS));
        }
        assertEquals("丹炉", db.queryForObject(
                "SELECT item_id FROM inventory_stack WHERE world_id=? AND slot='炼丹'", String.class, other));
    }

    @Test
    void legacyToolRefundUsesActualDebitsOnceAndSurvivesReload() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var owner = player();
            var s = create(owner, world);
            long now = config.releases().lastKey();
            assertTrue(engine.advance(s, now));
            var stack = new GameState.Stack();
            stack.itemCode = "二阶丹炉";
            stack.quantity = 4;
            s.inventory.add(stack);
            var segment = new GameState.Segment();
            segment.type = "CRAFTING";
            segment.targetCode = stack.itemCode;
            segment.configVersion = s.configVersion;
            segment.activityId = UUID.randomUUID();
            segment.day = "2026-12-24";
            segment.startedAtMs = segment.fromMs = segment.toMs = now;
            segment.stopReason = "主动停止";
            segment.gains.put(stack.itemCode, new Fraction(4));
            segment.gains.put("消耗-铁锭", new Fraction(-15));
            segment.gains.put("节省轮次", Fraction.ONE);
            segment.total.putAll(segment.gains);
            s.segments.add(segment);
            s.stateVersion++;
            repository.save(s);
            for (int sync = 0; sync < 2; sync++) {
                var loaded = repository.find(owner, true);
                assertTrue(engine.advance(loaded, now));
                assertEquals(10, loaded.inventory.stream().filter(i -> "铁锭".equals(i.itemCode))
                        .mapToLong(i -> i.quantity).sum());
                assertEquals(1, loaded.inventory.stream().filter(i -> i.itemCode.endsWith("丹炉")).count());
                assertEquals("二阶丹炉", loaded.inventory.stream().filter(i -> "炼丹".equals(i.slot))
                        .findFirst().orElseThrow().itemCode);
                assertFalse(loaded.discoveries.containsKey("铁锭"));
                loaded.stateVersion++;
                repository.save(loaded);
            }
        });
    }

    @Test
    void tradeAndAcceptedOrderSurviveReloadAndRollback() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var owner = player();
            var state = create(owner, world);
            long now = config.releases().lastKey();
            assertTrue(engine.advance(state, now));
            state.coins = 100;
            var offer = json.valueToTree(engine.estate(state)).at("/commerce/offers/0/id").asText();
            engine.execute(state, "estate/action", json.createObjectNode().put("action", "guild.accept")
                    .put("target", offer).put("quantity", "1"));
            engine.execute(state, "activities/start", json.createObjectNode().put("type", "TRADE")
                    .put("targetCode", "乌坦城 → 青山镇"));
            assertTrue(engine.advance(state, now + 900000));
            state.stateVersion++;
            repository.save(state);
            var loaded = repository.find(owner, true);
            assertEquals(state.commerce.voyage, loaded.commerce.voyage);
            assertEquals(state.commerce.accepted, loaded.commerce.accepted);
            assertTrue(engine.advance(loaded, now + 1800000));
            loaded.stateVersion++;
            repository.save(loaded);
            var paid = repository.find(owner, true);
            assertEquals(1800, paid.coins);
            assertEquals(5, paid.commerce.reputation);
            assertEquals(2, paid.commerce.ledger.size());
        });
    }

    @Test
    void concurrentDeliveryPaysExactlyOnceAndRollbackRestoresContract() throws Exception {
        UUID owner = player();
        var body = transactions.execute(tx -> {
            var state = create(owner, world);
            assertTrue(engine.advance(state, Math.max(config.releases().lastKey(), System.currentTimeMillis())));
            var offer = json.valueToTree(engine.estate(state)).at("/commerce/offers/0");
            var stack = new GameState.Stack();
            stack.itemCode = offer.get("item").asText();
            stack.quantity = offer.get("quantity").asLong();
            state.inventory.add(stack);
            var accept = json.createObjectNode().put("action", "guild.accept")
                    .put("target", offer.get("id").asText()).put("quantity", "1");
            engine.execute(state, "estate/action", accept);
            state.stateVersion++;
            repository.save(state);
            return accept.put("action", "guild.deliver");
        });
        String path = "estate/action";
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(owner, path, body, key).status());
            tx.setRollbackOnly();
        });
        var before = transactions.execute(tx -> repository.find(owner, false));
        assertEquals(0, before.coins);
        assertEquals(1, before.commerce.accepted.size());
        var barrier = new CyclicBarrier(2);
        Callable<Integer> deliver = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return service.command(owner, path, body, key).status();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var reply : pool.invokeAll(List.of(deliver, deliver))) assertEquals(200, reply.get());
        }
        assertEquals(422, service.command(owner, path, body, UUID.randomUUID()).status());
        var after = transactions.execute(tx -> repository.find(owner, false));
        assertEquals(300, after.coins);
        assertEquals(20, after.commerce.reputation);
        assertTrue(after.commerce.accepted.isEmpty());
        assertEquals(1, after.commerce.ledger.size());
    }

    private void gather(GameState state) {
        engine.execute(state, "activities/start",
                json.createObjectNode().put("type", "GATHERING").put("targetCode", "凝血草"));
        state.stateVersion++;
        repository.save(state);
    }

    @Test
    void worldsAtomicRollbackAndMidnightResume() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID player = player();
            UUID other = UUID.randomUUID();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            var second = create(player, other);
            var first = create(player, world);
            var another = create(player(), world);
            assertEquals(first.characterId, repository.find(player, true).characterId);
            assertTrue(engine.advance(second, config.releases().lastKey()));
            second.slotEnhancements.put("武器", 3);
            second.wolfKills = 20;
            second.coins = 1000;
            second.commerce.reputation = 800;
            second.purchases.add("采药");
            second.buildings.put("修炼室", 1);
            second.studyBoostMs = new Fraction(11, 3);
            second.power = new Fraction(123, 7);
            second.toxicity = new Fraction(55, 4);
            second.arts.put("赤炎诀", new GameState.Progress());
            second.arts.get("赤炎诀").level = 10;
            assertEquals(10000L, engine.insights(second).get("attack"));
            second.equippedMethod = "赤炎诀";
            second.stateVersion++;
            repository.save(second);
            assertTrue(repository.find(player, true).slotEnhancements.isEmpty());
            assertEquals(0, repository.find(player, true).wolfKills);
            assertEquals(0, repository.find(player, true).coins);
            assertEquals(0, repository.find(player, true).commerce.reputation);
            assertTrue(repository.find(player, true).purchases.isEmpty());
            assertTrue(repository.find(player, true).buildings.isEmpty());
            assertEquals(Fraction.ZERO, repository.find(player, true).power);
            assertEquals(Fraction.ZERO, repository.find(player, true).studyBoostMs);
            assertEquals(Fraction.ZERO, repository.find(player, true).toxicity);
            assertFalse(repository.find(player, true).arts.containsKey("赤炎诀"));
            assertTrue(engine.insights(repository.find(player, true)).isEmpty());
            gather(first);
            assertTrue(engine.advance(first, MIDNIGHT - 15_000));
            first.catchupTargetAtMs = MIDNIGHT;
            first.pendingResume = true;
            first.stateVersion++;
            repository.save(first);
            repository.recordOperation(first, key, "activities/stop", HASH, 202, "SETTLING", "", Map.of());

            var loaded = repository.find(player, true);
            assertEquals(202, repository.operation(loaded, key).status());
            assertNull(repository.operation(second, key));
            assertNull(repository.operation(another, key));
            assertEquals(new Fraction(1, 2), loaded.activity.progress);
            assertEquals(first.activity.seed, loaded.activity.seed);
            assertTrue(loaded.pendingResume);
            assertTrue(engine.advance(loaded, MIDNIGHT + 60_000));
            assertEquals(MIDNIGHT, loaded.settledAtMs);
            assertEquals(1, loaded.activity.roundNo);
            loaded.offlineFromMs = loaded.lastCompletedAtMs;
            loaded.offlineToMs = loaded.lastCompletedAtMs = loaded.settledAtMs;
            loaded.pendingResume = false;
            loaded.stateVersion++;
            repository.save(loaded);
            var after = repository.find(player, false);
            for (String scope : List.of("offline", "today", "current")) {
                var report = json.valueToTree(repository.report(after, scope));
                assertEquals("1", report.at("/totals/成功轮次").asText());
            }
            assertEquals(5, db.queryForObject("SELECT count(*) FROM inventory_stack WHERE world_id=? AND character_id=?",
                    Integer.class, other, second.characterId));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM settlement_segment WHERE world_id=?", Integer.class, other));
        });
    }

    @Test
    void expandedPurchaseRollsBackAndCannotSpendSameCoinsTwice() throws Exception {
        UUID owner = player();
        transactions.executeWithoutResult(tx -> {
            var s = create(owner, world);
            assertTrue(engine.advance(s, Math.max(config.releases().lastKey(), System.currentTimeMillis())));
            s.coins = 40;
            s.stateVersion++;
            repository.save(s);
        });
        var buy = json.createObjectNode().put("action", "market.buy").put("target", "铁锭").put("quantity", "1");
        String path = "estate/action";
        assertEquals(422, service.command(owner, path, buy.deepCopy().put("target", "灵芝"), UUID.randomUUID()).status());
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(owner, path, buy, key).status());
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> assertEquals(40, repository.find(owner, false).coins));
        var barrier = new CyclicBarrier(2);
        Callable<Integer> purchase = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return service.command(owner, path, buy, key).status();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var reply : pool.invokeAll(List.of(purchase, purchase))) assertEquals(200, reply.get());
        }
        assertEquals(422, service.command(owner, path, buy, UUID.randomUUID()).status());
        var saved = transactions.execute(tx -> repository.find(owner, false));
        assertEquals(0, saved.coins);
        assertEquals(1L, saved.discoveries.get("铁锭"));
        assertEquals(1L, saved.inventory.stream().filter(i -> "铁锭".equals(i.itemCode))
                .mapToLong(i -> i.quantity).sum());
    }

    @Test
    void estateCycleSurvivesRollbackReplayAndConcurrentHarvest() throws Exception {
        UUID owner = player();
        String path = "estate/action";
        var sale = json.createObjectNode().put("action", "market.sell").put("target", "凝血草").put("quantity", "2");
        var plant = sale.deepCopy().put("action", "garden.plant").put("target", "1:凝血草").put("quantity", "1");
        var wear = plant.deepCopy().put("action", "book.wear").put("target", "初探山野");
        long gathered = transactions.execute(tx -> {
            var s = create(owner, world);
            assertTrue(engine.advance(s, Math.max(config.releases().lastKey(), System.currentTimeMillis())));
            gather(s);
            assertTrue(engine.advance(s, s.settledAtMs + 60_000));
            engine.execute(s, "activities/stop", json.createObjectNode().put("activityId", s.activity.activityId.toString()));
            s.stateVersion++;
            repository.save(s);
            return s.discoveries.get("凝血草");
        });
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(owner, path, sale, key).status());
            assertEquals(4, repository.find(owner, false).coins);
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> assertEquals(0, repository.find(owner, false).coins));
        assertEquals(200, service.command(owner, path, sale, key).status());
        assertEquals(200, service.command(owner, path, sale, key).status());
        transactions.executeWithoutResult(tx -> assertEquals(4, repository.find(owner, false).coins));
        assertEquals(200, service.command(owner, path, plant, UUID.randomUUID()).status());
        assertEquals(200, service.command(owner, path, wear, UUID.randomUUID()).status());
        var harvest = transactions.execute(tx -> {
            var s = repository.find(owner, true);
            assertEquals(0, s.coins);
            assertEquals("初探山野", s.title);
            var plot = s.plots.get("1");
            engine.execute(s, "activities/start", json.createObjectNode().put("type", "CULTIVATION").putNull("targetCode"));
            assertTrue(engine.advance(s, plot.readyAtMs()));
            s.stateVersion++;
            repository.save(s);
            return plant.deepCopy().put("action", "garden.harvest").put("target", "1:" + plot.plantedAtMs());
        });
        var barrier = new CyclicBarrier(2);
        Callable<Integer> claim = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return service.command(owner, path, harvest, UUID.randomUUID()).status();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(claim, claim));
            int first = results.getFirst().get(), last = results.getLast().get();
            assertEquals(List.of(200, 422), java.util.stream.Stream.of(first, last).sorted().toList());
        }
        var after = transactions.execute(tx -> repository.find(owner, false));
        assertTrue(after.plots.isEmpty());
        assertEquals("CULTIVATION", after.activity.type);
        assertEquals(gathered + 6, after.discoveries.get("凝血草"));
        assertEquals(gathered - 2 + 6, after.inventory.stream().filter(i -> "凝血草".equals(i.itemCode))
                .mapToLong(i -> i.quantity).sum());
    }

    @Test
    void automatedPlotsSurviveRollbackReplayAndConcurrentSync() throws Exception {
        verifyAutomatedPlots(false);
    }

    @Test void autoSalesSurviveRollbackReplayAndConcurrentSync() throws Exception {
        verifyAutomatedPlots(true);
    }

    private void verifyAutomatedPlots(boolean sell) throws Exception {
        UUID owner = player(), other = UUID.randomUUID();
        transactions.executeWithoutResult(tx -> {
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(owner, other);
            var s = create(owner, world);
            assertTrue(engine.advance(s, Math.max(config.releases().lastKey(), System.currentTimeMillis())));
            s.coins = 18;
            s.buildings.put("灵植傀儡", 2);
            s.gardenReserve = 10;
            s.stateVersion++;
            repository.save(s);
        });
        if (sell) {
            var sale = json.createObjectNode().put("action", "garden.sell").put("target", "凝血草:2").put("quantity", "1");
            UUID saleKey = UUID.randomUUID();
            for (int i = 0; i < 2; i++) assertEquals(200, service.command(owner, "estate/action", sale, saleKey).status());
        }
        var auto = json.createObjectNode().put("action", "garden.auto").put("target", "1:凝血草").put("quantity", "1");
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(owner, "estate/action", auto, key).status());
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> assertTrue(repository.find(owner, false).gardenAuto.isEmpty()));
        for (int i = 0; i < 2; i++) assertEquals(200, service.command(owner, "estate/action", auto, key).status());
        long end = transactions.execute(tx -> repository.find(owner, false).plots.get("1").readyAtMs() + 1800000);
        var barrier = new CyclicBarrier(2);
        Callable<Void> sync = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            transactions.executeWithoutResult(tx -> {
                var s = repository.find(owner, true);
                assertTrue(engine.advance(s, end));
                s.stateVersion++;
                repository.save(s);
            });
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var result : pool.invokeAll(List.of(sync, sync))) result.get();
        }
        var after = transactions.execute(tx -> repository.find(owner, false));
        assertEquals(sell ? 26 : 10, after.coins);
        assertEquals(10, after.gardenReserve);
        assertEquals(0, db.queryForObject("SELECT count(*) FROM inventory_stack WHERE world_id=? AND item_id=?",
                Integer.class, other, "凝血草"));
        assertEquals(12L, after.discoveries.get("凝血草"));
        assertEquals(!sell, after.gardenAuto.get("1").paused());
        assertEquals(!sell, after.plots.isEmpty());
        if (sell) {
            assertEquals(2L, after.gardenSell.get("凝血草"));
            assertEquals(2L, after.inventory.stream().filter(i -> "凝血草".equals(i.itemCode))
                    .mapToLong(i -> i.quantity).sum());
        }
    }

    private GameState.Stack addSwords(GameState state, String quality, int attack) {
        var piece = new GameState.Stack();
        piece.itemCode = "铁剑";
        piece.quantity = 2;
        piece.quality = quality;
        piece.stat = "attack";
        piece.value = attack;
        piece.variantKey = "1:" + quality + ":attack:" + attack;
        state.inventory.add(piece);
        return piece;
    }

    @Test
    void batchDismantleIsScopedAtomicAndReplayable() throws Exception {
        var owner = player();
        var input = json.createObjectNode();
        var items = input.putArray("items");
        String path = "equipment/dismantle-batch";
        transactions.executeWithoutResult(tx -> {
            var other = UUID.randomUUID();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            var foreign = create(owner, other);
            var s = create(owner, world);
            assertTrue(engine.advance(s, config.releases().lastKey()));
            assertTrue(engine.advance(foreign, config.releases().lastKey()));
            var spare = addSwords(foreign, "优良", 6);
            var plain = addSwords(s, "普通", 5);
            var good = addSwords(s, "优良", 6);
            s.stateVersion++;
            foreign.stateVersion++;
            repository.save(s);
            repository.save(foreign);
            items.addObject().put("stackId", plain.stackId.toString()).put("quantity", "1");
            var last = items.addObject().put("stackId", spare.stackId.toString()).put("quantity", "2");
            assertEquals(404, service.command(owner, path, input, UUID.randomUUID()).status());
            last.put("stackId", good.stackId.toString());
        });
        transactions.executeWithoutResult(tx -> {
            assertEquals(200, service.command(owner, path, input, key).status());
            assertTrue(repository.find(owner, true).inventory.stream().anyMatch(i -> "炼器精华".equals(i.itemCode)));
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> {
            var restored = repository.find(owner, false);
            assertNull(repository.operation(restored, key));
            assertEquals(4, restored.inventory.stream().filter(i -> "铁剑".equals(i.itemCode)).mapToLong(i -> i.quantity).sum());
        });
        var barrier = new CyclicBarrier(2);
        record Submission(UUID id, int status) {}
        Callable<Submission> change = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            var id = UUID.randomUUID();
            return new Submission(id, service.command(owner, path, input, id).status());
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(change, change));
            var first = results.getFirst().get();
            var second = results.getLast().get();
            assertEquals(List.of(200, 404), java.util.stream.Stream.of(first, second).map(Submission::status).sorted().toList());
            var winner = first.status() == 200 ? first : second;
            var replay = service.command(owner, path, input, winner.id());
            assertEquals(200, replay.status());
            assertEquals(Map.of("炼器精华", "7"), replay.data().get("returns"));
        }
        transactions.executeWithoutResult(tx -> {
            var after = repository.find(owner, false);
            assertEquals(1, after.inventory.stream().filter(i -> "铁剑".equals(i.itemCode)).mapToLong(i -> i.quantity).sum());
            assertEquals(7, after.inventory.stream().filter(i -> "炼器精华".equals(i.itemCode)).mapToLong(i -> i.quantity).sum());
        });
    }

    @Test
    void enhancementRollsBackAndConcurrentRequestsSpendOnce() throws Exception {
        var sword = new GameState.Stack();
        sword.itemCode = "铁剑";
        sword.quantity = 1;
        sword.quality = "普通";
        sword.slot = "武器";
        sword.stat = "attack";
        sword.value = 5;
        sword.variantKey = "1:普通:attack:5";
        UUID owner = transactions.execute(tx -> {
            var id = player();
            var s = create(id, world);
            assertTrue(engine.advance(s, config.releases().lastKey()));
            var essence = new GameState.Stack();
            essence.itemCode = "炼器精华";
            essence.quantity = 20;
            s.inventory.add(essence);
            s.inventory.add(sword);
            s.skills.get("炼器").level = 10;
            s.stateVersion++;
            repository.save(s);
            return id;
        });
        var input = json.createObjectNode().put("stackId", sword.stackId.toString())
                .put("slot","武器").put("quality","普通").put("level",0);
        transactions.executeWithoutResult(tx -> {
            var s = repository.find(owner, true);
            engine.execute(s, "equipment/enhance", input);
            s.stateVersion++;
            repository.save(s);
            assertEquals(1, repository.find(owner,true).slotEnhancements.get("武器"));
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> change = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var s = repository.find(owner, true);
                try {
                    engine.execute(s, "equipment/enhance", input);
                } catch (com.rogerproject.fishminer.settlement.domain.GameRejection e) {
                    assertEquals("REQUIREMENT_NOT_MET", e.code);
                    return false;
                }
                s.stateVersion++;
                repository.save(s);
                return true;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(change, change));
            assertNotEquals(results.getFirst().get(), results.getLast().get());
        }
        transactions.executeWithoutResult(tx -> {
            var s = repository.find(owner,true);
            assertEquals(1, s.slotEnhancements.get("武器"));
            assertEquals(15, s.inventory.stream().filter(i -> "炼器精华".equals(i.itemCode)).findFirst().orElseThrow().quantity);
            engine.execute(s, "equipment/promote", input.deepCopy().put("level",1));
            gather(s);
            var loaded = repository.find(owner,true);
            assertEquals(1, loaded.slotEnhancements.get("武器"));
            assertTrue(loaded.inventory.stream().anyMatch(i -> "武器".equals(i.slot) && "优良".equals(i.quality)));
        });
    }

    @Test
    void masterBreakthroughLocksOneAttemptAndKeepsFirstRealmHistory() throws Exception {
        UUID owner = player();
        var attempt = transactions.execute(tx -> {
            var s = create(owner, world);
            assertTrue(engine.advance(s, config.releases().lastKey()));
            var other = UUID.randomUUID();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(owner, other);
            Map.of("凝血草", 20, "聚灵草", 80, "铁锭", 20, "筑基丹", 2).forEach((name, count) -> {
                var stack = new GameState.Stack();
                stack.itemCode = name;
                stack.quantity = count;
                s.inventory.add(stack);
            });
            s.stageIndex = 2;
            s.cultivation = new Fraction(8470);
            s.failures = 2;
            var first = engine.execute(s, "breakthrough/preview", json.createObjectNode());
            var confirm = json.createObjectNode().put("attemptId", first.get("attemptId").toString());
            assertEquals(true, engine.execute(s, "breakthrough/confirm", confirm).get("success"));
            s.stageIndex = 5;
            s.cultivation = new Fraction(197510);
            s.reserve = new Fraction(39502);
            s.failures = 1;
            var plan = engine.execute(s, "breakthrough/preview", json.createObjectNode().put("pillCode", "筑基丹"));
            assertEquals(1000000, plan.get("successPpm"));
            s.stateVersion++;
            repository.save(s);
            return json.createObjectNode().put("attemptId", plan.get("attemptId").toString());
        });
        transactions.executeWithoutResult(tx -> {
            var s = repository.find(owner, true);
            assertEquals(1, s.failures);
            assertEquals("斗师", s.attempt.targetRealm);
            assertEquals("斗者", s.attempts.values().iterator().next().targetRealm);
            engine.execute(s, "breakthrough/confirm", attempt);
            s.stateVersion++;
            repository.save(s);
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> confirm = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var s = repository.find(owner, true);
                var result = engine.execute(s, "breakthrough/confirm", attempt);
                s.stateVersion++;
                repository.save(s);
                return (Boolean) result.get("success");
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var result : pool.invokeAll(List.of(confirm, confirm))) assertTrue(result.get());
        }
        transactions.executeWithoutResult(tx -> {
            var s = repository.find(owner, true);
            assertEquals(6, s.stageIndex);
            assertEquals(new Fraction(39502), s.cultivation);
            assertEquals(2, s.attempts.size());
            assertNull(s.attempt);
            assertEquals(0, db.queryForObject("SELECT sum(failures) FROM breakthrough_progress WHERE character_id=?",
                    Integer.class, s.characterId));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM breakthrough_attempt WHERE world_id<>? AND attempt_id=?",
                    Integer.class, world, UUID.fromString(attempt.get("attemptId").asText())));
            Map.of("聚灵草", 40L, "铁锭", 10L, "筑基丹", 1L).forEach((name, count) ->
                    assertEquals(count, s.inventory.stream().filter(i -> name.equals(i.itemCode))
                            .findFirst().orElseThrow().quantity));
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"聚灵丹", "悟道果"})
    void concurrentPillAndRollbackPreserveOneDose(String item) throws Exception {
        long now = config.releases().lastKey();
        var pill = new GameState.Stack();
        pill.itemCode = item;
        pill.quantity = 1;
        UUID owner = transactions.execute(tx -> {
            UUID id = player();
            var state = create(id, world);
            assertTrue(engine.advance(state, now));
            state.inventory.add(pill);
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        var input = json.createObjectNode().put("stackId",pill.stackId.toString()).put("quantity","1");
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            engine.execute(state, "inventory/use", input);
            state.stateVersion++;
            repository.save(state);
            var loaded = repository.find(owner,true);
            if (item.equals("悟道果")) assertEquals(new Fraction(900000), loaded.studyBoostMs);
            else assertEquals(new Fraction(500), loaded.power);
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> use = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var state = repository.find(owner, true);
                try {
                    engine.execute(state, "inventory/use", input);
                } catch (com.rogerproject.fishminer.settlement.domain.GameRejection missing) {
                    assertEquals("RESOURCE_NOT_FOUND", missing.code);
                    return false;
                }
                engine.execute(state, "activities/start", json.createObjectNode().put("type","CULTIVATION"));
                assertTrue(engine.advance(state, now + 1));
                state.stateVersion++;
                repository.save(state);
                return true;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(use, use));
            assertNotEquals(results.get(0).get(), results.get(1).get());
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner,true);
            assertFalse(state.inventory.stream().anyMatch(i -> item.equals(i.itemCode)));
            if (item.equals("悟道果")) {
                assertEquals(new Fraction(900000), state.studyBoostMs);
                assertEquals(Fraction.ZERO, state.toxicity);
                return;
            }
            assertEquals(new Fraction(500).sub(new Fraction(25,60000)), state.power);
            assertEquals(new Fraction(15).sub(new Fraction(1,60000)), state.toxicity);
        });
    }

    @Test
    void newGatheringAndAlternativeRecipesKeepDistinctMasteryOnReload() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var owner = player();
            var state = create(owner, world);
            assertTrue(engine.advance(state, config.releases().lastKey()));
            state.mastery.get("血玉参").xp = new Fraction(3);
            state.mastery.get("血玉丹·进阶").xp = new Fraction(5, 2);
            state.stateVersion++;
            repository.save(state);
            assertEquals("GATHERING", db.queryForObject(
                    "SELECT target_type FROM mastery WHERE character_id=? AND target_id='血玉参'",
                    String.class, state.characterId));
            var restored = repository.find(owner, true);
            assertEquals(new Fraction(3), restored.mastery.get("血玉参").xp);
            assertEquals(Fraction.ZERO, restored.mastery.get("血玉丹").xp);
            assertEquals(new Fraction(5, 2), restored.mastery.get("血玉丹·进阶").xp);
        });
    }

    @Test
    void oldRoundAcrossReleaseRestartsWithSeparateColumnsAndCreditsMidnightOnce() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID owner = player();
            long cut = config.releases().entrySet().stream()
            .filter(e -> "test-v8".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
            var state = create(owner, world);
            assertTrue(engine.advance(state, cut - 10000));
            state.supplyCenti = 5000;
            var hunt = json.createObjectNode().put("type","HUNTING").put("targetCode","灰狼");
            engine.execute(state, "activities/start", hunt);
            assertTrue(engine.advance(state, cut));
            state.stateVersion++;
            repository.save(state);
            var old = repository.find(owner, true);
            assertEquals(new Fraction(1,2), old.activity.progress);
            assertNull(old.activity.huntRound.methodCode());
            assertTrue(engine.advance(old, cut + 10000));
            assertEquals(Fraction.ZERO, old.arts.get("纳气诀").xp);
            engine.execute(old, "activities/stop", json.createObjectNode()
                    .put("activityId", old.activity.activityId.toString()));
            old.stateVersion++;
            repository.save(old);

            long midnight = cut + 7 * 3600000;
            assertTrue(engine.advance(old, midnight - 20000));
            old.arts.put("赤炎诀", new GameState.Progress());
            engine.execute(old, "activities/start", hunt);
            assertTrue(engine.advance(old, midnight - 10000));
            engine.execute(old, "arts/equip", json.createObjectNode().put("targetCode","赤炎诀"));
            old.stateVersion++;
            repository.save(old);
            assertEquals("纳气诀", db.queryForObject("""
                    SELECT hunt_method_code FROM activity_state WHERE character_id=?
                    AND (payload->'huntRound'->'methodCode') IS NULL
                    AND (payload->'huntRound'->'skillCode') IS NULL
                    """, String.class, old.characterId));
            var resumed = repository.find(owner,true);
            assertEquals("赤炎诀", resumed.equippedMethod);
            assertTrue(engine.advance(resumed, midnight));
            resumed.offlineFromMs = midnight - 10000;
            resumed.offlineToMs = midnight;
            resumed.stateVersion++;
            repository.save(resumed);
            var saved = repository.find(owner,true);
            assertEquals(new Fraction(1,20), saved.arts.get("纳气诀").xp);
            assertEquals(Fraction.ZERO, saved.arts.get("赤炎诀").xp);
            assertEquals("赤炎诀", saved.activity.huntRound.methodCode());
            for (String scope : List.of("today","current","offline")) {
                var totals = json.valueToTree(repository.report(saved, scope)).path("totals");
                assertEquals("0.05", totals.path("实战经验-纳气诀").asText());
                assertEquals("0.033333", totals.path("实战经验-碎石掌").asText());
                assertEquals("1", totals.path("击败灰狼").asText());
            }
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"8,大斗师,凝元斗晶", "11,斗灵,三元灵心"})
    void failedCrystalAndPityPersistUntilSuccessfulRetry(int index, String realm, String crystal) {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID id = player();
            var state = create(id, world);
            assertTrue(engine.advance(state, config.releases().lastKey()));
            var data = config.version(state.configVersion);
            state.stageIndex = index;
            state.cultivation = new Fraction(data.path("stages").get(index).path("required").asLong());
            state.reserve = state.cultivation.div(5);
            for (var input : data.path("breakthrough").path(realm).path("inputs").properties()) {
                var stack = new GameState.Stack();
                stack.itemCode = input.getKey();
                stack.quantity = input.getValue().asLong();
                state.inventory.add(stack);
            }
            if (index == 11) {
                assertEquals(false, engine.execute(state, "breakthrough/preview", json.createObjectNode()).get("available"));
                var seal = new GameState.Stack();
                seal.itemCode = "三元试炼印记";
                seal.quantity = 10;
                state.inventory.add(seal);
            }
            // 固定两次有效尝试的随机序列，先失败再成功，每次都从持久化的预览恢复。
            for (int i = 0; i < 2; i++) {
                var plan = engine.execute(state, "breakthrough/preview", json.createObjectNode());
                assertEquals(true, plan.get("available"));
                state.attempt.seed = (i == 0 ? "01" : "00").repeat(32);
                state.stateVersion++;
                repository.save(state);
                state = repository.find(id, true);
                var args = json.createObjectNode().put("attemptId", state.attempt.attemptId.toString());
                var result = engine.execute(state, "breakthrough/confirm", args);
                assertEquals(i == 1, result.get("success"));
                state.stateVersion++;
                repository.save(state);
                state = repository.find(id, true);
                assertEquals(i == 0 ? 1 : 0, state.failures);
                assertEquals(index == 11 && i == 0 ? 10 : 0, state.inventory.stream()
                        .filter(st -> "三元试炼印记".equals(st.itemCode)).mapToLong(st -> st.quantity).sum());
                assertEquals(i == 0 ? 1 : 0, state.inventory.stream().filter(st -> crystal.equals(st.itemCode))
                        .mapToLong(st -> st.quantity).sum());
                assertEquals(result.get("success"), engine.execute(state, "breakthrough/confirm", args).get("success"));
            }
            assertEquals(index + 1, state.stageIndex);
            assertEquals(0, db.queryForObject("SELECT failures FROM breakthrough_progress WHERE character_id=? AND target_id=?",
                    Integer.class, state.characterId, realm));
        });
    }

    @Test
    void equipmentPitySurvivesReloadRollbackAndAnotherWorld() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID id = player(), other = UUID.randomUUID();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(id, other);
            var state = create(id, world);
            assertTrue(engine.advance(state, config.releases().lastKey()));
            state.stageIndex = 9;
            state.supplyCenti = 100000;
            state.secretMisses.put("赤焰玄灵剑", 29);
            engine.execute(state, "activities/start", json.createObjectNode()
                    .put("type", "SECRET").put("targetCode", "赤焰地窟·熔岩深谷"));
            state.stateVersion++;
            repository.save(state);
            var loaded = repository.find(id, true);
            assertTrue(loaded.activity.huntRound.gearRoll());
            assertEquals(29, loaded.secretMisses.get("赤焰玄灵剑"));
            long end = loaded.settledAtMs + loaded.activity.huntRound.periodMs();
            assertTrue(engine.advance(loaded, end));
            loaded.stateVersion++;
            repository.save(loaded);
            var after = repository.find(id, true);
            assertTrue(after.secretMisses.isEmpty());
            assertTrue(engine.advance(after, end));
            assertEquals(1, after.inventory.stream().filter(i -> "赤焰玄灵剑".equals(i.itemCode) && i.quality != null)
                    .mapToLong(i -> i.quantity).sum());
            assertEquals(0, db.queryForObject("SELECT count(*) FROM inventory_stack WHERE world_id=? AND item_id=?",
                    Integer.class, other, "赤焰玄灵剑"));
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"test-v22,4800000", "test-v23,4061539"})
    void concurrentSecretRoundAndIdleProgressSurviveReload(String version, long period) throws Exception {
        long cut = config.releases().entrySet().stream()
                .filter(e -> version.equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
        UUID owner = transactions.execute(tx -> {
            UUID id = player();
            var state = create(id, world);
            assertTrue(engine.advance(state, cut));
            state.stageIndex = 11;
            state.failures = 1;
            state.supplyCenti = 100000;
            state.secretMisses.put("地火淬体果", 59);
            state.temperUses.put("石髓液", 2);
            engine.execute(state, "activities/start",
                    json.createObjectNode().put("type","SECRET").put("targetCode","赤焰地窟·核心"));
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        var barrier = new CyclicBarrier(2);
        Callable<Void> sync = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            transactions.executeWithoutResult(tx -> {
                var state = repository.find(owner, true);
                assertEquals(1, state.failures);
                assertEquals(period, state.activity.huntRound.periodMs());
                if (version.equals("test-v23")) {
                    // 首轮 5 回合，原战力耗时 × (6 + 5) / (6 + 7)，两次同步只记一次保底。
                    assertEquals(5, state.activity.huntRound.duel().turnCount());
                } else assertNull(state.activity.huntRound.duel());
                assertTrue(engine.advance(state, cut + period));
                state.stateVersion++;
                repository.save(state);
            });
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var result : pool.invokeAll(List.of(sync, sync))) result.get();
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertEquals(1, state.activity.roundNo);
            assertTrue(state.secretMisses.isEmpty());
            for (String item : List.of("地火灵晶", "地火淬体果"))
                assertEquals(1, state.inventory.stream().filter(i -> item.equals(i.itemCode)).mapToLong(i -> i.quantity).sum());
            engine.execute(state, "activities/stop", json.createObjectNode().put("activityId", state.activity.activityId.toString()));
            state.stateVersion++;
            repository.save(state);
            assertEquals(2, repository.find(owner, true).temperUses.get("石髓液"));
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> assertEquals(1, repository.find(owner, true).activity.roundNo));
    }

    @Test
    void battlePlanInFlightAndLastVictoryRemainSeparateAcrossRollbackAndWorlds() {
        var plan = json.createObjectNode().put("type", "HUNTING").put("targetCode", "灰狼");
        plan.putArray("rotation").addArray().add("SKILL").add("BLOCK");
        long cut = config.releases().lastKey();
        UUID owner = transactions.execute(tx -> {
            UUID id = player(), other = UUID.randomUUID();
            db.update("INSERT INTO game_world(world_id,code,created_at) VALUES(?,?,now())", other, "test-" + other);
            create(id, other);
            var state = create(id, world);
            assertTrue(engine.advance(state, cut));
            state.supplyCenti = 10_000;
            engine.execute(state, "activities/start", json.createObjectNode().put("type", "HUNTING").put("targetCode", "灰狼"));
            engine.execute(state, "combat/tactics", plan);
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        for (boolean rollback : List.of(true, false)) {
            transactions.executeWithoutResult(tx -> {
                var state = repository.find(owner, true);
                assertEquals(List.of(List.of("SKILL", "BLOCK")), state.battlePlans.get("灰狼"));
                assertEquals(665, state.activity.huntRound.costCenti());
                assertNull(state.lastBattle);
                assertEquals(2_000, state.activity.huntRound.periodMs());
                assertTrue(engine.advance(state, cut + 2_000));
                assertEquals(380, state.activity.huntRound.costCenti());
                assertEquals(665, state.lastBattle.costCenti());
                engine.execute(state, "activities/stop", json.createObjectNode().put("activityId", state.activity.activityId.toString()));
                state.stateVersion++;
                repository.save(state);
                if (rollback) tx.setRollbackOnly();
            });
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner, true);
            assertNull(state.activity);
            assertEquals(9335, state.supplyCenti);
            assertEquals(1, state.wolfKills);
            assertEquals(cut + 2_000, state.lastBattle.atMs());
            assertEquals(2, state.lastBattle.duel().turns().size());
            assertEquals(7, state.lastBattle.duel().turns().getFirst().taken());
            assertEquals(380, engine.hunt(state).costCenti());
            assertEquals(0, db.queryForObject("SELECT count(*) FROM activity_state a JOIN game_character c " +
                    "USING(world_id, character_id) WHERE c.player_id=? AND a.world_id<>? AND a.payload->'duels' IS NOT NULL",
                    Integer.class, owner, world));
        });
    }

    @Test
    void concurrentHuntCommitsOnceAndRetainsIdleSupply() throws Exception {
        long cut = config.releases().lastKey();
        UUID owner = transactions.execute(tx -> {
            UUID id = player();
            var state = create(id, world);
            assertTrue(engine.advance(state, cut));
            var pill = new GameState.Stack();
            pill.itemCode = "回血丹";
            pill.quantity = 1;
            state.inventory.add(pill);
            engine.execute(state, "activities/start",
                    json.createObjectNode().put("type","HUNTING").put("targetCode","灰狼"));
            state.stateVersion++;
            repository.save(state);
            return id;
        });
        var barrier = new CyclicBarrier(2);
        Callable<Void> sync = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            transactions.executeWithoutResult(tx -> {
                var state = repository.find(owner,true);
                assertEquals("纳气诀", state.activity.huntRound.methodCode());
                assertEquals("碎石掌", state.activity.huntRound.skillCode());
                assertEquals(665, state.activity.huntRound.costCenti());
                assertTrue(engine.advance(state, cut + 2_000));
                state.stateVersion++;
                repository.save(state);
            });
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var result : pool.invokeAll(List.of(sync, sync))) result.get();
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(owner,true);
            assertEquals(1, state.wolfKills);
            assertEquals(2, state.lastBattle.duel().turnCount());
            assertEquals(cut + 2_000, state.lastBattle.atMs());
            assertEquals(new Fraction(1,200), state.arts.get("纳气诀").xp);
            assertEquals(9335, state.supplyCenti);
            state.studyBoostMs = new Fraction(54321, 7);
            assertFalse(state.inventory.stream().anyMatch(i -> "回血丹".equals(i.itemCode)));
            engine.execute(state,"activities/stop",json.createObjectNode().put("activityId",state.activity.activityId.toString()));
            state.stateVersion++;
            repository.save(state);
            var idle = repository.find(owner,true);
            assertNull(idle.activity);
            assertEquals(9335, idle.supplyCenti);
            assertEquals(new Fraction(54321, 7), idle.studyBoostMs);
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"赤炎诀,test-v8,0", "烈焰诀,test-v7,25", "烈焰诀,test-v8,37"})
    void concurrentMethodLearningAndSlotRollback(String method, String version, int twiceXp) throws Exception {
        boolean inherit = method.equals("烈焰诀");
        UUID id = transactions.execute(tx -> {
            UUID player = player();
            var state = create(player, world);
            long start = config.releases().entrySet().stream().filter(e -> version.equals(e.getValue().path("version").asText()))
                    .findFirst().orElseThrow().getKey();
            assertTrue(engine.advance(state, start));
            state.stageIndex = inherit ? 3 : 1;
            if (inherit) {
                var pre = new GameState.Progress();
                pre.level = 3;
                state.arts.put("赤炎诀", pre);
                var cores = new GameState.Stack();
                cores.itemCode = "一阶魔核";
                cores.quantity = 10;
                state.inventory.add(cores);
            }
            state.wolfKills = 20;
            var hides = new GameState.Stack();
            hides.itemCode = "魔兽皮";
            hides.quantity = inherit ? 65 : 25;
            state.inventory.add(hides);
            state.stateVersion++;
            repository.save(state);
            return player;
        });
        var barrier = new CyclicBarrier(2);
        var target = json.createObjectNode().put("targetCode",method);
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(id, true);
            engine.execute(state, "arts/learn", target);
            state.stateVersion++;
            repository.save(state);
            assertTrue(repository.find(id, false).arts.containsKey(method));
            tx.setRollbackOnly();
        });
        Callable<Boolean> learn = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                var state = repository.find(id, true);
                try {
                    engine.execute(state, "arts/learn", target);
                } catch (com.rogerproject.fishminer.settlement.domain.GameRejection ex) {
                    assertEquals("已学习该功法", ex.getMessage());
                    return false;
                }
                engine.execute(state, "arts/equip", target);
                state.stateVersion++;
                repository.save(state);
                return true;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(learn);
            var second = pool.submit(learn);
            assertNotEquals(first.get(20,TimeUnit.SECONDS), second.get(20,TimeUnit.SECONDS));
        }
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(id, true);
            assertEquals(20, state.wolfKills);
            assertEquals(15, state.inventory.stream().filter(i -> i.itemCode.equals("魔兽皮")).findFirst().orElseThrow().quantity);
            assertEquals(method, state.equippedMethod);
            assertEquals(inherit ? 2 : 1, state.arts.get(method).level);
            assertEquals(new Fraction(twiceXp, 2), state.arts.get(method).xp);
            assertFalse(state.inventory.stream().anyMatch(i -> i.itemCode.equals("一阶魔核")));
            engine.execute(state, "arts/equip", json.createObjectNode().put("targetCode","纳气诀"));
            state.stateVersion++;
            repository.save(state);
            assertEquals("纳气诀", repository.find(id, true).equippedMethod);
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx ->
                assertEquals(method, repository.find(id, false).equippedMethod));
    }

    @Test
    void martialSlotsSurviveReloadAndRollback() {
        UUID playerId = transactions.execute(tx -> {
            UUID id = player();
            var s = create(id, world);
            assertTrue(engine.advance(s, config.releases().lastKey()));
            s.stageIndex = 9;
            for (var name : java.util.List.of("猛虎拳", "铁布衫", "轻身术", "凝神术"))
                s.arts.put(name, new GameState.Progress());
            engine.execute(s, "arts/equip", json.createObjectNode().put("targetCode", "搭配|纳气诀|猛虎拳|铁布衫|轻身术|凝神术"));
            s.stateVersion++;
            repository.save(s);
            return id;
        });
        transactions.executeWithoutResult(tx -> {
            var s = repository.find(playerId, true);
            assertEquals(4, s.equippedSkills.size());
            assertEquals("凝神术", s.equippedSkills.get("SECRET"));
            engine.execute(s, "arts/equip", json.createObjectNode().put("targetCode", "搭配|纳气诀|碎石掌|||"));
            s.stateVersion++;
            repository.save(s);
            assertEquals(1, repository.find(playerId, false).equippedSkills.size());
            tx.setRollbackOnly();
        });
        transactions.executeWithoutResult(tx -> assertEquals("猛虎拳", repository.find(playerId, false).equippedSkills.get("SKILL")));
    }

    @Test
    void simultaneousReplayCreditsExactlyOneRoundAndRollbackDoesNotAdvance() throws Exception {
        UUID player = transactions.execute(tx -> {
            UUID id = player();
            gather(create(id, world));
            return id;
        });
        transactions.executeWithoutResult(tx -> {
            var state = repository.find(player, true);
            assertTrue(engine.advance(state, MIDNIGHT));
            state.stateVersion++;
            repository.save(state);
            repository.recordOperation(state, key, "activities/stop", HASH, 202, "SETTLING", "", Map.of());
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(2);
        Callable<Long> race = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                db.execute("SET LOCAL lock_timeout='5s'");
                var state = repository.find(player, true);
                var old = repository.operation(state, key);
                if (old != null) {
                    assertEquals(200, old.status());
                    return Long.parseLong((String) old.data().get("rounds"));
                }
                assertEquals(0, state.activity.roundNo);
                assertTrue(engine.advance(state, MIDNIGHT));
                long rounds = state.activity.roundNo;
                engine.execute(state, "activities/stop",
                        json.createObjectNode().put("activityId", state.activity.activityId.toString()));
                state.stateVersion++;
                state.lastCompletedAtMs = state.settledAtMs;
                repository.save(state);
                repository.recordOperation(state, key, "activities/stop", HASH, 200,
                        "OK", "已停止", Map.of("rounds", Long.toString(rounds)));
                return rounds;
            });
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(race);
            var b = pool.submit(race);
            assertEquals(1L, a.get(15, TimeUnit.SECONDS));
            assertEquals(1L, b.get(15, TimeUnit.SECONDS));
        }
        transactions.executeWithoutResult(tx -> {
            var finalState = repository.find(player, false);
            assertNull(finalState.activity);
            assertEquals(3, finalState.stateVersion);
            assertEquals("1", json.valueToTree(repository.report(finalState, "today")).at("/totals/成功轮次").asText());
        });
    }
}
