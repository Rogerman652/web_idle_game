package com.rogerproject.fishminer.settlement.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.common.web.*;
import com.rogerproject.fishminer.settlement.application.GameService;
import com.rogerproject.fishminer.settlement.domain.Alchemy;
import com.rogerproject.fishminer.settlement.domain.GameRejection;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class GameController {
    private static final String KEY = "Idempotency-Key";
    private final GameService service;

    public GameController(GameService service) {
        this.service = service;
    }

    @PostMapping("/game/sync")
    @Operation(summary = "同步角色", description = "普通同步传 {}，重连传 resume=true。战斗游标包含 activityId 和 afterEventSeq。")
    public ResponseEntity<ApiResponse> sync(@RequestBody JsonNode body) {
        only(body, "resume", "activityId", "afterEventSeq");
        if (body.has("resume")) bool(body, "resume");
        if (body.has("activityId") || body.has("afterEventSeq")) {
            uuid(body, "activityId");
            numberString(body, "afterEventSeq", true);
        }
        return command("game/sync", body, null);
    }

    @PostMapping("/estate/action")
    @Operation(summary = "佩戴称号、坊市补齐、商会订单、建设与洞府操作", description = "传 action、target 和正整数字符串 quantity，目标和数量按操作复核。")
    public ResponseEntity<ApiResponse> estate(@RequestBody JsonNode body,
                                               @RequestHeader(value=KEY, required=false) String key) {
        only(body, "action", "target", "quantity");
        oneOf(body, "action", "book.wear", "book.clear", "market.sell", "market.buy", "market.upgrade",
                "market.fill", "guild.accept", "guild.drop", "guild.deliver", "guild.build",
                "garden.plant", "garden.harvest", "garden.upgrade", "garden.auto", "garden.reserve", "garden.sell");
        string(body, "target");
        numberString(body, "quantity", false);
        return command("estate/action", body, Api.requestId(key));
    }

    @PostMapping("/activities/start")
    @Operation(summary = "开始或切换活动", description = "传 type 与 targetCode，修炼目标为空。TRADE 传商队路线，自动续运。炼丹可附 formula，换药格会重新开炉。")
    public ResponseEntity<ApiResponse> start(@RequestBody JsonNode body,
                                             @RequestHeader(value=KEY, required=false) String key) {
        target(body);
        return command("activities/start", body, Api.requestId(key));
    }

    @PostMapping("/activities/stop")
    @Operation(summary = "停止指定活动实例")
    public ResponseEntity<ApiResponse> stop(@RequestBody JsonNode body,
                                            @RequestHeader(value=KEY, required=false) String key) {
        only(body, "activityId");
        uuid(body, "activityId");
        return command("activities/stop", body, Api.requestId(key));
    }

    @PostMapping("/activities/default")
    @Operation(summary = "设置自然结束后的默认活动", description = "defaultActivity 为 null 或目标对象，炼丹可附 formula，省略为标准方。")
    public ResponseEntity<ApiResponse> defaults(@RequestBody JsonNode body,
                                                @RequestHeader(value=KEY, required=false) String key) {
        only(body, "defaultActivity");
        if (!body.has("defaultActivity")) throw invalid("defaultActivity");
        if (!body.get("defaultActivity").isNull()) target(body.get("defaultActivity"));
        return command("activities/default", body, Api.requestId(key));
    }

    @GetMapping("/activities/preview")
    @Operation(summary = "按当前快照预览活动", description = "传 type 和 targetCode，修炼可省略目标。test-v9 采集制造附成品编号、技能阶、难度、速度和经验倍率。test-v11 增加关卡战力、效率、定向掉落与试炼门槛。test-v10 SECRET 提供 secret 层级、奖励、耗时、补给和保底。test-v8 起狩猎返回对应 monster、hunt 和 methodHunts。")
    public ResponseEntity<ApiResponse> preview(@RequestParam MultiValueMap<String,String> params) {
        ObjectNode args = queryArgs(params);
        if (!args.has("targetCode")) args.putNull("targetCode");
        target(args);
        return Api.ok(service.query(Api.playerId(), "activities/preview", args));
    }

    @GetMapping("/reports")
    @Operation(summary = "查询已入账记录", description = "scope 选 offline、current 或 today。")
    public ResponseEntity<ApiResponse> reports(@RequestParam MultiValueMap<String,String> params) {
        var args = queryArgs(params);
        only(args, "scope");
        oneOf(args, "scope", "offline", "current", "today");
        return Api.ok(service.query(Api.playerId(), "reports", args));
    }

    @GetMapping("/inventory")
    @Operation(summary = "分页查询背包", description = "可选 category、name、page、size。")
    public ResponseEntity<ApiResponse> inventory(@RequestParam MultiValueMap<String,String> params) {
        var args = queryArgs(params);
        only(args, "name", "category", "page", "size");
        if (args.has("page")) positiveInt(args, "page", Integer.MAX_VALUE);
        if (args.has("size")) positiveInt(args, "size", 100);
        return Api.ok(service.query(Api.playerId(), "inventory", args));
    }

    @GetMapping("/equipment/preview")
    @Operation(summary = "预览穿戴、卸下、分解、升品或强化", description = "传 stackId、action 和可选 quantity。")
    public ResponseEntity<ApiResponse> equipment(@RequestParam MultiValueMap<String,String> params) {
        var args = queryArgs(params);
        only(args, "stackId", "action", "quantity");
        uuid(args, "stackId");
        oneOf(args, "action", "EQUIP", "UNEQUIP", "DISMANTLE", "PROMOTE", "ENHANCE");
        if (!args.has("quantity")) args.put("quantity", "1");
        numberString(args, "quantity", false);
        return Api.ok(service.query(Api.playerId(), "equipment/preview", args));
    }

    @PostMapping("/arts/learn")
    @Operation(summary = "学习功法或斗技", description = "仅传 targetCode，返回更新后的角色快照")
    public ResponseEntity<ApiResponse> learn(@RequestBody JsonNode body, @RequestHeader(value=KEY, required=false) String key) {
        return methodCommand("arts/learn", body, key);
    }

    @PostMapping("/arts/equip")
    @Operation(summary = "更换主修、斗技或整套搭配", description = "传已学名称或搭配|主修|攻击|防御|身法|秘法作为 targetCode，返回更新后的角色快照")
    public ResponseEntity<ApiResponse> equipMethod(@RequestBody JsonNode body, @RequestHeader(value=KEY, required=false) String key) {
        return methodCommand("arts/equip", body, key);
    }

    private ResponseEntity<ApiResponse> methodCommand(String action, JsonNode body, String key) {
        only(body, "targetCode");
        string(body, "targetCode");
        return command(action, body, Api.requestId(key));
    }

    @PostMapping("/inventory/use")
    @Operation(summary = "使用物品", description = "传 stackId、正整数字符串 quantity。悟道果累加有效参悟时长。")
    public ResponseEntity<ApiResponse> use(@RequestBody JsonNode body,
                                           @RequestHeader(value=KEY, required=false) String key) {
        return changeStack("inventory/use", body, key);
    }

    @PostMapping("/inventory/use-preview")
    @Operation(summary = "按已提交库存预览服丹", description = "传 stackId 和正整数字符串 quantity，返回最多可用颗数与整批变化。")
    public ResponseEntity<ApiResponse> previewPill(@RequestBody JsonNode body) {
        only(body, "stackId", "quantity");
        uuid(body, "stackId");
        numberString(body, "quantity", false);
        return Api.ok(service.query(Api.playerId(), "inventory/use-preview", body));
    }

    @PostMapping("/alchemy/preview")
    @Operation(summary = "验方与库存推荐", description = "仅传目标为标准方，formula 试配，recommend=true 按库存选方。只读，不扣料。")
    public ResponseEntity<ApiResponse> previewFormula(@RequestBody JsonNode body) {
        only(body, "targetCode", "formula", "recommend");
        string(body, "targetCode");
        if (body.has("recommend") && (!body.path("recommend").isBoolean()
                || !body.path("recommend").booleanValue() || body.has("formula"))) throw invalid("recommend");
        if (body.has("formula")) formula(body.get("formula"));
        return Api.ok(service.query(Api.playerId(), "alchemy/preview", body));
    }

    @PostMapping("/alchemy/save")
    @Operation(summary = "记下自配丹方", description = "传标准方清除本路线的记方。不改变当前炉或默认活动。")
    public ResponseEntity<ApiResponse> saveFormula(@RequestBody JsonNode body,
                                                   @RequestHeader(value=KEY, required=false) String key) {
        only(body, "targetCode", "formula");
        string(body, "targetCode");
        formula(body.path("formula"));
        return command("alchemy/save", body, Api.requestId(key));
    }

    @PostMapping("/equipment/dismantle")
    @Operation(summary = "分解未穿戴装备")
    public ResponseEntity<ApiResponse> dismantle(@RequestBody JsonNode body,
                                                 @RequestHeader(value=KEY, required=false) String key) {
        return changeStack("equipment/dismantle", body, key);
    }

    @PostMapping("/equipment/dismantle-batch/preview")
    @Operation(summary = "只读预览整批分解返还", description = "items 为非空数组，每项包含唯一 stackId 和正整数字符串 quantity。返回合计 returns。")
    public ResponseEntity<ApiResponse> previewDismantleBatch(@RequestBody JsonNode body) {
        return Api.ok(service.query(Api.playerId(), "equipment/dismantle-batch/preview", batch(body)));
    }

    @PostMapping("/equipment/dismantle-batch")
    @Operation(summary = "整批分解未穿戴战斗装备", description = "与批量预览使用相同 items，整批共用一个幂等键。返回合计 returns 和 snapshot。")
    public ResponseEntity<ApiResponse> dismantleBatch(@RequestBody JsonNode body,
                                                      @RequestHeader(value=KEY, required=false) String key) {
        return command("equipment/dismantle-batch", batch(body), Api.requestId(key));
    }

    private static ObjectNode batch(JsonNode body) {
        only(body, "items");
        var items = body.path("items");
        if (!items.isArray() || items.isEmpty()) throw invalid("items");
        Set<UUID> seen = new HashSet<>();
        var args = JsonNodeFactory.instance.objectNode();
        var normalized = args.putArray("items");
        for (var item : items) {
            only(item, "stackId", "quantity");
            uuid(item, "stackId");
            UUID id = UUID.fromString(item.get("stackId").textValue());
            if (!seen.add(id)) throw invalid("stackId");
            numberString(item, "quantity", false);
            normalized.addObject().put("stackId", id.toString()).put("quantity", item.get("quantity").textValue());
        }
        return args;
    }

    @PostMapping("/equipment/promote")
    @Operation(summary = "消耗炼器精华提升一件装备的品质")
    public ResponseEntity<ApiResponse> promote(@RequestBody JsonNode body,
                                              @RequestHeader(value=KEY, required=false) String key) {
        return improve("equipment/promote", body, key);
    }

    @PostMapping("/equipment/enhance")
    @Operation(summary = "消耗炼器精华强化已穿戴的装备部位")
    public ResponseEntity<ApiResponse> enhance(@RequestBody JsonNode body,
                                              @RequestHeader(value=KEY, required=false) String key) {
        return improve("equipment/enhance", body, key);
    }

    private ResponseEntity<ApiResponse> improve(String action, JsonNode body, String key) {
        only(body, "stackId", "slot", "level", "quality");
        uuid(body, "stackId");
        string(body, "slot");
        string(body, "quality");
        var level = body.path("level");
        if (!level.isIntegralNumber() || !level.canConvertToInt() || level.asInt() < 0) throw invalid("level");
        return command(action, body, Api.requestId(key));
    }

    @PostMapping("/equipment/equip")
    @Operation(summary = "穿戴指定槽位")
    public ResponseEntity<ApiResponse> equip(@RequestBody JsonNode body,
                                             @RequestHeader(value=KEY, required=false) String key) {
        return changeSlot("equipment/equip", body, key);
    }

    @PostMapping("/equipment/unequip")
    @Operation(summary = "卸下当前实例")
    public ResponseEntity<ApiResponse> unequip(@RequestBody JsonNode body,
                                               @RequestHeader(value=KEY, required=false) String key) {
        return changeSlot("equipment/unequip", body, key);
    }

    @PostMapping("/breakthrough/preview")
    @Operation(summary = "预览突破条件", description = "pillCode 可为 null，预览不扣材料。")
    public ResponseEntity<ApiResponse> breakthrough(@RequestBody JsonNode body) {
        only(body, "pillCode");
        if (!body.has("pillCode")) throw invalid("pillCode");
        if (!body.get("pillCode").isNull()) string(body, "pillCode");
        return command("breakthrough/preview", body, null);
    }

    @PostMapping("/breakthrough/confirm")
    @Operation(summary = "确认一次有效突破尝试")
    public ResponseEntity<ApiResponse> confirm(@RequestBody JsonNode body,
                                               @RequestHeader(value=KEY, required=false) String key) {
        return attempt("breakthrough/confirm", body, key);
    }

    @PostMapping("/breakthrough/cancel")
    @Operation(summary = "取消预览")
    public ResponseEntity<ApiResponse> cancel(@RequestBody JsonNode body,
                                              @RequestHeader(value=KEY, required=false) String key) {
        return attempt("breakthrough/cancel", body, key);
    }

    @PostMapping("/combat/preview")
    @Operation(summary = "只读试招", description = "基于已提交搭配逐回合推演，不开始活动或结算。")
    public ResponseEntity<ApiResponse> battlePreview(@RequestBody JsonNode body) {
        tactics(body);
        return Api.ok(service.query(Api.playerId(), "combat/preview", body));
    }

    @PostMapping("/combat/tactics")
    @Operation(summary = "按魔兽或秘境目标保存战术", description = "下一轮起生效。空数组恢复稳进，空行表示只普攻。")
    public ResponseEntity<ApiResponse> battleTactics(@RequestBody JsonNode body,
                                                     @RequestHeader(value=KEY, required=false) String key) {
        tactics(body);
        return command("combat/tactics", body, Api.requestId(key));
    }

    private static void tactics(JsonNode body) {
        only(body, "type", "targetCode", "rotation");
        oneOf(body, "type", "HUNTING", "SECRET");
        string(body, "targetCode");
        var rotation = body.path("rotation");
        if (!rotation.isArray() || rotation.size() > 12) throw invalid("rotation");
        for (var row : rotation) {
            if (!row.isArray() || row.size() > 7) throw invalid("rotation");
            for (var code : row) if (!code.isTextual()) throw invalid("rotation");
        }
    }

    @PostMapping("/combat/settings")
    @Operation(summary = "调整回血、回气阈值与缺药策略")
    public ResponseEntity<ApiResponse> settings(@RequestBody JsonNode body,
                                                @RequestHeader(value=KEY, required=false) String key) {
        only(body, "hpThresholdPct", "qiThresholdPct", "stopOnMissing");
        for (String field : Set.of("hpThresholdPct", "qiThresholdPct")) {
            var pct = body.path(field);
            if (!pct.isIntegralNumber() || !pct.canConvertToInt() || pct.asInt() < 0 || pct.asInt() > 99) {
                throw invalid(field);
            }
        }
        bool(body, "stopOnMissing");
        return command("combat/settings", body, Api.requestId(key));
    }

    private ResponseEntity<ApiResponse> changeStack(String action, JsonNode body, String key) {
        only(body, "stackId", "quantity");
        uuid(body, "stackId");
        numberString(body, "quantity", false);
        return command(action, body, Api.requestId(key));
    }

    private ResponseEntity<ApiResponse> changeSlot(String action, JsonNode body, String key) {
        only(body, "stackId", "slot");
        uuid(body, "stackId");
        string(body, "slot");
        return command(action, body, Api.requestId(key));
    }

    private ResponseEntity<ApiResponse> attempt(String action, JsonNode body, String key) {
        only(body, "attemptId");
        uuid(body, "attemptId");
        return command(action, body, Api.requestId(key));
    }

    private ResponseEntity<ApiResponse> command(String action, JsonNode body, UUID key) {
        var result = service.command(Api.playerId(), action, body, key);
        return Api.result(result.status(), result.code(), result.message(), result.data());
    }

    private static ObjectNode queryArgs(MultiValueMap<String,String> params) {
        ObjectNode args = JsonNodeFactory.instance.objectNode();
        params.forEach((key, values) -> {
            if (values.size() != 1) throw invalid(key);
            args.put(key, values.getFirst());
        });
        return args;
    }

    private static void target(JsonNode body) {
        only(body, "type", "targetCode", "formula");
        oneOf(body, "type", "CULTIVATION", "GATHERING", "CRAFTING", "STUDY", "HUNTING", "SECRET", "TRADE");
        if (body.has("formula")) {
            if (!"CRAFTING".equals(body.path("type").textValue())) throw invalid("formula");
            formula(body.get("formula"));
        }
        if ("CULTIVATION".equals(body.path("type").textValue())) {
            if (!body.path("targetCode").isNull()) throw invalid("targetCode");
        } else string(body, "targetCode");
    }

    private static void formula(JsonNode value) {
        try {
            Alchemy.parse(value);
        } catch (GameRejection malformed) {
            throw invalid("formula");
        }
    }

    private static void only(JsonNode args, String... accepted) {
        if (!args.isObject()) throw invalid("body");
        Set<String> keys = Set.of(accepted);
        args.fieldNames().forEachRemaining(key -> {
            if (!keys.contains(key)) throw invalid(key);
        });
    }

    private static void bool(JsonNode args, String key) {
        if (!args.path(key).isBoolean()) throw invalid(key);
    }

    private static String string(JsonNode args, String key) {
        var value = args.path(key);
        if (!value.isTextual() || value.textValue().isBlank()) throw invalid(key);
        return value.textValue();
    }

    private static void uuid(JsonNode args, String key) {
        var value = string(args, key);
        try {
            if (!UUID.fromString(value).toString().equalsIgnoreCase(value)) throw invalid(key);
        } catch (IllegalArgumentException ex) {
            throw invalid(key);
        }
    }

    private static void oneOf(JsonNode args, String key, String... accepted) {
        if (!Set.of(accepted).contains(string(args, key))) throw invalid(key);
    }

    private static void positiveInt(ObjectNode args, String key, int max) {
        long value = numberString(args, key, false);
        if (value > max) throw invalid(key);
        args.put(key, (int) value);
    }

    private static long numberString(JsonNode args, String key, boolean allowZero) {
        String value = string(args, key);
        if (allowZero && value.equals("0")) return 0;
        if (!value.matches("[1-9][0-9]{0,18}")) throw invalid(key);
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw invalid(key);
        }
    }

    private static ApiException invalid(String key) {
        return new ApiException(400, "INVALID_INPUT", "请检查提交内容",
            Map.of("fields", Map.of(key, "字段无效或格式不正确")));
    }
}
