package com.flowguard.backend.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3 / Swagger UI specification for FlowGuard REST APIs.
 * Accessible at {@code /swagger-ui.html} and {@code /v3/api-docs}.
 */
@Configuration
public class OpenApiConfig {

    private static final String BEARER_SCHEME = "BearerAuth";

    @Bean
    public OpenAPI flowGuardOpenAPI(
            @Value("${flowguard.app.version:1.0.0}") String version,
            @Value("${flowguard.app.phase:Production Demo Ready}") String phase) {
        return new OpenAPI()
                .info(new Info()
                        .title("FlowGuard — Financial Transaction Reliability & Monitoring API")
                        .version(version)
                        .description(
                                "Modular fintech reliability platform (" + phase + ") providing "
                                        + "state-machine-governed simulated payment processing, idempotency protection, "
                                        + "verified recovery & circuit breaking, reconciliation, Kafka Transactional Outbox "
                                        + "event streaming, Redis telemetry caching, and advisory-only AI anomaly detection.\n\n"
                                        + "**Simulation Notice:** FlowGuard connects strictly to simulated payment providers "
                                        + "and synthetic telemetry datasets. It never processes real funds or real banking credentials.")
                        .contact(new Contact().name("FlowGuard Engineering"))
                        .license(new License().name("MIT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(
                                BEARER_SCHEME,
                                new SecurityScheme()
                                        .name(BEARER_SCHEME)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("Optional in dev; required when AUTH_ENFORCE_JWT=true")));
    }
}
