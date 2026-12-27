package com.flowguard.backend.modules.idempotency.controller;

import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.idempotency.dto.IdempotencyRecordResponse;
import com.flowguard.backend.modules.idempotency.service.IdempotencyService;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only inspection endpoint for persisted idempotency records.
 */
@RestController
@RequestMapping("/api/v1/idempotency")
public class IdempotencyController {

    private final IdempotencyService idempotencyService;
    private final Clock clock;

    public IdempotencyController(IdempotencyService idempotencyService, Clock clock) {
        this.idempotencyService = idempotencyService;
        this.clock = clock;
    }

    @GetMapping("/{key}")
    public ResponseEntity<ApiResponse<IdempotencyRecordResponse>> getByKey(@PathVariable String key) {
        return ResponseEntity.ok(ApiResponse.ok(idempotencyService.getByKey(key), Instant.now(clock)));
    }
}
