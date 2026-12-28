package com.flowguard.backend.modules.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.exception.UnauthorizedException;
import com.flowguard.backend.common.response.ApiError;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import com.flowguard.backend.modules.auth.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Production-grade JWT authentication guard activated when {@code flowguard.auth.enforce-jwt=true}.
 *
 * <p>Protects all {@code /api/v1/**} operational endpoints with Bearer JWT verification while
 * keeping liveness/readiness probes, auth login/register, OpenAPI docs, and CORS preflight
 * requests accessible.</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
@ConditionalOnProperty(prefix = "flowguard.auth", name = "enforce-jwt", havingValue = "true")
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String AUTHENTICATED_USER_ATTR = "flowguard.authenticatedUser";

    private final AuthService authService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public JwtAuthenticationFilter(AuthService authService, ObjectMapper objectMapper, Clock clock) {
        this.authService = authService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/api/")) {
            return true;
        }
        return path.startsWith("/api/v1/health")
                || path.equals("/api/v1/system/info")
                || path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/register");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            UserProfileResponse profile =
                    authService.verifyTokenAndGetProfile(request.getHeader(HttpHeaders.AUTHORIZATION));
            request.setAttribute(AUTHENTICATED_USER_ATTR, profile);
            filterChain.doFilter(request, response);
        } catch (UnauthorizedException ex) {
            String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
            ApiError error = ApiError.of(
                    "UNAUTHORIZED",
                    ex.getMessage(),
                    HttpStatus.UNAUTHORIZED.value(),
                    request.getRequestURI(),
                    Instant.now(clock),
                    correlationId);
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getWriter(), error);
        }
    }
}
