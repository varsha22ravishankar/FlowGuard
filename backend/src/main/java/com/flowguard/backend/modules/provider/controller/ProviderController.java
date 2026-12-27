package com.flowguard.backend.modules.provider.controller;

import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.provider.dto.CreatePaymentProviderRequest;
import com.flowguard.backend.modules.provider.dto.PaymentProviderResponse;
import com.flowguard.backend.modules.provider.dto.ProviderHealthResponse;
import com.flowguard.backend.modules.provider.dto.UpdatePaymentProviderRequest;
import com.flowguard.backend.modules.provider.service.ProviderManagementService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing simulated payment provider configurations,
 * controlled failure profiles, and live provider health telemetry.
 */
@RestController
@RequestMapping("/api/v1/providers")
public class ProviderController {

    private final ProviderManagementService providerManagementService;
    private final Clock clock;

    public ProviderController(ProviderManagementService providerManagementService, Clock clock) {
        this.providerManagementService = providerManagementService;
        this.clock = clock;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<PaymentProviderResponse>> createProvider(
            @Valid @RequestBody CreatePaymentProviderRequest request) {
        PaymentProviderResponse created = providerManagementService.createProvider(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(created, Instant.now(clock)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<PaymentProviderResponse>>> listProviders() {
        return ResponseEntity.ok(ApiResponse.ok(providerManagementService.listProviders(), Instant.now(clock)));
    }

    @GetMapping("/health")
    public ResponseEntity<ApiResponse<List<ProviderHealthResponse>>> getAllProvidersHealth() {
        return ResponseEntity.ok(
                ApiResponse.ok(providerManagementService.getAllProvidersHealth(), Instant.now(clock)));
    }

    @GetMapping("/{code}")
    public ResponseEntity<ApiResponse<PaymentProviderResponse>> getProviderByCode(@PathVariable String code) {
        return ResponseEntity.ok(
                ApiResponse.ok(providerManagementService.getProviderByCode(code), Instant.now(clock)));
    }

    @PatchMapping("/{code}")
    public ResponseEntity<ApiResponse<PaymentProviderResponse>> updateProvider(
            @PathVariable String code,
            @Valid @RequestBody UpdatePaymentProviderRequest request) {
        return ResponseEntity.ok(
                ApiResponse.ok(providerManagementService.updateProvider(code, request), Instant.now(clock)));
    }

    @GetMapping("/{code}/health")
    public ResponseEntity<ApiResponse<ProviderHealthResponse>> getProviderHealth(@PathVariable String code) {
        return ResponseEntity.ok(
                ApiResponse.ok(providerManagementService.getProviderHealth(code), Instant.now(clock)));
    }
}
