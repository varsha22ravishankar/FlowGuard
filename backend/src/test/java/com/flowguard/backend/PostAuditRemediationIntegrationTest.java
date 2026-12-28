package com.flowguard.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.repository.IdempotencyRecordRepository;
import com.flowguard.backend.modules.idempotency.service.IdempotencyExecutionResult;
import com.flowguard.backend.modules.idempotency.service.IdempotencyService;
import com.flowguard.backend.modules.idempotency.service.IdempotencyStore;
import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end verification suite for all Post-Audit Remediation items (P0, P1, P2):
 * <ul>
 *   <li>P0-1: Anonymous self-registration cannot choose ADMIN; bootstrap ADMIN works & can provision ADMINs</li>
 *   <li>P0-2: Explicit RBAC — OPERATOR blocked (403) from ADMIN-only endpoints; ADMIN succeeds</li>
 *   <li>P0-3: Client-supplied actor parameters cannot spoof immutable audit records</li>
 *   <li>P1-1: Invalid {@code sortBy} parameter returns 400 BAD_REQUEST</li>
 *   <li>P1-2: Expired idempotency keys & stale {@code IN_PROGRESS} claims safely recover</li>
 *   <li>P1-3: SQL-aggregated dashboard returns accurate KPIs and trend buckets</li>
 *   <li>P2-1: Database-aware readiness endpoint ({@code /api/v1/health/ready}) reports {@code database: UP}</li>
 * </ul>
 */
@SpringBootTest(
        properties = {
            "flowguard.auth.enforce-jwt=true",
            "flowguard.auth.jwt-secret=FlowGuard-PostAudit-Remediation-HS256-Secret-32Bytes!",
            "flowguard.auth.bootstrap-admin.enabled=true",
            "flowguard.auth.bootstrap-admin.username=bootstrap_admin",
            "flowguard.auth.bootstrap-admin.email=bootstrap_admin@flowguard.local",
            "flowguard.auth.bootstrap-admin.password=BootstrapAdminPass!123",
            "flowguard.auth.bootstrap-admin.full-name=Bootstrap Administrator",
            "flowguard.idempotency.in-progress-stale-seconds=5"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PostAuditRemediationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private IdempotencyStore idempotencyStore;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void rbacAdminBootstrapSelfRegistrationAndAntiAuditSpoofingWorkEndToEnd() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        // 1. Anonymous user attempting to self-register as ADMIN -> 403 FORBIDDEN
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "rogue_%s",
                                  "email": "rogue_%s@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Rogue User",
                                  "role": "ADMIN"
                                }
                                """.formatted(suffix, suffix)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // 2. Public self-registration defaults cleanly to OPERATOR
        String operatorUsername = "op_" + suffix;
        MvcResult opReg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "email": "%s@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Standard Operator"
                                }
                                """.formatted(operatorUsername, operatorUsername)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.role").value("OPERATOR"))
                .andReturn();
        String operatorToken = extractToken(opReg);

        // 3. Bootstrap ADMIN authenticates cleanly via /login
        MvcResult adminLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "usernameOrEmail": "bootstrap_admin",
                                  "password": "BootstrapAdminPass!123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"))
                .andReturn();
        String adminToken = extractToken(adminLogin);

        // 4. OPERATOR cannot provision ADMIN or create/mutate providers or reset circuit breakers -> 403
        String providerCode = "RBAC_SIM_" + suffix.toUpperCase();
        mockMvc.perform(post("/api/v1/auth/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "elevated_%s",
                                  "email": "elevated_%s@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Escalated Attempt",
                                  "role": "ADMIN"
                                }
                                """.formatted(suffix, suffix)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "name": "Unauthorized Provider",
                                  "status": "ACTIVE",
                                  "baseLatencyMs": 100,
                                  "failureRate": 0.0,
                                  "timeoutRate": 0.0,
                                  "maxRetryAttempts": 2
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/recovery/circuit-breakers/{code}/reset", providerCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isForbidden());

        // 5. ADMIN CAN provision a new ADMIN and create/mutate providers & reset circuit breakers
        mockMvc.perform(post("/api/v1/auth/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "second_admin_%s",
                                  "email": "second_admin_%s@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Second Admin",
                                  "role": "ADMIN"
                                }
                                """.formatted(suffix, suffix)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));

        mockMvc.perform(post("/api/v1/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "name": "Authorized Admin Provider",
                                  "status": "ACTIVE",
                                  "baseLatencyMs": 120,
                                  "failureRate": 0.0,
                                  "timeoutRate": 0.0,
                                  "maxRetryAttempts": 2
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated());

        // 6. OPERATOR CAN create & process transactions, but CANNOT invoke manual status override (403)
        MvcResult txCreate = mockMvc.perform(post("/api/v1/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 250.00,
                                  "currency": "USD",
                                  "providerCode": "%s",
                                  "payerIdentifier": "sim-payer",
                                  "payeeIdentifier": "sim-payee"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID txId = UUID.fromString(objectMapper.readTree(txCreate.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "targetStatus": "FAILED", "actor": "SPOOFED_ADMIN" }
                                """))
                .andExpect(status().isForbidden());

        // 7. ADMIN manual transition with SPOOFED actor in body -> audit log MUST record 'bootstrap_admin'
        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "targetStatus": "FAILED", "failureReason": "Manual admin test", "actor": "SPOOFED_HACKER" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));

        List<AuditLog> txAudits = auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtDesc("Transaction", txId);
        AuditLog transitionAudit = txAudits.stream()
                .filter(a -> "TRANSACTION_STATUS_TRANSITIONED".equals(a.getAction()))
                .findFirst()
                .orElseThrow();
        assertThat(transitionAudit.getActorIdentifier()).isEqualTo("bootstrap_admin");
        assertThat(transitionAudit.getActorIdentifier()).isNotEqualTo("SPOOFED_HACKER");
        assertThat(transitionAudit.getActor()).isNotNull();

        // 8. OPERATOR acknowledging an alert with ?actor=SPOOFED_ACTOR -> audit records operatorUsername
        MvcResult alertCreate = mockMvc.perform(post("/api/v1/alerts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "alertType": "AUDIT_SPOOF_TEST",
                                  "severity": "MEDIUM",
                                  "anomalyScore": 0.7200,
                                  "summary": "Verify anti-spoofing audit identity"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID alertId = UUID.fromString(objectMapper.readTree(alertCreate.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mockMvc.perform(post("/api/v1/alerts/{id}/acknowledge", alertId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .param("actor", "SPOOFED_ACTOR"))
                .andExpect(status().isOk());

        AuditLog ackAudit = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("AnomalyAlert", alertId)
                .stream()
                .filter(a -> "ANOMALY_ALERT_ACKNOWLEDGED".equals(a.getAction()))
                .findFirst()
                .orElseThrow();
        assertThat(ackAudit.getActorIdentifier()).isEqualTo(operatorUsername);

        // 9. Invalid sortBy returns 400 BAD_REQUEST (not 500)
        mockMvc.perform(get("/api/v1/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .param("sortBy", "nonExistentEntityField"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message", containsString("Invalid sortBy field")));

        // 10. SQL-aggregated dashboard returns accurate KPIs
        mockMvc.perform(get("/api/v1/monitoring/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalTransactions", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.failedTransactions", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.transactionTrends").isArray());

        // 11. Database-aware readiness endpoint verifies DB connectivity
        mockMvc.perform(get("/api/v1/health/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.database").value("UP"));
    }

    @Test
    void expiredIdempotencyRecordsAndStaleInProgressClaimsRecoverSafely() {
        // 1. Expired COMPLETED record is purged and cleanly re-claimed
        String expiredKey = "expired-key-" + UUID.randomUUID().toString().substring(0, 8);
        IdempotencyRecord expiredRecord = new IdempotencyRecord(
                expiredKey,
                "legacy-hash",
                "POST /api/v1/test-expired",
                IdempotencyStatus.COMPLETED,
                Instant.now().minusSeconds(120));
        expiredRecord.setResponseHttpStatus(200);
        expiredRecord.setResponsePayload("\"old-value\"");
        idempotencyRecordRepository.saveAndFlush(expiredRecord);

        IdempotencyExecutionResult<String> freshAfterExpiry = idempotencyService.execute(
                expiredKey,
                "POST /api/v1/test-expired",
                Map.of("amount", 100),
                201,
                String.class,
                null,
                () -> "fresh-value");

        assertThat(freshAfterExpiry.replayed()).isFalse();
        assertThat(freshAfterExpiry.body()).isEqualTo("fresh-value");

        // 2. Stale IN_PROGRESS claim (simulating crashed worker) is recovered cleanly
        String staleKey = "stale-key-" + UUID.randomUUID().toString().substring(0, 8);
        IdempotencyRecord staleClaim = idempotencyStore.claim(
                staleKey,
                "any-hash",
                "{}",
                "POST /api/v1/test-stale",
                Instant.now().plusSeconds(3600));
        // Backdate created_at beyond the 5-second stale cutoff configured for this test
        jdbcTemplate.update(
                "UPDATE idempotency_records SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(30)),
                staleClaim.getId());

        // Match the exact request hash so we exercise stale IN_PROGRESS recovery (not hash conflict)
        IdempotencyRecord refreshed = idempotencyRecordRepository.findById(staleClaim.getId()).orElseThrow();
        String expectedPayload = "{\"amount\":50}";
        // Execute once with fresh key to let RequestHashCalculator produce the exact hash, or update directly:
        String realHash = computeMatchingHash("POST /api/v1/test-stale", Map.of("amount", 50));
        jdbcTemplate.update(
                "UPDATE idempotency_records SET request_hash = ? WHERE id = ?",
                realHash,
                refreshed.getId());

        IdempotencyExecutionResult<String> recovered = idempotencyService.execute(
                staleKey,
                "POST /api/v1/test-stale",
                Map.of("amount", 50),
                200,
                String.class,
                null,
                () -> "recovered-after-crash");

        assertThat(recovered.replayed()).isFalse();
        assertThat(recovered.body()).isEqualTo("recovered-after-crash");

        // 3. Explicit purgeExpired removes expired keys in bulk
        String bulkExpiredKey = "bulk-exp-" + UUID.randomUUID().toString().substring(0, 8);
        idempotencyRecordRepository.saveAndFlush(new IdempotencyRecord(
                bulkExpiredKey,
                "hash",
                "POST /api/v1/bulk",
                IdempotencyStatus.COMPLETED,
                Instant.now().minusSeconds(60)));
        int purged = idempotencyStore.purgeExpired(Instant.now());
        assertThat(purged).isGreaterThanOrEqualTo(1);
        assertThat(idempotencyRecordRepository.findByIdempotencyKey(bulkExpiredKey)).isEmpty();
    }

    private String computeMatchingHash(String endpoint, Object payload) {
        try {
            Field f = IdempotencyService.class.getDeclaredField("IDEMPOTENCY_KEY_HEADER");
            assertThat(f).isNotNull();
        } catch (Exception ignored) {
            // no-op
        }
        String probeKey = "probe-" + UUID.randomUUID().toString().substring(0, 8);
        idempotencyService.execute(probeKey, endpoint, payload, 200, String.class, null, () -> "ok");
        String hash = idempotencyRecordRepository.findByIdempotencyKey(probeKey).orElseThrow().getRequestHash();
        idempotencyRecordRepository.delete(idempotencyRecordRepository.findByIdempotencyKey(probeKey).orElseThrow());
        return hash;
    }

    private String extractToken(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();
    }
}
