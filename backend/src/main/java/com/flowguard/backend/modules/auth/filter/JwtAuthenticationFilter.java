package com.flowguard.backend.modules.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.common.exception.UnauthorizedException;
import com.flowguard.backend.common.response.ApiError;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.auth.context.AuthenticatedUserContext;
import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import com.flowguard.backend.modules.auth.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Central JWT authentication and Role-Based Access Control (RBAC) filter.
 *
 * <p><strong>Behavior:</strong></p>
 * <ul>
 *   <li>Whenever an {@code Authorization: Bearer <token>} header is supplied on any
 *       {@code /api/**} route, validates the token and binds the verified principal into
 *       {@link AuthenticatedUserContext} so RBAC and audit attribution use the authoritative
 *       identity (never client-supplied actor strings).</li>
 *   <li>When {@code flowguard.auth.enforce-jwt=true} (default in {@code prod}), unauthenticated
 *       requests to protected {@code /api/v1/**} endpoints receive {@code 401 UNAUTHORIZED}.</li>
 *   <li>Enforces explicit {@link UserRole#ADMIN}-only RBAC on privileged operational endpoints:
 *       provider mutations, manual transaction status overrides, circuit-breaker resets,
 *       Dead Letter Queue resolution, reconciliation discrepancy resolution, and admin user
 *       provisioning. Authenticated {@link UserRole#OPERATOR} callers receive {@code 403 FORBIDDEN}.</li>
 * </ul>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    public static final String AUTHENTICATED_USER_ATTR = "flowguard.authenticatedUser";

    private static final Pattern PROVIDER_PATCH_PATTERN = Pattern.compile("^/api/v1/providers/[^/]+$");
    private static final Pattern TX_MANUAL_STATUS_PATTERN = Pattern.compile("^/api/v1/transactions/[^/]+/status$");
    private static final Pattern CB_RESET_PATTERN = Pattern.compile("^/api/v1/recovery/circuit-breakers/[^/]+/reset$");
    private static final Pattern DLQ_RESOLVE_PATTERN = Pattern.compile("^/api/v1/recovery/dlq/[^/]+/resolve$");
    private static final Pattern RECON_RESOLVE_PATTERN =
            Pattern.compile("^/api/v1/reconciliation/discrepancies/[^/]+/resolve$");

    private final AuthService authService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final boolean enforceJwt;

    public JwtAuthenticationFilter(
            AuthService authService,
            ObjectMapper objectMapper,
            Clock clock,
            boolean enforceJwt) {
        this.authService = authService;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.enforceJwt = enforceJwt;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            String path = request.getRequestURI();
            String method = request.getMethod();
            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
            boolean publicEndpoint = isPublicEndpoint(path);
            boolean loginEndpoint = "/api/v1/auth/login".equals(path);

            UserProfileResponse authenticatedUser = null;
            if (!loginEndpoint && authHeader != null && !authHeader.isBlank()) {
                try {
                    authenticatedUser = authService.verifyTokenAndGetProfile(authHeader);
                    AuthenticatedUserContext.set(authenticatedUser);
                    request.setAttribute(AUTHENTICATED_USER_ATTR, authenticatedUser);
                } catch (UnauthorizedException ex) {
                    log.warn("Rejected {} {} with 401 UNAUTHORIZED: {}", method, path, ex.getMessage());
                    writeError(response, request, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", ex.getMessage());
                    return;
                }
            } else if (!publicEndpoint && (enforceJwt || isAlwaysAuthenticatedEndpoint(method, path))) {
                log.warn("Rejected unauthenticated {} {} with 401 UNAUTHORIZED", method, path);
                writeError(
                        response,
                        request,
                        HttpStatus.UNAUTHORIZED,
                        "UNAUTHORIZED",
                        "Missing or invalid Bearer token");
                return;
            }

            // Enforce RBAC for ADMIN-only operations whenever authenticated (or when JWT is enforced)
            if (isAdminOnlyEndpoint(method, path) && authenticatedUser != null
                    && authenticatedUser.role() != UserRole.ADMIN) {
                log.warn(
                        "Rejected {} {} with 403 FORBIDDEN for role={}",
                        method,
                        path,
                        authenticatedUser.role());
                writeError(
                        response,
                        request,
                        HttpStatus.FORBIDDEN,
                        "FORBIDDEN",
                        "ADMIN role is required for " + method + " " + path);
                return;
            }

            filterChain.doFilter(request, response);
        } finally {
            AuthenticatedUserContext.clear();
        }
    }

    private boolean isPublicEndpoint(String path) {
        return path.startsWith("/api/v1/health")
                || path.equals("/api/v1/system/info")
                || path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/register");
    }

    private boolean isAlwaysAuthenticatedEndpoint(String method, String path) {
        return "POST".equalsIgnoreCase(method) && "/api/v1/auth/admin/users".equals(path);
    }

    static boolean isAdminOnlyEndpoint(String method, String path) {
        if (method == null || path == null) {
            return false;
        }
        String m = method.toUpperCase();
        if ("POST".equals(m) && "/api/v1/auth/admin/users".equals(path)) {
            return true;
        }
        if ("POST".equals(m) && "/api/v1/providers".equals(path)) {
            return true;
        }
        if ("PATCH".equals(m) && PROVIDER_PATCH_PATTERN.matcher(path).matches()) {
            return true;
        }
        if ("PATCH".equals(m) && TX_MANUAL_STATUS_PATTERN.matcher(path).matches()) {
            return true;
        }
        if ("POST".equals(m) && CB_RESET_PATTERN.matcher(path).matches()) {
            return true;
        }
        if ("POST".equals(m) && DLQ_RESOLVE_PATTERN.matcher(path).matches()) {
            return true;
        }
        return "POST".equals(m) && RECON_RESOLVE_PATTERN.matcher(path).matches();
    }

    private void writeError(
            HttpServletResponse response,
            HttpServletRequest request,
            HttpStatus status,
            String errorCode,
            String message)
            throws IOException {
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        ApiError error = ApiError.of(
                errorCode,
                message,
                status.value(),
                request.getRequestURI(),
                Instant.now(clock),
                correlationId);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), error);
    }
}
