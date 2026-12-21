package com.rogerproject.fishminer.settlement.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.rogerproject.fishminer.common.web.Api;
import com.rogerproject.fishminer.common.web.ApiException;
import com.rogerproject.fishminer.common.web.ApiResponse;
import com.rogerproject.fishminer.settlement.application.GameService;
import com.rogerproject.fishminer.settlement.application.LocalClockEnabled;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Conditional(LocalClockEnabled.class)
public class LocalClockController {
    private final GameService service;

    public LocalClockController(GameService service) {
        this.service = service;
    }

    @PostMapping("/api/game/test-clock")
    @Operation(summary = "本地角色测试时钟", description = "仅传 speedPpm（1、10、60、360、3600 倍对应的百万分整数）或 advanceMs（1、6、24、168 小时对应的毫秒数）。需要幂等键。")
    public ResponseEntity<ApiResponse> change(@RequestBody JsonNode body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, HttpServletRequest request) {
        if (!Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(request.getRemoteAddr())) {
            throw new ApiException(403, "ACCESS_DENIED", "仅限本机开发使用");
        }
        var result = service.command(Api.playerId(), GameService.TEST_CLOCK, body, Api.requestId(key));
        return Api.result(result.status(), result.code(), result.message(), result.data());
    }
}
