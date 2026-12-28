package com.flowguard.backend.modules.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import com.flowguard.backend.modules.auth.service.AdminBootstrapInitializer;
import com.flowguard.backend.modules.auth.service.AuthService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Verifies development ADMIN bootstrap security and strict provider management RBAC:
 * <ul>
 *   <li>Bootstrapped ADMIN can register, update, and reset circuit breakers for providers.</li>
 *   <li>Self-registered OPERATOR receives HTTP 403 on provider mutations while retaining read & transaction access.</li>
 *   <li>Public self-registration can never self-assign the ADMIN role.</li>
 *   <li>Bootstrap initializer is idempotent, honors {@code enabled=false}, and rejects weak passwords.</li>
 * </ul>
 */
@SpringBootTest(
        properties = {
            "flowguard.auth.enforce-jwt=true",
            "flowguard.auth.jwt-secret=FlowGuard-Provider-RBAC-Test-Secret-Key-32BytesLong!",
            "flowguard.auth.bootstrap-admin.enabled=true",
            "flowguard.auth.bootstrap-admin.username=dev_admin_boot",
            "flowguard.auth.bootstrap-admin.email=dev_admin_boot@flowguard.local",
            "flowguard.auth.bootstrap-admin.password=DevAdminStrong!2026",
            "flowguard.auth.bootstrap-admin.full-name=Development Administrator"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProviderRbacAndBootstrapIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AdminBootstrapInitializer adminBootstrapInitializer;

    @Test
    void adminCanRegisterAndManageProvidersWhileOperatorReceivesHttp403() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String providerCode = "UPI_RBAC_" + suffix;

        // 1. Public registration attempting ADMIN is strictly rejected (403)
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "bad_actor_%s",
                                  "email": "bad_actor_%s@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Escalation Attempt",
                                  "role": "ADMIN"
                                }
                                """.formatted(suffix.toLowerCase(), suffix.toLowerCase())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // 2. Public registration succeeds with OPERATOR role
        String opUsername = "ops_user_" + suffix.toLowerCase();
        MvcResult opRegister = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "email": "%s@flowguard.local",
                                  "password": "OperatorPass!123",
                                  "fullName": "Operations Analyst"
                                }
                                """.formatted(opUsername, opUsername)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.role").value("OPERATOR"))
                .andReturn();
        String operatorToken = extractToken(opRegister);

        // 3. Sign in as the bootstrapped development ADMIN
        MvcResult adminLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "usernameOrEmail": "dev_admin_boot",
                                  "password": "DevAdminStrong!2026"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"))
                .andReturn();
        String adminToken = extractToken(adminLogin);

        // 4. OPERATOR attempting POST /api/v1/providers receives HTTP 403 FORBIDDEN
        String providerPayload = """
                {
                  "code": "%s",
                  "name": "Simulated UPI Rail",
                  "status": "ACTIVE",
                  "baseLatencyMs": 140,
                  "failureRate": 0.05,
                  "timeoutRate": 0.02,
                  "maxRetryAttempts": 3
                }
                """.formatted(providerCode);

        mockMvc.perform(post("/api/v1/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(providerPayload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // 5. ADMIN succeeds registering the simulated payment provider (201 Created)
        mockMvc.perform(post("/api/v1/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(providerPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value(providerCode))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // 6. OPERATOR cannot update provider status (403), nor reset circuit breaker (403)
        mockMvc.perform(patch("/api/v1/providers/{code}", providerCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "DEGRADED" }
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/recovery/circuit-breakers/{code}/reset", providerCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isForbidden());

        // 7. ADMIN succeeds updating provider configuration & resetting circuit breaker
        mockMvc.perform(patch("/api/v1/providers/{code}", providerCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "DEGRADED", "baseLatencyMs": 320, "failureRate": 0.15 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DEGRADED"))
                .andExpect(jsonPath("$.data.baseLatencyMs").value(320));

        mockMvc.perform(post("/api/v1/recovery/circuit-breakers/{code}/reset", providerCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("CLOSED"));

        // 8. OPERATOR retains intended operational permissions (read providers/health & create transactions)
        mockMvc.perform(get("/api/v1/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/providers/health")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 199.50,
                                  "currency": "INR",
                                  "providerCode": "%s",
                                  "payerIdentifier": "sim.payer@upi",
                                  "payeeIdentifier": "sim.merchant@upi"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.providerCode").value(providerCode));
    }

    @Test
    void unauthenticatedLoginWorksWithOriginHeaderAndStaleBearerWhileAdminEndpointsStayProtected()
            throws Exception {
        String loginPayload = """
                {
                  "usernameOrEmail": "dev_admin_boot",
                  "password": "DevAdminStrong!2026"
                }
                """;

        // 1. Reverse-proxied same-origin browser login (Origin + matching Host localhost:3000) -> 200 OK
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(req -> {
                            req.setScheme("http");
                            req.setServerName("localhost");
                            req.setServerPort(3000);
                            return req;
                        })
                        .header(HttpHeaders.HOST, "localhost:3000")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.user.username").value("dev_admin_boot"))
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"));

        // 2. Cross-origin login from allowed origin http://localhost:3000 -> 200 OK
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"));

        // 3. Stale/expired Bearer token on /api/v1/auth/login must not block fresh credential login
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer stale.invalid.token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("ADMIN"));

        // 4. Disallowed external Origin is still blocked by CORS (403)
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://untrusted.example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isForbidden());

        // 5. Protected ADMIN endpoints remain strictly unaccessible without authentication (401)
        mockMvc.perform(post("/api/v1/providers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "ANON_BLOCKED",
                                  "name": "Should Not Register",
                                  "status": "ACTIVE",
                                  "baseLatencyMs": 100,
                                  "failureRate": 0.0,
                                  "timeoutRate": 0.0,
                                  "maxRetryAttempts": 2
                                }
                                """))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/admin/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "anon_admin",
                                  "email": "anon_admin@flowguard.local",
                                  "password": "StrongPassword!123",
                                  "fullName": "Anon Attempt",
                                  "role": "ADMIN"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void bootstrapInitializerIsIdempotentRespectsDisabledFlagAndRejectsWeakPassword() {
        long countBefore = userRepository.count();

        // Re-running bootstrap initializer when dev_admin_boot already exists is a safe no-op
        adminBootstrapInitializer.run(new DefaultApplicationArguments());
        assertThat(userRepository.count()).isEqualTo(countBefore);

        // Disabled bootstrap (e.g., production default) never creates users even when creds are passed
        AdminBootstrapInitializer disabledBootstrap = new AdminBootstrapInitializer(
                authService,
                userRepository,
                false,
                "should_not_exist",
                "should_not_exist@flowguard.local",
                "StrongPass!1234",
                "Disabled Admin");
        disabledBootstrap.run(new DefaultApplicationArguments());
        assertThat(userRepository.findByUsername("should_not_exist")).isEmpty();

        // Weak password (< 8 chars) is rejected fast
        AdminBootstrapInitializer weakPasswordBootstrap = new AdminBootstrapInitializer(
                authService,
                userRepository,
                true,
                "weak_admin",
                "weak_admin@flowguard.local",
                "short",
                "Weak Admin");
        assertThatThrownBy(() -> weakPasswordBootstrap.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 8 characters");
    }

    private String extractToken(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();
    }
}
