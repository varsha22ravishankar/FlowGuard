package com.flowguard.backend.modules.monitoring.controller;

import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.modules.monitoring.dto.AuditLogResponse;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only query API for FlowGuard's append-only compliance and operational audit log.
 */
@RestController
@RequestMapping("/api/v1/audit-logs")
@Validated
public class AuditController {

    private final AuditLogService auditLogService;
    private final Clock clock;

    public AuditController(AuditLogService auditLogService, Clock clock) {
        this.auditLogService = auditLogService;
        this.clock = clock;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PagedResponse<AuditLogResponse>>> searchAuditLogs(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) String actorIdentifier,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PagedResponse<AuditLogResponse> result = auditLogService.searchAuditLogs(
                entityType, entityId, action, correlationId, actorIdentifier, page, size);
        return ResponseEntity.ok(ApiResponse.ok(result, Instant.now(clock)));
    }
}
