package com.rogerproject.fishminer.common.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ApiDocumentation {
    @Bean
    OpenAPI gameApi() {
        return new OpenAPI().info(new Info().title("斗破放置 · 本地测试").version("0.1")
                .description("先 GET /api/auth/session，再将 csrfToken 填入授权框。登录成功后更新令牌，Cookie 由同源浏览器管理。"))
                .components(new Components()
                    .addSecuritySchemes("session", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                            .in(SecurityScheme.In.COOKIE).name("FM_SESSION"))
                    .addSecuritySchemes("csrf", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                            .in(SecurityScheme.In.HEADER).name("X-CSRF-Token")));
    }

    @Bean
    OpenApiCustomizer contract() {
        return api -> api.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> {
            boolean post = op == item.getPost();
            if (!path.equals("/api/auth/session")) {
                var security = new SecurityRequirement().addList("session");
                if (post) security.addList("csrf");
                op.addSecurityItem(security);
            }
            var data = switch (path) {
                case "/api/auth/session", "/api/auth/login" -> new ObjectSchema()
                        .addProperty("authenticated", new BooleanSchema())
                        .addProperty("account", new StringSchema().nullable(true))
                        .addProperty("csrfToken", new StringSchema())
                        .addProperty("expiresAtMs", new IntegerSchema().format("int64"));
                case "/api/auth/register", "/api/auth/recover" -> new ObjectSchema()
                        .addProperty("account", new StringSchema()).addProperty("recoveryCode", new StringSchema());
                case "/api/auth/recovery-code" -> new ObjectSchema().addProperty("recoveryCode", new StringSchema());
                case "/api/auth/logout" -> new ObjectSchema().nullable(true).description("始终为 null");
                case "/api/characters/me" -> new ObjectSchema().addProperty("snapshot", snapshot(api).nullable(true));
                case "/api/characters" -> new ObjectSchema().addProperty("created", new BooleanSchema())
                        .addProperty("snapshot", snapshot(api));
                case "/api/arts/learn", "/api/arts/equip", "/api/game/test-clock", "/api/combat/tactics",
                     "/api/activities/start", "/api/activities/default", "/api/alchemy/save" ->
                        new ObjectSchema().addProperty("snapshot", snapshot(api));
                case "/api/inventory/use-preview" -> new ObjectSchema()
                        .addProperty("available", new BooleanSchema()).addProperty("reason", new StringSchema())
                        .addProperty("maxUsable", new StringSchema()).addProperty("effect", new StringSchema())
                        .addProperty("changes", new ArraySchema().items(new ObjectSchema().addProperty("label", new StringSchema())
                                .addProperty("before", new StringSchema()).addProperty("after", new StringSchema())));
                case "/api/combat/preview" -> new ObjectSchema().addProperty("battle", battleSchema());
                case "/api/equipment/preview" -> new ObjectSchema()
                        .addProperty("before", attributes()).addProperty("after", attributes())
                        .addProperty("huntChanges", new MapSchema().additionalProperties(new ObjectSchema()
                                .addProperty("before", duelSummary()).addProperty("after", duelSummary())));
                case "/api/activities/preview", "/api/alchemy/preview" -> productionFields(new ObjectSchema())
                        .addProperty("alchemy", analysisSchema())
                        .addProperty("inputs", new MapSchema().additionalProperties(new IntegerSchema()))
                        .addProperty("available", new BooleanSchema()).addProperty("reason", new StringSchema())
                        .addProperty("recommended", new BooleanSchema()).addProperty("maxRounds", new StringSchema().nullable(true))
                        .addProperty("baseQuantity", new IntegerSchema().format("int64"))
                        .addProperty("maxOutput", new IntegerSchema().format("int64").description("淬体丹本轮最高入账颗数"))
                        .addProperty("hunt", huntSchema())
                        .addProperty("methodHunts", new MapSchema().additionalProperties(huntSchema()))
                        .addProperty("battle", battleSchema())
                        .addProperty("periodMs", new IntegerSchema().format("int64"));
                default -> null;
            };
            var responses = op.getResponses();
            if (data != null) responses.addApiResponse("200", response("成功", data, null));
            var errors = new LinkedHashMap<String, String>();
            errors.put("400", "INVALID_INPUT");
            errors.put("401", "AUTH_REQUIRED");
            if (post) errors.put("403", "CSRF_INVALID");
            if (path.equals("/api/characters")) errors.put("409", "IDEMPOTENCY_CONFLICT");
            if (path.equals("/api/auth/register")) errors.put("409", "ACCOUNT_TAKEN");
            if (path.matches("/api/auth/(login|recover|recovery-code)")) errors.put("401", "INVALID_CREDENTIALS");
            if (path.matches("/api/auth/(login|recover)")) errors.put("409", "ALREADY_SIGNED_IN");
            if (path.equals("/api/game/test-clock")) {
                var body = new ObjectSchema()
                        .addProperty("speedPpm", new IntegerSchema().format("int64")
                                .description("1000000、10000000、60000000、360000000、3600000000"))
                        .addProperty("advanceMs", new IntegerSchema().format("int64")
                                .description("3600000、21600000、86400000、172800000、604800000"));
                body.setMinProperties(1);
                body.setMaxProperties(1);
                body.setAdditionalProperties(false);
                var media = new MediaType().schema(body).example(Map.of("speedPpm", 60_000_000L));
                op.getRequestBody().setContent(new Content().addMediaType("application/json", media));
                op.getParameters().stream().filter(p -> "Idempotency-Key".equals(p.getName())).forEach(p -> p.setRequired(true));
                errors.put("202", "SETTLING");
                errors.put("404", "RESOURCE_NOT_FOUND");
                errors.put("409", "IDEMPOTENCY_CONFLICT");
                errors.put("503", "CONFIG_UNAVAILABLE");
            }
            if (path.startsWith("/api/arts/")) {
                var body = new ObjectSchema().addProperty("targetCode", new StringSchema().example("铁壁诀"));
                body.addRequiredItem("targetCode");
                body.setAdditionalProperties(false);
                op.getRequestBody().setContent(new Content().addMediaType("application/json", new MediaType().schema(body)));
                op.getParameters().stream().filter(p -> "Idempotency-Key".equals(p.getName())).forEach(p -> p.setRequired(true));
                errors.put("202", "SETTLING");
                errors.put("404", "RESOURCE_NOT_FOUND");
                errors.put("409", "IDEMPOTENCY_CONFLICT");
                errors.put("422", "REQUIREMENT_NOT_MET");
                errors.put("503", "CONFIG_UNAVAILABLE");
            }
            if (path.equals("/api/combat/preview") || path.equals("/api/combat/tactics")) {
                var body = new ObjectSchema().addProperty("targetCode", new StringSchema())
                        .addProperty("type", new StringSchema()._enum(List.of("HUNTING", "SECRET")))
                        .addProperty("rotation", rotationSchema());
                body.setAdditionalProperties(false);
                body.setRequired(List.of("type", "targetCode", "rotation"));
                var media = new MediaType().schema(body).example(Map.of("type", "HUNTING", "targetCode", "灰狼",
                        "rotation", List.of(List.of("SKILL", "BLOCK"))));
                op.getRequestBody().setContent(new Content().addMediaType("application/json", media));
                errors.put("404", "RESOURCE_NOT_FOUND");
                errors.put("422", "REQUIREMENT_NOT_MET");
                errors.put("503", "CONFIG_UNAVAILABLE");
                if (path.endsWith("/tactics")) {
                    op.getParameters().stream().filter(p -> "Idempotency-Key".equals(p.getName())).forEach(p -> p.setRequired(true));
                    errors.put("202", "SETTLING");
                    errors.put("409", "IDEMPOTENCY_CONFLICT");
                }
            }
            if (path.startsWith("/api/alchemy/") || path.equals("/api/inventory/use-preview")
                    || path.equals("/api/activities/start") || path.equals("/api/activities/default")) {
                var body = new ObjectSchema();
                if (path.startsWith("/api/alchemy/")) {
                    body.addProperty("targetCode", new StringSchema().example("回血丹"));
                    body.addProperty("formula", formulaSchema());
                    body.addRequiredItem("targetCode");
                    if (path.endsWith("/save")) body.addRequiredItem("formula");
                    else body.addProperty("recommend", new BooleanSchema().description("仅可为 true，与 formula 互斥"));
                } else if (path.equals("/api/inventory/use-preview")) {
                    body.addProperty("stackId", new StringSchema().format("uuid"));
                    body.addProperty("quantity", new StringSchema().pattern("^[1-9][0-9]{0,18}$"));
                    body.setRequired(List.of("stackId", "quantity"));
                } else if (path.endsWith("/default")) {
                    body.addProperty("defaultActivity", targetSchema().nullable(true));
                    body.addRequiredItem("defaultActivity");
                } else body = targetSchema();
                body.setAdditionalProperties(false);
                op.getRequestBody().setContent(new Content().addMediaType("application/json", new MediaType().schema(body)));
                errors.put("404", "RESOURCE_NOT_FOUND");
                errors.put("422", "REQUIREMENT_NOT_MET");
                errors.put("503", "CONFIG_UNAVAILABLE");
                if (!path.endsWith("preview")) {
                    op.getParameters().stream().filter(p -> "Idempotency-Key".equals(p.getName())).forEach(p -> p.setRequired(true));
                    errors.put("202", "SETTLING");
                    errors.put("409", "IDEMPOTENCY_CONFLICT");
                }
            }
            errors.put("500", "INTERNAL_ERROR");
            errors.forEach((status, code) -> responses.addApiResponse(status,
                    response(code, new ObjectSchema().nullable(true), code)));
        }));
    }

    private static ObjectSchema targetSchema() {
        var target = new ObjectSchema();
        target.addProperty("type", new StringSchema()._enum(List.of("CULTIVATION", "GATHERING", "CRAFTING",
                "STUDY", "HUNTING", "SECRET", "TRADE")));
        target.addProperty("targetCode", new StringSchema().nullable(true));
        target.addProperty("formula", formulaSchema());
        target.setRequired(List.of("type", "targetCode"));
        target.setAdditionalProperties(false);
        return target;
    }

    private static ObjectSchema formulaSchema() {
        var dose = new ObjectSchema().addProperty("itemCode", new StringSchema())
                .addProperty("quantity", new IntegerSchema().minimum(java.math.BigDecimal.ONE)
                        .maximum(java.math.BigDecimal.valueOf(24)));
        dose.setRequired(List.of("itemCode", "quantity"));
        dose.setAdditionalProperties(false);
        var formula = new ObjectSchema();
        for (String slot : List.of("main", "assistant", "guide", "main2", "assistant2")) formula.addProperty(slot, dose);
        formula.setRequired(List.of("main", "assistant", "guide"));
        formula.setAdditionalProperties(false);
        return formula;
    }

    private static Schema<?> analysisSchema() {
        var part = new ObjectSchema().addProperty("effect", new StringSchema())
                .addProperty("required", new IntegerSchema()).addProperty("actual", new IntegerSchema());
        return new ObjectSchema().addProperty("formula", formulaSchema())
                .addProperty("fixed", new MapSchema().additionalProperties(new IntegerSchema()))
                .addProperty("main", part).addProperty("assistant", part).addProperty("guide", part)
                .addProperty("valid", new BooleanSchema()).addProperty("lockedGuide", new BooleanSchema())
                .addProperty("heat", new IntegerSchema()).addProperty("units", new IntegerSchema())
                .addProperty("excess", new IntegerSchema()).addProperty("issues", new ArraySchema().items(new StringSchema()));
    }

    private static Schema<?> alchemySchema() {
        var herb = new ObjectSchema().addProperty("power", new IntegerSchema()).addProperty("nature", new StringSchema())
                .addProperty("main", new StringSchema()).addProperty("assistant", new StringSchema());
        var card = new ObjectSchema().addProperty("kind", new StringSchema())
                .addProperty("standard", formulaSchema()).addProperty("saved", formulaSchema());
        var furnace = new ObjectSchema().addProperty("name", new StringSchema()).addProperty("capacity", new IntegerSchema())
                .addProperty("mainSlots", new IntegerSchema()).addProperty("assistantSlots", new IntegerSchema());
        return new ObjectSchema().addProperty("herbs", new MapSchema().additionalProperties(herb))
                .addProperty("formulas", new MapSchema().additionalProperties(card)).addProperty("furnace", furnace)
                .addProperty("guardRounds", new IntegerSchema()).addProperty("guardLimit", new IntegerSchema())
                .addProperty("guardShield", new IntegerSchema());
    }

    private static Schema<?> rotationSchema() {
        var code = new StringSchema()._enum(List.of("SKILL", "DEFENSE", "MOVE", "SECRET", "FOCUS", "BLOCK"));
        return new ArraySchema().maxItems(12).items(new ArraySchema().maxItems(7).items(code))
                .description("每行一个回合，按行循环。每回合攻击最多两次，其余各一次。");
    }

    private static Schema<?> duelSchema() {
        var duel = new ObjectSchema().addProperty("rotation", rotationSchema())
                .addProperty("outcome", new StringSchema()._enum(List.of("WIN", "DEFEAT", "LIMIT")));
        for (var key : List.of("method", "style", "targetCode", "enemy")) duel.addProperty(key, new StringSchema());
        for (var key : List.of("maxHp", "attack", "defense", "enemyMaxHp", "enemyAttack", "armor", "draw",
                "capacity", "maxTurns", "turnCount", "hp", "enemyHp", "openingShield")) duel.addProperty(key, new IntegerSchema());
        var step = new ObjectSchema();
        for (var key : List.of("command", "name", "element", "spent", "effect")) step.addProperty(key, new StringSchema());
        for (var key : List.of("affinity", "chain", "skipped")) step.addProperty(key, new BooleanSchema());
        for (var key : List.of("damage", "absorbed", "boostPpm")) step.addProperty(key, new IntegerSchema());
        var turn = new ObjectSchema().addProperty("steps", new ArraySchema().items(step));
        for (var key : List.of("incoming", "number", "hp", "enemyHp", "shield", "taken", "blocked", "burn",
                "armor", "enemyShield", "restored", "enemyRestored")) turn.addProperty(key, new IntegerSchema());
        for (var key : List.of("intent", "pool", "left", "gathered")) turn.addProperty(key, new StringSchema());
        turn.addProperty("sealed", new BooleanSchema()).addProperty("enemyFirst", new BooleanSchema());
        return duel.addProperty("turns", new ArraySchema().items(turn));
    }

    private static Schema<?> battleSchema() {
        var action = new ObjectSchema().addProperty("available", new BooleanSchema());
        for (var key : List.of("code", "name", "element", "effect")) action.addProperty(key, new StringSchema());
        for (var key : List.of("cost", "limit")) action.addProperty(key, new IntegerSchema());
        return new ObjectSchema().addProperty("periodMs", new IntegerSchema().format("int64"))
                .addProperty("costCenti", new IntegerSchema()).addProperty("duel", duelSchema())
                .addProperty("actions", new ArraySchema().items(action))
                .addProperty("elements", new ArraySchema().items(new StringSchema()))
                .addProperty("chainPpm", new IntegerSchema())
                .addProperty("custom", new BooleanSchema())
                .addProperty("templates", new MapSchema().additionalProperties(rotationSchema()));
    }

    private static Schema<?> huntSchema() {
        var afterGuard = new ObjectSchema().addProperty("guardedRounds", new IntegerSchema())
                .addProperty("periodMs", new IntegerSchema().format("int64"))
                .addProperty("costCenti", new IntegerSchema().format("int64"));
        return new ObjectSchema().addProperty("periodMs", new IntegerSchema().format("int64"))
                .addProperty("costCenti", new IntegerSchema().format("int64"))
                .addProperty("duel", duelSchema()).addProperty("afterGuard", afterGuard.nullable(true));
    }

    private static Schema<?> snapshot(OpenAPI api) {
        var snapshot = new ObjectSchema();
        if (api.getPaths().containsKey("/api/game/test-clock")) {
            snapshot.addProperty("testSpeedPpm", new IntegerSchema().format("int64").description("角色测试倍率，百万分值"));
        }
        for (String key : new String[]{"characterId", "worldCode", "name", "stateVersion", "realm",
                "stage", "equippedMethod", "equippedSkill"}) snapshot.addProperty(key, new StringSchema());
        var attributes = attributes();
        var method = methodSchema();
        return snapshot.addProperty("attributes", attributes)
                .addProperty("hunt", huntSchema())
                .addProperty("alchemy", alchemySchema())
                .addProperty("equippedSkills", new MapSchema().additionalProperties(new StringSchema()))
                .addProperty("skillCaps", new MapSchema().additionalProperties(new IntegerSchema()))
                .addProperty("methodCatalog", new MapSchema().additionalProperties(method))
                .addProperty("wolfKills", new StringSchema())
                .addProperty("arts", new MapSchema().additionalProperties(new ObjectSchema()
                        .addProperty("level", new IntegerSchema()).addProperty("xp", new StringSchema())
                        .addProperty("requiredXp", new StringSchema()).addProperty("effectPpm", new IntegerSchema())
                        .addProperty("nextEffectPpm", new IntegerSchema()).addProperty("cost", new IntegerSchema())
                        .addProperty("cooldownMs", new IntegerSchema())))
                .addProperty("settledAtMs", new IntegerSchema().format("int64"))
                .addProperty("talents", new MapSchema().additionalProperties(new IntegerSchema()))
                .addProperty("tools", new ArraySchema().items(new StringSchema()))
                .addProperty("lastBattle", new ObjectSchema().addProperty("atMs", new IntegerSchema().format("int64"))
                        .addProperty("periodMs", new IntegerSchema()).addProperty("costCenti", new IntegerSchema())
                        .addProperty("duel", duelSchema()))
                .addProperty("activity", new ObjectSchema().nullable(true)
                        .addProperty("formula", formulaSchema())
                        .addProperty("inputs", new MapSchema().additionalProperties(new IntegerSchema()))
                        .addProperty("maxRounds", new StringSchema())
                        .addProperty("huntRound", new ObjectSchema().addProperty("duel", duelSchema())))
                .addProperty("defaultActivity", targetSchema().nullable(true))
                .addProperty("availableActivities", activityOptions());
    }

    private static ObjectSchema attributes() {
        var attributes = new ObjectSchema();
        for (String key : new String[]{"hp", "maxHp", "qi", "maxQi", "attack", "defense", "attackIntervalMs",
                "critChancePpm", "critMultiplierPpm", "dodgePpm"}) attributes.addProperty(key, new IntegerSchema());
        for (String key : new String[]{"cultivation", "requiredCultivation", "reserve", "cultivationPerMinute"}) {
            attributes.addProperty(key, new StringSchema());
        }
        var growth = new ObjectSchema();
        for (String key : new String[]{"power","toxicity","refinePerMinute"})
            growth.addProperty(key, new StringSchema());
        for (String key : new String[]{"powerCap","powerPerPill","toxicityPerPill","toxicityLimit",
                "meridianPpm","methodBonusPpm","powerBonusPpm","factorPpm"})
            growth.addProperty(key, new IntegerSchema());
        growth.addProperty("plateau", new BooleanSchema()).addProperty("storing", new BooleanSchema());
        attributes.addProperty("growth", growth);
        return attributes;
    }

    private static ObjectSchema methodSchema() {
        var method = new ObjectSchema();
        method.addProperty("hunt", huntSchema());
        method.addProperty("combatArt", new ObjectSchema().addProperty("element", new StringSchema())
                .addProperty("cost", new IntegerSchema()).addProperty("effect", new StringSchema()));
        for (String key : new String[]{"grade","element","style","passive","stage","prerequisite","slot","source"})
            method.addProperty(key, new StringSchema());
        for (String key : new String[]{"learned","available","stageMet"})
            method.addProperty(key, new BooleanSchema());
        for (String key : new String[]{"kills","requiredLevel","ownedLevel","requiredKills","effectPpm","nextEffectPpm"})
            method.addProperty(key, new IntegerSchema());
        for (String key : new String[]{"bonuses","nextBonuses","skill","effects"})
            method.addProperty(key, new MapSchema().additionalProperties(new IntegerSchema()));
        method.addProperty("materials", new ArraySchema().items(new ObjectSchema()
                .addProperty("itemCode", new StringSchema()).addProperty("required", new StringSchema())
                .addProperty("owned", new StringSchema()).addProperty("shortage", new StringSchema())));
        method.addProperty("after", attributes().nullable(true));
        return method;
    }

    private static Schema<?> productionFields(Schema<?> schema) {
        return schema.addProperty("itemCode", new StringSchema().description("成品编号，配方标识使用 targetCode"))
                .addProperty("remainingPills", new IntegerSchema().description("淬体丹终身用量中尚需炼制的颗数"))
                .addProperty("skillTier", new IntegerSchema().description("当前技能阶数"))
                .addProperty("difficultyTier", new IntegerSchema().description("事项难度阶数"))
                .addProperty("tierSpeedPpm", new IntegerSchema().description("跨阶速度加成，百万分值"))
                .addProperty("skillXpPpm", new IntegerSchema().description("技能经验倍率，百万分值"));
    }

    private static Schema<?> duelSummary() {
        return new ObjectSchema().addProperty("intent", new StringSchema())
                .addProperty("outcome", new StringSchema()._enum(List.of("WIN", "DEFEAT", "LIMIT")))
                .addProperty("turnCount", new IntegerSchema()).addProperty("periodMs", new IntegerSchema())
                .addProperty("costCenti", new IntegerSchema());
    }

    private static Schema<?> activityOptions() {
        return new ArraySchema().items(productionFields(new ObjectSchema())
                        .addProperty("duelSummary", duelSummary())
                        .addProperty("actualPeriodMs", new IntegerSchema().format("int64"))
                        .addProperty("type", new StringSchema())
                        .addProperty("targetCode", new StringSchema().nullable(true))
                        .addProperty("skill", new StringSchema())
                        .addProperty("level", new IntegerSchema())
                        .addProperty("periodMs", new IntegerSchema().format("int64"))
                        .addProperty("quantity", new IntegerSchema())
                        .addProperty("inputs", new ObjectSchema())
                        .addProperty("rareItem", new StringSchema().nullable(true))
                        .addProperty("unlocked", new BooleanSchema()));
    }

    private static ApiResponse response(String description, Schema<?> data, String code) {
        var schema = new ObjectSchema().addProperty("code", new StringSchema())
                .addProperty("message", new StringSchema()).addProperty("data", data)
                .addProperty("serverTimeMs", new IntegerSchema().format("int64"))
                .addProperty("traceId", new UUIDSchema());
        var media = new MediaType().schema(schema);
        if (code != null) {
            var example = new LinkedHashMap<String, Object>();
            example.put("code", code);
            example.put("message", "请求处理失败");
            example.put("data", code.equals("INVALID_INPUT") ? Map.of("fields", Map.of("request", "格式错误")) : null);
            example.put("serverTimeMs", 1797033600000L);
            example.put("traceId", "c857a247-935e-43b2-a4d4-e02ed5b2288a");
            media.example(example);
        }
        return new ApiResponse().description(description).content(new Content().addMediaType("application/json", media));
    }
}
