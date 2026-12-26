package com.rogerproject.fishminer.settlement.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rogerproject.fishminer.common.web.ApiException;
import com.rogerproject.fishminer.common.web.Errors;
import com.rogerproject.fishminer.gamedata.GameConfig;
import com.rogerproject.fishminer.settlement.domain.GameState;
import com.rogerproject.fishminer.settlement.persistence.GameRepository;
import com.rogerproject.fishminer.settlement.persistence.StoredOperation;
import com.rogerproject.fishminer.settlement.web.GameController;
import com.rogerproject.fishminer.settlement.web.TestClockController;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercises web, service and domain together. Real row locks are tested separately on PostgreSQL. */
class GameFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private final UUID player = UUID.randomUUID();
    private final GameRepository repo = mock(GameRepository.class);
    private final Clock clock = mock(Clock.class);
    private final GameService service = new GameService(repo, CONFIG, clock);
    private final Map<UUID,StoredOperation> history = new HashMap<>();
    private GameState state;
    private long now = 1_000_000;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(clock.millis()).thenAnswer(call -> now);
        doAnswer(call -> { state = call.getArgument(0); return null; }).when(repo).insert(any());
        when(repo.find(eq(player), anyBoolean())).thenAnswer(call -> state);
        when(repo.operation(any(), any())).thenAnswer(call -> history.get((UUID) call.getArgument(1)));
        doAnswer(call -> {
            history.put(call.getArgument(1), new StoredOperation(call.getArgument(2), call.getArgument(3),
                call.getArgument(4), call.getArgument(5), call.getArgument(6), call.getArgument(7)));
            return null;
        }).when(repo).recordOperation(any(), any(), any(), any(), anyInt(), any(), any(), any());
        service.initialize(player, UUID.randomUUID(), UUID.randomUUID(), "青岚", Instant.ofEpochMilli(now));
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(player, null, List.of()));
        mvc = MockMvcBuilders.standaloneSetup(new GameController(service)).setControllerAdvice(new Errors()).build();
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private JsonNode call(String path, Object body, UUID key, int expected) throws Exception {
        var request = post("/api/" + path).contentType("application/json").content(JSON.writeValueAsBytes(body));
        if (key != null) request.header("Idempotency-Key", key);
        var response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
        return JSON.readTree(response.getContentAsByteArray());
    }

    private JsonNode action(String path, Object body) throws Exception {
        return call(path, body, UUID.randomUUID(), 200).path("data");
    }

    private JsonNode sync() throws Exception {
        return call("game/sync", Map.of(), null, 200).path("data");
    }

    private MockEnvironment clockEnvironment(boolean cloud) {
        var env = new MockEnvironment()
                .withProperty("PUBLIC_ORIGIN", cloud ? "http://101.33.205.133:8081" : "http://localhost:5173")
                .withProperty("spring.datasource.url", "jdbc:postgresql://" + (cloud ? "db" : "127.0.0.1") + ":5432/fishminer_dev");
        env.setActiveProfiles("dev");
        return env;
    }

    @Test void clockOnlyEnabledForMatchingDevEnvironments() {
        for (boolean cloud : List.of(false, true)) {
            var env = clockEnvironment(cloud);
            assertTrue(TestClockEnabled.enabled(env));
            env.setProperty("FM_TEST_CLOCK", "false");
            assertFalse(TestClockEnabled.enabled(env));
            env.setProperty("FM_TEST_CLOCK", "true");
            assertTrue(TestClockEnabled.enabled(env));
            env.setActiveProfiles("test");
            assertFalse(TestClockEnabled.enabled(env));
            env.setActiveProfiles("dev");
            env.setProperty("PUBLIC_ORIGIN", "http://localhost:8081");
            assertFalse(TestClockEnabled.enabled(env));
            env.setProperty("PUBLIC_ORIGIN", clockEnvironment(!cloud).getRequiredProperty("PUBLIC_ORIGIN"));
            assertFalse(TestClockEnabled.enabled(env));
        }
    }

    private void useClock(MockEnvironment env) {
        service.configureClock(env);
        mvc = MockMvcBuilders.standaloneSetup(new GameController(service), new TestClockController(service, env))
                .defaultRequest(post("/").with(req -> { req.setRemoteAddr("172.18.0.5"); return req; }))
                .setControllerAdvice(new Errors()).build();
    }

    @Test void clockChecksOriginAuthenticationAndArgumentsBeforeAdvancing() throws Exception {
        var body = Map.of("advanceMs", 172_800_000);
        useClock(clockEnvironment(false));
        call(GameService.TEST_CLOCK, body, UUID.randomUUID(), 403);
        useClock(clockEnvironment(true));
        call(GameService.TEST_CLOCK, body, null, 400);
        call(GameService.TEST_CLOCK, Map.of("advanceMs", 172_800_001), UUID.randomUUID(), 400);
        call(GameService.TEST_CLOCK, Map.of("advanceMs", 172_800_000, "speedPpm", 1_000_000), UUID.randomUUID(), 400);
        SecurityContextHolder.clearContext();
        call(GameService.TEST_CLOCK, body, UUID.randomUUID(), 401);
        assertNull(state.testClock);
    }

    @Test void cloudClockAddsTwoDaysOnceRegardlessOfSpeedAndRestoresNormalTime() throws Exception {
        var env = clockEnvironment(true);
        useClock(env);
        assertEquals(1_000_000, sync().at("/snapshot/testSpeedPpm").asLong());
        action(GameService.TEST_CLOCK, Map.of("speedPpm", 3_600_000_000L));
        now += 1_000;
        var key = UUID.randomUUID();
        var jump = Map.of("advanceMs", 172_800_000);
        var result = call(GameService.TEST_CLOCK, jump, key, 200).at("/data/snapshot");
        long target = 1_000_000L + 3_600_000 + 172_800_000;
        assertEquals(target, result.path("settledAtMs").asLong());
        assertEquals(3_600_000_000L, result.path("testSpeedPpm").asLong());
        now += 500;
        assertEquals(result, call(GameService.TEST_CLOCK, jump, key, 200).at("/data/snapshot"));
        call(GameService.TEST_CLOCK, Map.of("advanceMs", 86_400_000), key, 409);
        assertEquals(target, state.settledAtMs);
        action(GameService.TEST_CLOCK, Map.of("speedPpm", 1_000_000));
        assertEquals(target + 1_800_000, state.settledAtMs);
        now += 100;
        assertEquals(target + 1_800_100, sync().at("/snapshot/settledAtMs").asLong());
        service.configureClock(env.withProperty("FM_TEST_CLOCK", "false"));
        assertFalse(sync().path("snapshot").has("testSpeedPpm"));
        call(GameService.TEST_CLOCK, jump, UUID.randomUUID(), 404);
    }

    @Test void alchemyAndPillPreviewsAreReadOnlyAndRequestsAreIdempotent() throws Exception {
        now = CONFIG.releases().lastKey();
        var first = sync().path("snapshot");
        assertEquals(28, first.at("/alchemy/formulas").size());
        assertEquals(22, first.at("/alchemy/herbs").size());
        var plan = JSON.createObjectNode().put("targetCode", "回血丹");
        var f = (com.fasterxml.jackson.databind.node.ObjectNode) first.at("/alchemy/formulas/回血丹/standard").deepCopy();
        f.withObject("guide").put("itemCode", "聚灵草");
        plan.set("formula", f);
        var previous = JSON.valueToTree(state);
        now += 4000;
        var quote = call("alchemy/preview", plan, null, 200).path("data");
        assertTrue(quote.at("/alchemy/valid").asBoolean());
        assertFalse(quote.path("available").asBoolean());
        assertEquals(2, quote.at("/inputs/凝血草").intValue());
        assertEquals(2, quote.path("missing").size());
        assertFalse(quote.toString().contains("seed"));
        assertEquals(previous, JSON.valueToTree(state));
        call("alchemy/save", plan, null, 400);
        var key = UUID.randomUUID();
        var saved = call("alchemy/save", plan, key, 200).path("data");
        assertEquals(f, saved.at("/snapshot/alchemy/formulas/回血丹/saved"));
        assertNull(state.activity);
        var request = plan.deepCopy().put("type", "CRAFTING");
        call("activities/start", request, UUID.randomUUID(), 422);
        assertNull(state.activity);
        for (String name : List.of("凝血草", "聚灵草", "护心丹")) {
            var stack = new GameState.Stack();
            stack.itemCode = name;
            stack.quantity = 6;
            state.inventory.add(stack);
        }
        var started = action("activities/start", request);
        assertEquals(f, started.at("/snapshot/activity/formula"));
        assertEquals(2, started.at("/snapshot/activity/inputs/凝血草").intValue());
        assertEquals(1, started.at("/snapshot/activity/inputs/聚灵草").intValue());
        assertEquals("3", started.at("/snapshot/activity/maxRounds").asText());
        assertEquals(f, action("activities/default", Map.of("defaultActivity", request)).at("/snapshot/defaultActivity/formula"));
        var potion = state.inventory.stream().filter(st -> st.itemCode.equals("护心丹")).findFirst().orElseThrow();
        var use = Map.of("stackId", potion.stackId, "quantity", "2");
        long version = state.stateVersion;
        now += 60_000;
        var prediction = call("inventory/use-preview", use, null, 200);
        assertEquals("24", prediction.at("/data/changes/0/after").asText());
        assertEquals(version, state.stateVersion);
        assertEquals(0, state.activity.roundNo);
        assertEquals(0, state.guardRounds);
        var useKey = UUID.randomUUID();
        var used = call("inventory/use", use, useKey, 200);
        assertEquals(24, state.guardRounds);
        assertEquals(4, potion.quantity);
        assertEquals(1, state.activity.roundNo);
        assertEquals(used.path("data"), call("inventory/use", use, useKey, 200).path("data"));
        assertEquals(24, state.guardRounds);
        assertEquals(saved, call("alchemy/save", plan, key, 200).path("data"));
        plan.withObject("/formula/guide").put("itemCode", "凝血草");
        call("alchemy/save", plan, key, 409);
    }

    @Test void rejectForgedAlchemyPayloadsBeforeTheOriginalActivityCanBeReplaced() throws Exception {
        now = CONFIG.releases().lastKey();
        var f = (com.fasterxml.jackson.databind.node.ObjectNode) sync().at("/snapshot/alchemy/formulas/回血丹/standard").deepCopy();
        var plan = JSON.createObjectNode().put("targetCode", "回血丹");
        plan.set("formula", f);
        var fields = List.of("alchemy/preview", "alchemy/save", "activities/start");
        for (var path : fields) {
            var body = plan.deepCopy();
            if (path.startsWith("activities/")) body.put("type", "CRAFTING");
            for (Object bad : List.of(0, -1, 25, 9999999999999L, 1.5, "1", true, Map.of())) {
                var modified = body.deepCopy();
                modified.withObject("/formula/main").set("quantity", JSON.valueToTree(bad));
                call(path, modified, UUID.randomUUID(), 400);
            }
            var forged = body.deepCopy();
            forged.withObject("/formula/main").put("power", 9999);
            call(path, forged, UUID.randomUUID(), 400);
            call(path, body.deepCopy().put("successPpm", 1000000), UUID.randomUUID(), 400);
            var missing = body.deepCopy();
            missing.withObject("formula").remove("guide");
            call(path, missing, UUID.randomUUID(), 400);
            call(path, body.deepCopy().put("targetCode", "铁锭"), UUID.randomUUID(), 400);
        }
        call("alchemy/preview", plan.deepCopy().put("recommend", true), null, 400);
        call("inventory/use-preview", Map.of("stackId", UUID.randomUUID(), "quantity", "1"), null, 404);
        call("inventory/use-preview", Map.of("stackId", UUID.randomUUID(), "quantity", 1), null, 400);
        var mismatch = plan.deepCopy();
        mismatch.withObject("/formula/guide").put("itemCode", "赤阳花");
        assertFalse(call("alchemy/preview", mismatch, null, 200).at("/data/alchemy/valid").asBoolean());
        call("alchemy/save", mismatch, UUID.randomUUID(), 422);
        call("activities/start", mismatch.put("type", "CRAFTING"), UUID.randomUUID(), 422);
        assertTrue(state.savedFormulas.isEmpty());
        assertNull(state.activity);
    }

    @Test void previewDoesNotAdvanceAndTacticsReplayDoesNotChangeASecondTime() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        var plan = Map.of("type", "HUNTING", "targetCode", "灰狼", "rotation", List.of(List.of("SKILL", "BLOCK")));
        long version = state.stateVersion;
        long settled = state.settledAtMs;
        now += 2_000;
        var preview = call("combat/preview", plan, null, 200).at("/data/battle");
        assertEquals(380, preview.path("costCenti").asLong());
        assertEquals(2, preview.at("/duel/turns").size());
        assertEquals(6, preview.path("actions").size());
        assertFalse(preview.toString().contains("seed"));
        assertEquals(version, state.stateVersion);
        assertEquals(settled, state.settledAtMs);
        assertTrue(state.battlePlans.isEmpty());
        call("combat/tactics", plan, null, 400);
        var key = UUID.randomUUID();
        var saved = call("combat/tactics", plan, key, 200).path("data");
        assertEquals(now, state.settledAtMs);
        assertEquals(380, saved.at("/snapshot/hunt/costCenti").asLong());
        assertTrue(saved.at("/snapshot/methodCatalog/碎石掌/combatArt/effect").asText().contains("护甲"));
        var reset = Map.of("type", "HUNTING", "targetCode", "灰狼", "rotation", List.of());
        call("combat/tactics", reset, key, 409);
        action("combat/tactics", reset);
        assertEquals(saved, call("combat/tactics", plan, key, 200).path("data"));
        assertTrue(state.battlePlans.isEmpty());
        assertNull(state.activity);
    }

    @Test void forgedDamageAndUnknownCommandsNeverBecomePlans() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        for (var path : List.of("combat/preview", "combat/tactics")) {
            for (Object rotation : List.of("SKILL", List.of("SKILL"), List.of(List.of(3)),
                    List.of(List.of("SKILL", "SKILL", "SKILL")), List.of(List.of("NONE")),
                    List.of(List.of("FOCUS", "FOCUS")), Collections.nCopies(13, List.of()))) {
                call(path, Map.of("type", "HUNTING", "targetCode", "灰狼", "rotation", rotation), UUID.randomUUID(), 400);
            }
            call(path, Map.of("type", "HUNTING", "targetCode", "灰狼", "rotation", List.of(), "hp", 0), UUID.randomUUID(), 400);
            call(path, Map.of("type", "SECRET", "targetCode", "灰狼", "rotation", List.of()), UUID.randomUUID(), 400);
        }
        assertTrue(state.battlePlans.isEmpty());
    }

    @Test
    void tradeApiAndFillReplayKeepTheSameBalance() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        state.coins = 100;
        var road = Map.of("type", "TRADE", "targetCode", "乌坦城 → 青山镇");
        var reply = action("activities/start", road);
        assertEquals("0", reply.at("/snapshot/market/coins").asText());
        assertEquals(100, reply.at("/snapshot/commerce/voyage/principal").asInt());
        assertEquals(6, reply.at("/snapshot/commerce/offers").size());
        now += 3600000;
        var fill = Map.of("action", "market.fill", "target", "BREAK;;凝血草:20:10;200", "quantity", "1");
        var id = UUID.randomUUID();
        var paid = call("estate/action", fill, id, 200);
        assertEquals("3400", paid.at("/data/snapshot/market/coins").asText());
        assertEquals(paid.path("data"), call("estate/action", fill, id, 200).path("data"));
        assertEquals(20, state.discoveries.get("凝血草"));
        assertEquals("TRADE", state.activity.type);
        assertNull(state.attempt);
    }

    @Test
    void estateApiSettlesBeforeTradeAndRejectsForgedFields() throws Exception {
        now = CONFIG.releases().lastKey();
        String path = "estate/action";
        var first = action("activities/start", Map.of("type", "GATHERING", "targetCode", "凝血草"));
        var entries = first.at("/snapshot/book/entries");
        assertEquals(229, entries.size());
        assertTrue(entries.findValuesAsText("name").containsAll(List.of("澄脉丹", "玉髓丹", "护心丹", "开窍丹")));
        assertEquals("0", first.at("/snapshot/market/coins").asText());
        assertEquals(1, first.at("/snapshot/garden/fieldCount").asInt());
        var trade = JSON.createObjectNode().put("action", "market.sell").put("target", "凝血草").put("quantity", "2");
        now += 60_000;
        call(path, trade, null, 400);
        call(path, trade.deepCopy().put("price", 100), UUID.randomUUID(), 400);
        call(path, trade.deepCopy().put("quantity", -1), UUID.randomUUID(), 400);
        var id = UUID.randomUUID();
        var result = call(path, trade, id, 200);
        assertEquals("4", result.at("/data/snapshot/garden/coins").asText());
        assertEquals(result.path("data"), call(path, trade, id, 200).path("data"));
        assertEquals(4, state.coins);
        assertEquals("GATHERING", state.activity.type);
        assertFalse(result.toString().contains("seed"));
    }

    @Test
    void secretPreviewAndStartUseCurrentGateAndNeverExposeSeeds() throws Exception {
        now = CONFIG.releases().lastKey();
        var snapshot = sync().path("snapshot");
        assertEquals(8, snapshot.path("tempering").size());
        assertEquals(3, snapshot.at("/tempering/玉髓丹/limit").asInt());
        assertEquals("maxQi", snapshot.at("/tempering/开窍丹/stat").asText());
        var zones = snapshot.path("availableActivities").findValues("secret");
        assertEquals(13, zones.size());
        var response = mvc.perform(get("/api/activities/preview").param("type","SECRET")
                .param("targetCode","赤焰地窟·外围")).andExpect(status().isOk()).andReturn().getResponse();
        var preview = JSON.readTree(response.getContentAsByteArray()).path("data");
        assertFalse(preview.path("available").asBoolean());
        assertEquals(80, preview.at("/secret/required").asInt());
        assertNull(state.activity);
        state.stageIndex = 8;
        state.cultivation = new com.rogerproject.fishminer.settlement.domain.Fraction(3047230);
        state.supplyCenti = 10000;
        var started = action("activities/start", Map.of("type","SECRET", "targetCode","赤焰地窟·外围"));
        assertEquals("SECRET", started.at("/snapshot/activity/type").asText());
        assertFalse(started.toString().contains("seed"));
    }

    @Test
    void webToEngineInventoryAndFirstBreakthrough() throws Exception {
        var initial = JSON.valueToTree(service.snapshot(player));
        assertEquals(5, initial.path("tools").size());
        assertEquals("66", initial.at("/attributes/cultivationPerMinute").textValue());
        assertTrue(initial.path("activity").isNull());
        assertFalse(initial.has("playerId"));
        var started = action("activities/start", Map.of("type","GATHERING","targetCode","凝血草"));
        assertFalse(started.toString().contains("seed"));
        assertEquals(30_000, started.at("/snapshot/activity/periodMs").asInt());
        now += 600_000;
        Map<String,String> training = new HashMap<>();
        training.put("type","CULTIVATION");
        training.put("targetCode",null);
        action("activities/start", training);
        now += 8_400_000;
        var ready = sync().path("snapshot");
        assertEquals("后期", ready.path("stage").asText());
        assertEquals("660", ready.at("/attributes/reserve").asText());
        assertTrue(ready.path("activity").isNull());
        var preview = call("breakthrough/preview", Collections.singletonMap("pillCode", null), null, 200).path("data");
        assertTrue(preview.path("available").asBoolean());
        assertEquals(800_000, preview.path("successPpm").asInt());
        assertEquals("20", preview.at("/materials/0/required").asText());
        var request = Map.of("attemptId", preview.path("attemptId").asText());
        long before = herbs();
        var first = action("breakthrough/confirm", request);
        var replay = action("breakthrough/confirm", request);
        assertTrue(first.path("success").isBoolean());
        assertEquals(first.path("success"), replay.path("success"));
        assertEquals(before - 20, herbs());
    }

    @Test void batchPreviewIsReadOnlyAndCommitSettlesOnceWithoutChangingActivity() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        action("activities/start", Map.of("type", "GATHERING", "targetCode", "凝血草"));
        // 固定采药随机序列，避免额外掉落干扰单次结算断言。
        state.activity.seed = "00".repeat(32);
        var activity = state.activity.activityId;
        var sword = new GameState.Stack();
        sword.itemCode = "铁剑";
        sword.quality = "普通";
        sword.quantity = 20;
        var armor = new GameState.Stack();
        armor.itemCode = "铁甲";
        armor.quality = "优良";
        armor.quantity = 5;
        state.inventory.addAll(List.of(sword, armor));
        String path = "equipment/dismantle-batch";
        var first = Map.of("stackId", sword.stackId, "quantity", "20");
        var second = Map.of("stackId", armor.stackId, "quantity", "5");
        var body = Map.of("items", List.of(first, second));
        long before = state.settledAtMs;
        int records = history.size();
        now += 30_000;
        var read = call(path + "/preview", body, null, 200);
        assertEquals("35", read.at("/data/returns/炼器精华").asText());
        assertEquals(before, state.settledAtMs);
        assertEquals(records, history.size());
        assertEquals(20, sword.quantity);
        call(path, body, null, 400);
        call(path, Map.of("items", List.of()), UUID.randomUUID(), 400);
        for (var bad : List.of(first, Map.of("stackId", armor.stackId, "quantity", 1),
                Map.of("stackId", armor.stackId, "quantity", "1", "quality", "优良"),
                Map.of("stackId", armor.stackId, "quantity", "01"))) {
            call(path + "/preview", Map.of("items", List.of(first, bad)), null, 400);
            call(path, Map.of("items", List.of(first, bad)), UUID.randomUUID(), 400);
        }
        armor.quantity = 4;
        call(path, body, UUID.randomUUID(), 422);
        assertEquals(20, sword.quantity);
        assertEquals(4, armor.quantity);
        assertEquals(1, state.activity.roundNo);
        assertEquals(1, herbs());
        armor.quantity = 5;
        var key = UUID.randomUUID();
        var result = call(path, body, key, 200).path("data");
        assertEquals("35", result.at("/returns/炼器精华").asText());
        assertEquals(activity, state.activity.activityId);
        assertEquals(result, call(path, body, key, 200).path("data"));
        call(path, Map.of("items", List.of(first)), key, 409);
        call(path, body, UUID.randomUUID(), 404);
        assertEquals(35, state.inventory.stream().filter(i -> "炼器精华".equals(i.itemCode)).mapToLong(i -> i.quantity).sum());
    }

    @Test void equipmentPreviewAndReplayUseTheSettledSlot() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        var sword = new GameState.Stack();
        sword.itemCode = "铁剑";
        sword.quantity = 1;
        sword.quality = "普通";
        sword.slot = "武器";
        sword.stat = "attack";
        sword.value = 5;
        sword.variantKey = "1:普通:attack:5";
        state.inventory.add(sword);
        var essence = new GameState.Stack();
        essence.itemCode = "炼器精华";
        essence.quantity = 9;
        state.inventory.add(essence);
        var read = mvc.perform(get("/api/equipment/preview").param("stackId", sword.stackId.toString())
                .param("action", "ENHANCE")).andExpect(status().isOk()).andReturn().getResponse();
        var p = JSON.readTree(read.getContentAsByteArray()).path("data");
        assertEquals("5", p.at("/material/required").asText());
        assertEquals(9, essence.quantity);
        var args = Map.of("stackId", sword.stackId, "quality", "普通", "slot", "武器", "level", 0);
        UUID key = UUID.randomUUID();
        var first = call("equipment/enhance", args, key, 200);
        assertEquals(1, first.at("/data/snapshot/slotEnhancements/武器").asInt());
        assertEquals(first.path("data"), call("equipment/enhance", args, key, 200).path("data"));
        call("equipment/enhance", args, UUID.randomUUID(), 422);
        call("equipment/promote", args, key, 409);
        assertEquals(4, essence.quantity);
        var next = Map.of("stackId", sword.stackId, "quality", "普通", "slot", "武器", "level", 1);
        var upgraded = action("equipment/promote", next);
        assertEquals("优良", upgraded.path("nextQuality").asText());
        assertEquals(0, essence.quantity);
        call("equipment/promote", next, UUID.randomUUID(), 404);
        call("equipment/promote", Map.of("stackId", sword.stackId), UUID.randomUUID(), 400);
    }

    @Test void methodApiUsesSettledMaterialsAndReplaysOnce() throws Exception {
        now = CONFIG.releases().lastKey();
        var initial = sync().path("snapshot");
        assertEquals(71, initial.path("methodCatalog").size());
        assertEquals("碎石掌", initial.at("/equippedSkills/SKILL").asText());
        assertEquals("SKILL", initial.at("/methodCatalog/猛虎拳/slot").asText());
        assertEquals(2, initial.path("arts").size());
        assertEquals(50, initial.at("/attributes/qi").asInt());
        assertEquals(52, initial.at("/attributes/maxQi").asInt());
        var target = Map.of("targetCode", "铁壁诀");
        call("arts/learn", Map.of("targetCode","铁壁诀","playerId",player), UUID.randomUUID(), 400);
        call("arts/equip", target, UUID.randomUUID(), 422);
        call("arts/learn", Map.of("targetCode","碎石掌"), UUID.randomUUID(), 422);
        var rejected = call("arts/learn", target, UUID.randomUUID(), 422);
        assertEquals("5", rejected.at("/data/missing/0/shortage").asText());
        state.stageIndex = 1;
        action("activities/start", Map.of("type","GATHERING","targetCode","铁矿石"));
        now += 450_000;
        action("activities/start", Map.of("type","CRAFTING","targetCode","铁锭"));
        now += 150_000;
        UUID key = UUID.randomUUID();
        var learned = call("arts/learn", target, key, 200).path("data");
        assertEquals("纳气诀", learned.at("/snapshot/equippedMethod").asText());
        assertEquals(learned, call("arts/learn", target, key, 200).path("data"));
        call("arts/learn", target, UUID.randomUUID(), 422);
        call("arts/equip", target, key, 409);
        assertFalse(state.inventory.stream().anyMatch(i -> "铁锭".equals(i.itemCode)));
        var equipped = action("arts/equip", target);
        assertEquals("铁壁诀", equipped.at("/snapshot/equippedMethod").asText());
        assertEquals(learned.at("/snapshot/methodCatalog/铁壁诀/after"), equipped.at("/snapshot/attributes"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"test-v7,22.5,15", "test-v8,28.5,27"})
    void learningUsesSettledLevelAndDoesNotReapplyInheritanceOnReplay(String version, String gift, String xp) throws Exception {
        now = CONFIG.releases().entrySet().stream().filter(e -> version.equals(e.getValue().path("version").asText()))
                .findFirst().orElseThrow().getKey();
        sync();
        state.stageIndex = 3;
        state.arts.get("纳气诀").level = 10;
        var pre = new GameState.Progress();
        pre.level = 4;
        state.arts.put("赤炎诀", pre);
        Map.of("魔兽皮", 50, "一阶魔核", 10).forEach((name, count) -> {
            var stack = new GameState.Stack();
            stack.itemCode = name;
            stack.quantity = count;
            state.inventory.add(stack);
        });
        var before = action("activities/start", Map.of("type","STUDY","targetCode","赤炎诀")).path("snapshot");
        assertEquals(10000, before.at("/insights/cultivation").asInt());
        assertTrue(before.at("/methodCatalog/纳气诀/insight/active").asBoolean());
        assertEquals(gift, before.at("/methodCatalog/烈焰诀/inheritance/totalXp").textValue());
        now += 40 * 60_000;
        var key = UUID.randomUUID();
        var target = Map.of("targetCode","烈焰诀");
        var result = call("arts/learn", target, key, 200).path("data");
        assertEquals(3, result.at("/snapshot/arts/烈焰诀/level").asInt());
        assertEquals(xp, result.at("/snapshot/arts/烈焰诀/xp").textValue());
        assertTrue(result.at("/snapshot/methodCatalog/烈焰诀/inheritance").isMissingNode());
        assertEquals(result, call("arts/learn", target, key, 200).path("data"));
        call("arts/learn", target, UUID.randomUUID(), 422);
        assertEquals(xp, sync().at("/snapshot/arts/烈焰诀/xp").textValue());
    }

    @Test void tierPreviewMatchesListAndActivationAndSupplyIsIdempotent() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        state.skills.get("采药").level = 40;
        var options = sync().at("/snapshot/availableActivities");
        JsonNode entry = null;
        for (var option : options) {
            if ("凝血草".equals(option.path("targetCode").asText())) entry = option;
        }
        assertNotNull(entry);
        assertEquals(2500, entry.path("actualPeriodMs").asInt());
        var response = mvc.perform(get("/api/activities/preview").param("type","GATHERING")
                .param("targetCode","凝血草")).andExpect(status().isOk()).andReturn().getResponse();
        var view = JSON.readTree(response.getContentAsByteArray()).path("data");
        for (String key : List.of("skillTier","difficultyTier","tierSpeedPpm","skillXpPpm","itemCode")) {
            assertTrue(view.has(key));
            assertEquals(entry.get(key), view.get(key));
        }
        assertEquals(5000, view.path("skillXpPpm").asInt());
        assertEquals(11000000, view.path("tierSpeedPpm").asInt());
        assertNull(state.activity);
        var start = action("activities/start", Map.of("type","GATHERING","targetCode","凝血草"));
        assertEquals(view.path("periodMs"), start.at("/snapshot/activity/periodMs"));
        var pill = new GameState.Stack();
        pill.itemCode = "回春丹";
        pill.quantity = 2;
        state.inventory.add(pill);
        now += 2500;
        var id = UUID.randomUUID();
        var body = Map.of("stackId", pill.stackId, "quantity", "1");
        var first = call("inventory/use", body, id, 200).path("data");
        assertEquals(first, call("inventory/use", body, id, 200).path("data"));
        assertEquals(40000, state.supplyCenti);
        assertEquals(1, state.activity.roundNo);
        assertEquals(1, pill.quantity);
    }

    @Test void useFruitAndPreviewAreIdempotentAndDoNotLeakSeeds() throws Exception {
        now = CONFIG.releases().lastKey();
        sync();
        var fruit = new GameState.Stack();
        fruit.itemCode = "悟道果";
        fruit.quantity = 2;
        state.inventory.add(fruit);
        var key = UUID.randomUUID();
        var args = Map.of("stackId", fruit.stackId, "quantity", "2");
        var receipt = call("inventory/use", args, key, 200).path("data");
        assertEquals("1800000", receipt.at("/snapshot/studyBoostMs").textValue());
        assertEquals("1.5", receipt.at("/snapshot/studyXpPerMinute").textValue());
        assertEquals(receipt, call("inventory/use", args, key, 200).path("data"));
        var response = mvc.perform(get("/api/activities/preview").param("type", "HUNTING")
                .param("targetCode", "通灵猿")).andExpect(status().isOk()).andReturn().getResponse();
        var preview = JSON.readTree(response.getContentAsByteArray()).path("data");
        assertFalse(preview.path("available").asBoolean());
        assertEquals("通灵猿", preview.at("/monster/name").asText());
        assertEquals(60000, preview.at("/hunt/drops/悟道果").asInt());
        assertEquals(preview.path("hunt"), preview.at("/methodHunts/纳气诀"));
        assertFalse(preview.toString().contains("seed"));
        assertNull(state.activity);
    }

    private long herbs() {
        return state.inventory.stream().filter(i -> i.itemCode.equals("凝血草")).mapToLong(i -> i.quantity).sum();
    }

    @Test
    void idempotentRejectionKeepsEarningsAndDoesNotRetryWithNewInventory() throws Exception {
        action("activities/start", Map.of("type","GATHERING","targetCode","凝血草"));
        now += 30_000;
        var key = UUID.randomUUID();
        var request = Map.of("type","CRAFTING","targetCode","回血丹");
        var failure = call("activities/start", request, key, 422);
        assertEquals("REQUIREMENT_NOT_MET", failure.path("code").asText());
        assertTrue(herbs() >= 1);
        now += 120_000;
        sync();
        var replay = call("activities/start", request, key, 422);
        assertEquals(failure.path("data"), replay.path("data"));
        assertEquals("GATHERING", state.activity.type);
        assertEquals("IDEMPOTENCY_CONFLICT", call("activities/start",
            Map.of("type","CRAFTING","targetCode","铁剑"), key, 409).path("code").asText());
        action("activities/start", request);
        assertEquals("CRAFTING", state.activity.type);
    }

    @Test
    void resumePreservesOriginalBoundaryAndPendingIntent() throws Exception {
        action("activities/start", Map.of("type","GATHERING","targetCode","铁矿石"));
        var from = now;
        state.pendingResume = true;
        state.catchupTargetAtMs = now + 60_000;
        now += 90_000;
        UUID key = UUID.randomUUID();
        var stop = Map.of("activityId", state.activity.activityId.toString());
        var pending = call("activities/stop", stop, key, 202);
        assertEquals(from + 60_000, pending.at("/data/targetAtMs").asLong());
        sync();
        assertEquals(from, state.offlineFromMs);
        assertEquals(from + 60_000, state.offlineToMs);
        assertEquals(2, state.activity.roundNo);
        call("activities/stop", stop, key, 200);
        assertNull(state.activity);
        assertEquals(now, state.settledAtMs);
        assertEquals(200, history.get(key).status());
        sync();
        assertEquals(from + 60_000, state.offlineToMs);
    }

    @Test
    void invalidCommandsAreRejectedBeforeReadingASave() throws Exception {
        call("game/sync", Map.of("worldId",UUID.randomUUID()), null, 400);
        call("activities/start", Map.of("type","GATHERING","targetCode","凝血草"), null, 400);
        call("inventory/use", Map.of("stackId",UUID.randomUUID(),"quantity",1), UUID.randomUUID(), 400);
        call("activities/default", Map.of("defaultActivity",Map.of("type","HUNTING","targetCode","灰狼","extra",1)),
            UUID.randomUUID(), 400);
        mvc.perform(get("/api/inventory").param("size","101")).andExpect(status().isBadRequest());
        verify(repo, never()).find(any(), anyBoolean());
        assertThrows(ApiException.class, () -> service.query(UUID.randomUUID(),"inventory",JSON.createObjectNode()));
    }

    @Test
    void combatCursorReturnsOnlyNewEventsAndReconnectDropsOldAnimations() throws Exception {
        var started = action("activities/start",Map.of("type","HUNTING","targetCode","灰狼"));
        String id = started.at("/snapshot/activity/activityId").asText();
        now += 2_000;
        var events = call("game/sync",Map.of("activityId",id,"afterEventSeq","0"),null,200).path("data");
        assertFalse(events.path("events").isEmpty());
        var again = call("game/sync",Map.of("activityId",id,"afterEventSeq",events.path("eventSeq").asText()),null,200);
        assertTrue(again.at("/data/events").isEmpty());
        now += 6_000;
        var resumed = call("game/sync",Map.of("resume",true),null,200);
        assertTrue(resumed.at("/data/resetEvents").asBoolean());
        assertTrue(resumed.at("/data/events").isEmpty());
    }
}
