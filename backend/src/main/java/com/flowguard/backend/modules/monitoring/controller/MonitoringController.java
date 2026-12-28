package com.flowguard.backend.modules.monitoring.controller;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.monitoring.dto.AiAnomalyAnalysisResult;
import com.flowguard.backend.modules.monitoring.dto.AiServiceStatusResponse;
import com.flowguard.backend.modules.monitoring.dto.AnomalyAlertResponse;
import com.flowguard.backend.modules.monitoring.dto.CreateAnomalyAlertRequest;
import com.flowguard.backend.modules.monitoring.dto.DashboardSummaryResponse;
import com.flowguard.backend.modules.monitoring.service.AnomalyDetectionIntegrationService;
import com.flowguard.backend.modules.monitoring.service.MonitoringService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints powering the Overview Dashboard and Alerts & Anomalies pages with live
 * PostgreSQL-backed telemetry.
 */
@RestController
@RequestMapping("/api/v1")
public class MonitoringController {

    private final MonitoringService monitoringService;
    private final AnomalyDetectionIntegrationService anomalyDetectionIntegrationService;
    private final Clock clock;

    public MonitoringController(
            MonitoringService monitoringService,
            AnomalyDetectionIntegrationService anomalyDetectionIntegrationService,
            Clock clock) {
        this.monitoringService = monitoringService;
        this.anomalyDetectionIntegrationService = anomalyDetectionIntegrationService;
        this.clock = clock;
    }

    @GetMapping("/monitoring/dashboard")
    public ResponseEntity<ApiResponse<DashboardSummaryResponse>> getDashboardSummary() {
        return ResponseEntity.ok(ApiResponse.ok(monitoringService.getDashboardSummary(), Instant.now(clock)));
    }

    @GetMapping("/alerts")
    public ResponseEntity<ApiResponse<List<AnomalyAlertResponse>>> listAlerts(
            @RequestParam(required = false) AnomalyAlertStatus status,
            @RequestParam(required = false) AnomalySeverity severity) {
        return ResponseEntity.ok(
                ApiResponse.ok(monitoringService.listAlerts(status, severity), Instant.now(clock)));
    }

    @PostMapping("/alerts")
    public ResponseEntity<ApiResponse<AnomalyAlertResponse>> createAlert(
            @Valid @RequestBody CreateAnomalyAlertRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(monitoringService.createAlert(request), Instant.now(clock)));
    }

    @PostMapping("/alerts/{id}/acknowledge")
    public ResponseEntity<ApiResponse<AnomalyAlertResponse>> acknowledgeAlert(
            @PathVariable UUID id,
            @RequestParam(required = false) String actor) {
        return ResponseEntity.ok(ApiResponse.ok(
                monitoringService.updateAlertStatus(id, AnomalyAlertStatus.ACKNOWLEDGED, actor),
                Instant.now(clock)));
    }

    @PostMapping("/alerts/{id}/resolve")
    public ResponseEntity<ApiResponse<AnomalyAlertResponse>> resolveAlert(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "RESOLVED") AnomalyAlertStatus status,
            @RequestParam(required = false) String actor) {
        return ResponseEntity.ok(ApiResponse.ok(
                monitoringService.updateAlertStatus(id, status, actor),
                Instant.now(clock)));
    }

    @GetMapping("/alerts/ai/status")
    public ResponseEntity<ApiResponse<AiServiceStatusResponse>> getAiServiceStatus() {
        return ResponseEntity.ok(ApiResponse.ok(
                anomalyDetectionIntegrationService.getAiServiceStatus(),
                Instant.now(clock)));
    }

    @PostMapping("/alerts/analyze/transaction/{transactionId}")
    public ResponseEntity<ApiResponse<AiAnomalyAnalysisResult>> analyzeTransactionAnomaly(
            @PathVariable UUID transactionId) {
        return ResponseEntity.ok(ApiResponse.ok(
                anomalyDetectionIntegrationService.analyzeTransaction(transactionId),
                Instant.now(clock)));
    }

    @PostMapping("/alerts/analyze/provider/{providerCode}")
    public ResponseEntity<ApiResponse<AiAnomalyAnalysisResult>> analyzeProviderAnomaly(
            @PathVariable String providerCode) {
        return ResponseEntity.ok(ApiResponse.ok(
                anomalyDetectionIntegrationService.analyzeProvider(providerCode),
                Instant.now(clock)));
    }
}
