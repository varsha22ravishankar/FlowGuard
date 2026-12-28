package com.flowguard.backend.modules.reconciliation.controller;

import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationDiscrepancyResponse;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationReportResponse;
import com.flowguard.backend.modules.reconciliation.dto.ResolveDiscrepancyRequest;
import com.flowguard.backend.modules.reconciliation.dto.RunReconciliationRequest;
import com.flowguard.backend.modules.reconciliation.service.ReconciliationService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for running reconciliation, retrieving persisted reconciliation reports,
 * filtering discrepancies, and resolving reconciliation cases.
 */
@RestController
@RequestMapping("/api/v1/reconciliation")
public class ReconciliationController {

    private final ReconciliationService reconciliationService;
    private final Clock clock;

    public ReconciliationController(ReconciliationService reconciliationService, Clock clock) {
        this.reconciliationService = reconciliationService;
        this.clock = clock;
    }

    @PostMapping("/run")
    public ResponseEntity<ApiResponse<ReconciliationReportResponse>> runReconciliation(
            @Valid @RequestBody(required = false) RunReconciliationRequest request) {
        ReconciliationReportResponse report = reconciliationService.runReconciliation(request);
        return ResponseEntity.ok(ApiResponse.ok(report, Instant.now(clock)));
    }

    @GetMapping("/reports")
    public ResponseEntity<ApiResponse<List<ReconciliationReportResponse>>> listReports(
            @RequestParam(required = false) String providerCode) {
        return ResponseEntity.ok(
                ApiResponse.ok(reconciliationService.listReports(providerCode), Instant.now(clock)));
    }

    @GetMapping("/reports/{reportId}")
    public ResponseEntity<ApiResponse<ReconciliationReportResponse>> getReportById(
            @PathVariable UUID reportId) {
        return ResponseEntity.ok(
                ApiResponse.ok(reconciliationService.getReportById(reportId), Instant.now(clock)));
    }

    @GetMapping("/discrepancies")
    public ResponseEntity<ApiResponse<List<ReconciliationDiscrepancyResponse>>> listDiscrepancies(
            @RequestParam(required = false) ReconciliationStatus status,
            @RequestParam(required = false) DiscrepancyType discrepancyType,
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) UUID transactionId) {
        return ResponseEntity.ok(ApiResponse.ok(
                reconciliationService.listDiscrepancies(status, discrepancyType, providerCode, transactionId),
                Instant.now(clock)));
    }

    @GetMapping("/discrepancies/{id}")
    public ResponseEntity<ApiResponse<ReconciliationDiscrepancyResponse>> getDiscrepancyById(
            @PathVariable UUID id) {
        return ResponseEntity.ok(
                ApiResponse.ok(reconciliationService.getDiscrepancyById(id), Instant.now(clock)));
    }

    @PostMapping("/discrepancies/{id}/resolve")
    public ResponseEntity<ApiResponse<ReconciliationDiscrepancyResponse>> resolveDiscrepancy(
            @PathVariable UUID id,
            @Valid @RequestBody ResolveDiscrepancyRequest request) {
        return ResponseEntity.ok(
                ApiResponse.ok(reconciliationService.resolveDiscrepancy(id, request), Instant.now(clock)));
    }
}
