package com.flowguard.backend.modules.auth.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.modules.auth.filter.JwtAuthenticationFilter;
import com.flowguard.backend.modules.auth.service.AuthService;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link JwtAuthenticationFilter} whenever {@link AuthService} is present in
 * the application context (always active in full runtimes while keeping isolated
 * {@code @WebMvcTest} slices cleanly decoupled).
 */
@Configuration
public class AuthFilterConfig {

    @Bean
    @ConditionalOnBean(AuthService.class)
    public JwtAuthenticationFilter jwtAuthenticationFilter(
            AuthService authService,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${flowguard.auth.enforce-jwt:false}") boolean enforceJwt) {
        return new JwtAuthenticationFilter(authService, objectMapper, clock, enforceJwt);
    }
}
