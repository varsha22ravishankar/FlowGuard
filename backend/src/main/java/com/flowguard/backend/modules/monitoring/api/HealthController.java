package com.flowguard.backend.modules.monitoring.api;

import com.flowguard.backend.common.response.ApiResponse;
import java.time.Clock;
import java.time.Duration;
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
 * Application-level health-check endpoints under {@code /api/v1/health}.
 *
 * <p>Complements Spring Boot Actuator ({@code /actuator/health}) by returning the
 * standardized {@link ApiResponse} envelope with correlation ID tracing and CORS
 * support for the React operations dashboard.</p>
 */
@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final Clock clock;
    private final Environment environment;
    private final Instant startedAt;
    private final String appName;
    private final String appVersion;
    private final String phase;

    public HealthController(
            Clock clock,
            Environment environment,
            @Value("${flowguard.app.name:FlowGuard}") String appName,
            @Value("${flowguard.app.version:0.1.0-SNAPSHOT}") String appVersion,
            @Value("${flowguard.app.phase:Phase 1}") String phase) {
        this.clock = clock;
        this.environment = environment;
        this.startedAt = Instant.now(clock);
        this.appName = appName;
        this.appVersion = appVersion;
        this.phase = phase;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<HealthStatusResponse>> health() {
        Instant now = Instant.now(clock);
        long uptimeSeconds = Math.max(0L, Duration.between(startedAt, now).getSeconds());
        List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());

        HealthStatusResponse payload = new HealthStatusResponse(
                "UP",
                appName,
                appVersion,
                phase,
                uptimeSeconds,
                activeProfiles);
        return ResponseEntity.ok(ApiResponse.ok(payload, now));
    }

    @GetMapping("/live")
    public ResponseEntity<ApiResponse<ProbeResponse>> liveness() {
        Instant now = Instant.now(clock);
        return ResponseEntity.ok(ApiResponse.ok(new ProbeResponse("UP", "liveness"), now));
    }

    @GetMapping("/ready")
    public ResponseEntity<ApiResponse<ProbeResponse>> readiness() {
        Instant now = Instant.now(clock);
        return ResponseEntity.ok(ApiResponse.ok(new ProbeResponse("READY", "readiness"), now));
    }

    public record HealthStatusResponse(
            String status,
            String service,
            String version,
            String phase,
            long uptimeSeconds,
            List<String> activeProfiles) {
    }

    public record ProbeResponse(
            String status,
            String check) {
    }
}
