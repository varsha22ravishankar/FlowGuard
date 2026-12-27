package com.flowguard.backend.common.controller;

import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.response.ApiResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight system verification endpoint confirming runtime metadata,
 * active Spring profiles, and supported transaction lifecycle states.
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemInfoController {

    private final Clock clock;
    private final Environment environment;
    private final String appName;
    private final String appVersion;
    private final String phase;

    public SystemInfoController(
            Clock clock,
            Environment environment,
            @Value("${flowguard.app.name:FlowGuard}") String appName,
            @Value("${flowguard.app.version:0.1.0-SNAPSHOT}") String appVersion,
            @Value("${flowguard.app.phase:Phase 1}") String phase) {
        this.clock = clock;
        this.environment = environment;
        this.appName = appName;
        this.appVersion = appVersion;
        this.phase = phase;
    }

    @GetMapping("/info")
    public ResponseEntity<ApiResponse<SystemInfoResponse>> getSystemInfo() {
        List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());
        SystemInfoResponse payload = new SystemInfoResponse(
                appName,
                appVersion,
                phase,
                "UP",
                activeProfiles,
                Arrays.asList(TransactionStatus.values()));
        return ResponseEntity.ok(ApiResponse.ok(payload, Instant.now(clock)));
    }

    public record SystemInfoResponse(
            String service,
            String version,
            String phase,
            String status,
            List<String> activeProfiles,
            List<TransactionStatus> supportedStatuses) {
    }
}
