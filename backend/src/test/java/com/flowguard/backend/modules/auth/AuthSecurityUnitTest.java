package com.flowguard.backend.modules.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.common.exception.ForbiddenException;
import com.flowguard.backend.common.exception.UnauthorizedException;
import com.flowguard.backend.modules.auth.dto.AuthResponse;
import com.flowguard.backend.modules.auth.dto.LoginRequest;
import com.flowguard.backend.modules.auth.dto.RegisterRequest;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import com.flowguard.backend.modules.auth.service.AuthService;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Unit tests verifying FlowGuard authentication security invariants:
 * OWASP PBKDF2 hashing, minimum JWT secret entropy, algorithm-confusion defense,
 * signature tamper rejection, and deterministic expiration checks.
 */
class AuthSecurityUnitTest {

    private static final String STRONG_SECRET = "FlowGuard-Test-Secret-Key-With-At-Least-32-Bytes!!";

    @Test
    void rejectsWeakJwtSecretShorterThan32BytesAndBlankProductionSecret() {
        UserRepository repo = mock(UserRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC);

        assertThatThrownBy(() -> new AuthService(repo, audit, new ObjectMapper(), clock, "too-short", 3_600_000L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");

        // Production mode (requireConfiguredSecret = true) MUST fail fast when JWT_SECRET is blank
        assertThatThrownBy(() -> new AuthService(repo, audit, new ObjectMapper(), clock, "", 3_600_000L, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void publicRegistrationRejectsAnonymousAdminSelfAssignment() {
        UserRepository repo = mock(UserRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC);
        AuthService authService =
                new AuthService(repo, audit, new ObjectMapper(), clock, STRONG_SECRET, 600_000L);

        assertThatThrownBy(() -> authService.register(new RegisterRequest(
                        "rogue_admin",
                        "rogue@flowguard.local",
                        "UltraStrongPass!987",
                        "Rogue Admin",
                        UserRole.ADMIN)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("ADMIN");
    }

    @Test
    void hashesPasswordsWithOwaspPbkdf2AndRejectsAlgorithmNoneTampering() throws Exception {
        UserRepository repo = mock(UserRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        Instant baseTime = Instant.parse("2026-12-28T12:00:00Z");
        Clock clock = Clock.fixed(baseTime, ZoneOffset.UTC);

        AuthService authService =
                new AuthService(repo, audit, new ObjectMapper(), clock, STRONG_SECRET, 600_000L);

        UUID userId = UUID.randomUUID();
        when(repo.findByUsername("sec_admin")).thenReturn(Optional.empty());
        when(repo.findByEmail("sec_admin@flowguard.local")).thenReturn(Optional.empty());
        when(repo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            Field idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(u, userId);
            return u;
        });

        AuthResponse registered = authService.register(new RegisterRequest(
                "sec_admin",
                "sec_admin@flowguard.local",
                "UltraStrongPass!987",
                "Security Operator",
                UserRole.OPERATOR));

        assertThat(registered.accessToken()).isNotBlank();
        String[] parts = registered.accessToken().split("\\.");
        assertThat(parts).hasSize(3);

        // Craft an alg=none header tamper attempt
        String algNoneHeader = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String tamperedAlgNone = algNoneHeader + "." + parts[1] + "." + parts[2];

        assertThatThrownBy(() -> authService.verifyTokenAndGetProfile("Bearer " + tamperedAlgNone))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Unsupported JWT algorithm");

        // Tamper payload bytes while reusing signature
        String tamperedPayload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("{\"sub\":\"00000000-0000-0000-0000-000000000000\",\"exp\":9999999999}"
                        .getBytes(StandardCharsets.UTF_8));
        String tamperedSigToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        assertThatThrownBy(() -> authService.verifyTokenAndGetProfile("Bearer " + tamperedSigToken))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid JWT signature");
    }

    @Test
    void rejectsExpiredJwtTokensAndWrongPasswords() throws Exception {
        UserRepository repo = mock(UserRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        Instant issuedAt = Instant.parse("2026-12-28T12:00:00Z");
        Clock issueClock = Clock.fixed(issuedAt, ZoneOffset.UTC);

        AuthService issuer =
                new AuthService(repo, audit, new ObjectMapper(), issueClock, STRONG_SECRET, 60_000L);

        UUID userId = UUID.randomUUID();
        User[] stored = new User[1];
        when(repo.findByUsername("exp_op")).thenAnswer(inv -> Optional.ofNullable(stored[0]));
        when(repo.findByEmail("exp_op@flowguard.local")).thenReturn(Optional.empty());
        when(repo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            Field idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(u, userId);
            stored[0] = u;
            return u;
        });

        AuthResponse auth = issuer.register(new RegisterRequest(
                "exp_op", "exp_op@flowguard.local", "ValidPass!1234", "Expiry Operator", UserRole.OPERATOR));
        assertThat(stored[0].getPasswordHash()).startsWith("v2:210000:");

        // Wrong password rejected
        assertThatThrownBy(() -> issuer.login(new LoginRequest("exp_op", "WrongPass!1234")))
                .isInstanceOf(UnauthorizedException.class);

        // Advance clock past 60s expiry -> verifier rejects token
        Clock expiredClock = Clock.fixed(issuedAt.plusSeconds(120), ZoneOffset.UTC);
        AuthService verifier =
                new AuthService(repo, audit, new ObjectMapper(), expiredClock, STRONG_SECRET, 60_000L);

        assertThatThrownBy(() -> verifier.verifyTokenAndGetProfile("Bearer " + auth.accessToken()))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("expired");
    }
}
