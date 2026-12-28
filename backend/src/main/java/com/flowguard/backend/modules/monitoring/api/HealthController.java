package com.flowguard.backend.modules.monitoring.api;

import com.flowguard.backend.common.response.ApiResponse;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Application-level health-check endpoints under {@code /api/v1/health}.
 *
 * <p>Readiness ({@code /api/v1/health/ready}) actively verifies PostgreSQL connectivity
 * via {@link DataSource} when present so orchestrators never route traffic to an instance
 * without a healthy database connection.</p>
 */
@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final Clock clock;
    private final Environment environment;
    private final Optional<DataSource> dataSource;
    private final Instant startedAt;
    private final String appName;
    private final String appVersion;
    private final String phase;

    public HealthController(
            Clock clock,
            Environment environment,
            Optional<DataSource> dataSource,
            @Value("${flowguard.app.name:FlowGuard}") String appName,
            @Value("${flowguard.app.version:0.1.0-SNAPSHOT}") String appVersion,
            @Value("${flowguard.app.phase:Phase 12}") String phase) {
        this.clock = clock;
        this.environment = environment;
        this.dataSource = dataSource;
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
        return ResponseEntity.ok(ApiResponse.ok(new ProbeResponse("UP", "liveness", null), now));
    }

    @GetMapping("/ready")
    public ResponseEntity<ApiResponse<ProbeResponse>> readiness() {
        Instant now = Instant.now(clock);
        if (dataSource.isEmpty()) {
            return ResponseEntity.ok(ApiResponse.ok(new ProbeResponse("READY", "readiness", "NOT_CONFIGURED"), now));
        }

        try (Connection connection = dataSource.get().getConnection()) {
            boolean valid = connection.isValid(2);
            if (valid) {
                return ResponseEntity.ok(ApiResponse.ok(new ProbeResponse("READY", "readiness", "UP"), now));
            }
            log.warn("Database readiness validation returned false");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.ok(new ProbeResponse("NOT_READY", "readiness", "DOWN"), now));
        } catch (Exception ex) {
            log.error("Database readiness probe failed: {}", ex.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.ok(new ProbeResponse("NOT_READY", "readiness", "DOWN"), now));
        }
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
            String check,
            String database) {
    }
}
