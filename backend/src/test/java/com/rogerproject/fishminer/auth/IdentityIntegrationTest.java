package com.rogerproject.fishminer.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rogerproject.fishminer.auth.domain.Tokens;
import com.rogerproject.fishminer.character.application.CreationService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@EnabledIfEnvironmentVariable(named = "SPRING_PROFILES_ACTIVE", matches = "test")
@Tag("integration")
class IdentityIntegrationTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired CreationService creation;
    @Autowired TransactionTemplate transactions;
    @Value("${PUBLIC_ORIGIN}") String origin;

    record Browser(Cookie cookie, String csrf) {}

    @Test void alchemyDocumentsAuthenticatedPreviewAndIdempotentWrites() throws Exception {
        var api = body(http.perform(get("/api/v3/api-docs")).andReturn().getResponse()).path("paths");
        var guest = anonymous();
        for (String path : List.of("alchemy/preview", "alchemy/save", "inventory/use-preview")) {
            var endpoint = api.path("/api/" + path).path("post");
            assertTrue(endpoint.at("/requestBody/content/application~1json/schema").isObject());
            assertEquals(path.equals("alchemy/save"), endpoint.path("responses").has("409"));
            assertEquals(401, submit(guest, path, Map.of(), null).getStatus());
            assertEquals(403, submit(new Browser(guest.cookie(), "bad"), path, Map.of(), null).getStatus());
        }
        var quote = api.path("/api/alchemy/preview").path("post");
        assertTrue(quote.at("/requestBody/content/application~1json/schema/properties/formula/properties").has("guide"));
        assertTrue(quote.at("/responses/200/content/application~1json/schema/properties/data/properties/alchemy")
                .path("properties").has("issues"));
        var preview = api.path("/api/activities/preview").path("get")
                .at("/responses/200/content/application~1json/schema/properties/data/properties");
        assertTrue(preview.has("maxOutput"));
        assertTrue(preview.at("/hunt/properties/afterGuard/properties").has("guardedRounds"));
        assertTrue(preview.at("/methodHunts/additionalProperties/properties").has("afterGuard"));
    }

    @Test
    void methodEndpointsPublishTheirRequestAndSnapshot() throws Exception {
        var response = http.perform(get("/api/v3/api-docs")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        for (String action : List.of("learn","equip")) {
            var contract = body(response).path("paths").path("/api/arts/" + action).path("post");
            assertEquals("targetCode", contract.at("/requestBody/content/application~1json/schema/required/0").asText());
            assertTrue(contract.path("responses").has("422"));
            assertTrue(contract.at("/responses/200/content/application~1json/schema/properties/data/properties/snapshot/properties")
                    .has("methodCatalog"));
        }
    }

    private Browser browser(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        var header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("HttpOnly") && header.contains("SameSite=Lax") && header.contains("Path=/api"));
        return new Browser(response.getCookie("FM_SESSION"), body(response).at("/data/csrfToken").asText());
    }

    private Browser anonymous() throws Exception {
        return browser(http.perform(get("/api/auth/session")).andReturn().getResponse());
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsByteArray());
    }

    private MockHttpServletResponse submit(Browser browser, String path, Object data, UUID key) throws Exception {
        var request = post("/api/" + path).cookie(browser.cookie()).header("Origin", origin)
                .header("X-CSRF-Token", browser.csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(data));
        if (key != null) request.header("Idempotency-Key", key);
        return http.perform(request).andReturn().getResponse();
    }

    private JsonNode me(Browser signed) throws Exception {
        return body(http.perform(get("/api/characters/me").cookie(signed.cookie())).andReturn().getResponse());
    }

    private List<JsonNode> race(Callable<JsonNode> first, Callable<JsonNode> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> { ready.countDown(); ready.await(); return first.call(); });
            var b = threads.submit(() -> { ready.countDown(); ready.await(); return second.call(); });
            return List.of(a.get(), b.get());
        }
    }

    @Test
    void authCreationRollbackReplayAndRecovery() throws Exception {
        assertEquals("fishminer_test", db.queryForObject("SELECT current_database()", String.class));
        String account = "test_" + UUID.randomUUID().toString().substring(0, 8);
        String password = UUID.randomUUID().toString();
        var credentials = Map.of("account", account, "password", password);
        Browser guest = anonymous();
        assertEquals("AUTH_REQUIRED", me(guest).path("code").asText());
        assertEquals(403, submit(new Browser(guest.cookie(), "bad"), "auth/register", credentials, null).getStatus());
        var registration = body(submit(guest, "auth/register", credentials, null));
        String oldCode = registration.at("/data/recoveryCode").asText();
        assertFalse(oldCode.isEmpty());
        assertEquals(409, submit(guest, "auth/register", credentials, null).getStatus());
        Browser signed = browser(submit(guest, "auth/login", credentials, null));
        assertNotEquals(guest.csrf(), signed.csrf());
        assertTrue(me(signed).at("/data/snapshot").isNull());
        assertEquals(400, submit(signed, "characters", Map.of("name", "云"), UUID.randomUUID()).getStatus());
        assertEquals(400, submit(signed, "characters", Map.of("name", "青岚", "playerId", "x"), UUID.randomUUID()).getStatus());

        UUID player = db.queryForObject("SELECT player_id FROM player WHERE login_name=?", UUID.class, account);
        transactions.executeWithoutResult(tx -> {
            try {
                creation.create(player, UUID.randomUUID(), "未完成");
                tx.setRollbackOnly();
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        assertTrue(me(signed).at("/data/snapshot").isNull());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM operation_result WHERE player_id=?", Integer.class, player));

        UUID key = UUID.randomUUID();
        var input = Map.of("name", "青岚");
        var created = race(() -> body(submit(signed, "characters", input, key)),
                () -> body(submit(signed, "characters", Map.of("name", "新月"), UUID.randomUUID())));
        assertEquals(1, created.stream().filter(r -> r.at("/data/created").asBoolean()).count());
        var snapshot = created.getFirst().at("/data/snapshot");
        assertEquals(snapshot, created.getLast().at("/data/snapshot"));
        assertEquals(5, snapshot.path("tools").size());
        assertEquals(5, snapshot.path("talents").size());
        assertEquals("66", snapshot.at("/attributes/cultivationPerMinute").asText());
        assertTrue(snapshot.path("activity").isNull());
        assertEquals("CULTIVATION", snapshot.at("/defaultActivity/type").asText());
        assertEquals(created.getFirst().path("data"), body(submit(signed, "characters", input, key)).path("data"));
        assertEquals(409, submit(signed, "characters", Map.of("name", "青云"), key).getStatus());
        assertEquals(snapshot, me(signed).at("/data/snapshot"));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM game_character WHERE player_id=?", Integer.class, player));

        Browser second = browser(submit(anonymous(), "auth/login", credentials, null));
        assertEquals(snapshot, me(second).at("/data/snapshot"));
        assertEquals(200, submit(second, "auth/logout", Map.of(), null).getStatus());
        assertEquals("AUTH_REQUIRED", me(second).path("code").asText());
        var newCode = body(submit(signed, "auth/recovery-code", Map.of("password", password), null))
                .at("/data/recoveryCode").asText();
        assertNotEquals(oldCode, newCode);
        String next = UUID.randomUUID().toString();
        Browser a = anonymous();
        Browser b = anonymous();
        assertEquals(401, submit(a, "auth/recover", Map.of("account", account,
                "recoveryCode", oldCode, "newPassword", next), null).getStatus());
        var reset = Map.of("account", account, "recoveryCode", newCode, "newPassword", next);
        var recovered = race(() -> body(submit(a, "auth/recover", reset, null)),
                () -> body(submit(b, "auth/recover", reset, null)));
        assertEquals(List.of("INVALID_CREDENTIALS", "OK"),
                recovered.stream().map(r -> r.path("code").asText()).sorted().toList());
        assertEquals("AUTH_REQUIRED", me(signed).path("code").asText());
        Browser current = browser(submit(a, "auth/login", Map.of("account", account, "password", next), null));
        assertEquals(snapshot, me(current).at("/data/snapshot"));
        db.update("""
                UPDATE web_session SET created_at=now()-interval '25 hours', last_seen_at=now()-interval '24 hours'
                WHERE token_hash=?
                """, Tokens.hash(current.cookie().getValue()));
        assertEquals("AUTH_REQUIRED", me(current).path("code").asText());
    }
}
