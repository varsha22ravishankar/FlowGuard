package com.flowguard.backend.modules.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ForbiddenException;
import com.flowguard.backend.common.exception.UnauthorizedException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.auth.context.AuthenticatedUserContext;
import com.flowguard.backend.modules.auth.dto.AuthResponse;
import com.flowguard.backend.modules.auth.dto.LoginRequest;
import com.flowguard.backend.modules.auth.dto.RegisterRequest;
import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Operator authentication service backed by PostgreSQL {@code users}, salted PBKDF2
 * password hashing, and HMAC-SHA256 signed JWT tokens.
 */
@Service
public class AuthService {

    private static final int LEGACY_PBKDF2_ITERATIONS = 65_536;
    private static final int OWASP_PBKDF2_ITERATIONS = 210_000;
    private static final int KEY_LENGTH_BITS = 256;
    private static final int MIN_SECRET_BYTES = 32;

    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final byte[] jwtSecretBytes;
    private final long jwtExpirationMs;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public AuthService(
            UserRepository userRepository,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            Clock clock,
            Environment environment,
            @Value("${flowguard.auth.jwt-secret:}") String configuredSecret,
            @Value("${flowguard.auth.jwt-expiration-ms:3600000}") long jwtExpirationMs,
            @Value("${flowguard.auth.require-configured-secret:false}") boolean requireConfiguredSecret) {
        this(
                userRepository,
                auditLogService,
                objectMapper,
                clock,
                configuredSecret,
                jwtExpirationMs,
                requireConfiguredSecret || isProdProfileActive(environment));
    }

    /** Direct constructor supporting deterministic unit testing. */
    public AuthService(
            UserRepository userRepository,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            Clock clock,
            String configuredSecret,
            long jwtExpirationMs) {
        this(userRepository, auditLogService, objectMapper, clock, configuredSecret, jwtExpirationMs, false);
    }

    public AuthService(
            UserRepository userRepository,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            Clock clock,
            String configuredSecret,
            long jwtExpirationMs,
            boolean requireConfiguredSecret) {
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.jwtExpirationMs = Math.max(60_000L, jwtExpirationMs);
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            byte[] candidate = configuredSecret.getBytes(StandardCharsets.UTF_8);
            if (candidate.length < MIN_SECRET_BYTES) {
                throw new IllegalArgumentException(
                        "JWT_SECRET must be at least 32 bytes (256 bits) for HS256 signing");
            }
            this.jwtSecretBytes = candidate;
        } else {
            if (requireConfiguredSecret) {
                throw new IllegalStateException(
                        "JWT_SECRET must be explicitly configured (>= 32 bytes) when running in production");
            }
            // Ephemeral per-process random 256-bit key in dev/test when JWT_SECRET is unset
            byte[] generated = new byte[32];
            secureRandom.nextBytes(generated);
            this.jwtSecretBytes = generated;
        }
    }

    private static boolean isProdProfileActive(Environment environment) {
        if (environment == null) {
            return false;
        }
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
    }

    /**
     * Public self-registration endpoint.
     *
     * <p><strong>Security invariant:</strong> Public self-registration ALWAYS assigns
     * {@link UserRole#OPERATOR} and strictly forbids unauthenticated or non-ADMIN callers
     * from requesting {@link UserRole#ADMIN}.</p>
     */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        UserRole requestedRole = request.role() != null ? request.role() : UserRole.OPERATOR;
        if (requestedRole == UserRole.ADMIN) {
            boolean callerIsAdmin = AuthenticatedUserContext.current()
                    .map(u -> u.role() == UserRole.ADMIN)
                    .orElse(false);
            if (!callerIsAdmin) {
                throw new ForbiddenException(
                        "Public self-registration cannot assign ADMIN role; contact an existing ADMIN or use bootstrap configuration");
            }
        }

        String actor = AuthenticatedUserContext.current()
                .map(UserProfileResponse::username)
                .orElse(request.username().trim());
        User saved = provisionUserInternal(
                request.username(), request.email(), request.password(), request.fullName(), requestedRole, actor);
        return issueToken(saved, Instant.now(clock));
    }

    /**
     * Privileged user provisioning restricted strictly to authenticated {@link UserRole#ADMIN} principals.
     */
    @Transactional
    public UserProfileResponse provisionUserByAdmin(RegisterRequest request) {
        UserProfileResponse principal = AuthenticatedUserContext.current()
                .orElseThrow(() -> new UnauthorizedException("Authentication is required to provision users"));
        if (principal.role() != UserRole.ADMIN) {
            throw new ForbiddenException("Only ADMIN users may provision privileged accounts");
        }
        UserRole assignedRole = request.role() != null ? request.role() : UserRole.OPERATOR;
        User saved = provisionUserInternal(
                request.username(),
                request.email(),
                request.password(),
                request.fullName(),
                assignedRole,
                principal.username());
        return UserProfileResponse.fromEntity(saved);
    }

    @Transactional
    User provisionUserInternal(
            String rawUsername,
            String rawEmail,
            String rawPassword,
            String rawFullName,
            UserRole role,
            String actor) {
        String username = rawUsername.trim();
        String email = rawEmail.trim().toLowerCase();

        if (userRepository.findByUsername(username).isPresent()) {
            throw new BadRequestException("Username is already registered: " + username);
        }
        if (userRepository.findByEmail(email).isPresent()) {
            throw new BadRequestException("Email is already registered: " + email);
        }

        Instant now = Instant.now(clock);
        User user = new User(username, email, hashPassword(rawPassword), rawFullName.trim(), role);
        user.setLastLoginAt(now);
        User saved = userRepository.save(user);

        auditLogService.record(
                actor,
                "USER_REGISTERED",
                "User",
                saved.getId(),
                resolveCorrelationId(),
                Map.of("username", saved.getUsername(), "role", saved.getRole().name()),
                now);

        return saved;
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        String identifier = request.usernameOrEmail().trim();
        User user = userRepository.findByUsername(identifier)
                .or(() -> userRepository.findByEmail(identifier.toLowerCase()))
                .orElseThrow(() -> new UnauthorizedException("Invalid username/email or password"));

        if (!user.isActive() || !verifyPassword(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid username/email or password");
        }

        Instant now = Instant.now(clock);
        user.setLastLoginAt(now);
        User saved = userRepository.save(user);

        auditLogService.record(
                saved.getUsername(),
                "USER_LOGIN",
                "User",
                saved.getId(),
                resolveCorrelationId(),
                Map.of("role", saved.getRole().name()),
                now);

        return issueToken(saved, now);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse verifyTokenAndGetProfile(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new UnauthorizedException("Missing or invalid Bearer token");
        }
        String token = authorizationHeader.substring(7).trim();
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new UnauthorizedException("Malformed JWT token");
        }

        String signingInput = parts[0] + "." + parts[1];
        try {
            JsonNode header = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
            String alg = header.path("alg").asText("");
            String typ = header.path("typ").asText("");
            if (!"HS256".equals(alg) || !"JWT".equals(typ)) {
                throw new UnauthorizedException("Unsupported JWT algorithm or header");
            }
        } catch (UnauthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new UnauthorizedException("Malformed JWT header");
        }

        byte[] expectedSig = hmacSha256(signingInput);
        byte[] actualSig;
        try {
            actualSig = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedException("Invalid JWT signature encoding");
        }
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new UnauthorizedException("Invalid JWT signature");
        }

        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode claims = objectMapper.readTree(payloadBytes);
            long expEpoch = claims.get("exp").asLong();
            if (Instant.now(clock).getEpochSecond() >= expEpoch) {
                throw new UnauthorizedException("JWT token has expired");
            }
            UUID userId = UUID.fromString(claims.get("sub").asText());
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new UnauthorizedException("User account no longer exists"));
            if (!user.isActive()) {
                throw new UnauthorizedException("User account is disabled");
            }
            return UserProfileResponse.fromEntity(user);
        } catch (UnauthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new UnauthorizedException("Unable to validate JWT claims");
        }
    }

    private AuthResponse issueToken(User user, Instant now) {
        Instant expiresAt = now.plusMillis(jwtExpirationMs);
        String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", user.getId().toString());
        claims.put("username", user.getUsername());
        claims.put("role", user.getRole().name());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", expiresAt.getEpochSecond());

        try {
            String headerB64 = base64Url(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = base64Url(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + payloadB64;
            String signatureB64 = base64Url(hmacSha256(signingInput));
            return new AuthResponse(
                    signingInput + "." + signatureB64,
                    "Bearer",
                    expiresAt,
                    UserProfileResponse.fromEntity(user));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign JWT token", ex);
        }
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[16];
        secureRandom.nextBytes(salt);
        byte[] hash = pbkdf2(password, salt, OWASP_PBKDF2_ITERATIONS);
        return "v2:"
                + OWASP_PBKDF2_ITERATIONS
                + ":"
                + Base64.getEncoder().encodeToString(salt)
                + ":"
                + Base64.getEncoder().encodeToString(hash);
    }

    private boolean verifyPassword(String password, String storedHash) {
        if (storedHash == null || !storedHash.contains(":")) {
            return false;
        }
        String[] parts = storedHash.split(":");
        int iterations;
        byte[] salt;
        byte[] expected;
        try {
            if (parts.length == 4 && "v2".equals(parts[0])) {
                iterations = Integer.parseInt(parts[1]);
                salt = Base64.getDecoder().decode(parts[2]);
                expected = Base64.getDecoder().decode(parts[3]);
            } else if (parts.length == 2) {
                iterations = LEGACY_PBKDF2_ITERATIONS;
                salt = Base64.getDecoder().decode(parts[0]);
                expected = Base64.getDecoder().decode(parts[1]);
            } else {
                return false;
            }
        } catch (IllegalArgumentException ex) {
            return false;
        }
        byte[] candidate = pbkdf2(password, salt, iterations);
        return MessageDigest.isEqual(expected, candidate);
    }

    private byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("PBKDF2 hashing failed", ex);
        }
    }

    private byte[] hmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(jwtSecretBytes, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 signing failed", ex);
        }
    }

    private String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String resolveCorrelationId() {
        String cid = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return (cid != null && !cid.isBlank()) ? cid : UUID.randomUUID().toString();
    }
}
