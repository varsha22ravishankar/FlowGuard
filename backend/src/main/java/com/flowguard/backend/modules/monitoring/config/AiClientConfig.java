package com.flowguard.backend.modules.monitoring.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configures a dedicated {@link RestClient.Builder} for the Python FastAPI anomaly service
 * with bounded connect/read timeouts so slow AI calls never stall backend threads.
 */
@Configuration
public class AiClientConfig {

    public static final String AI_REST_CLIENT_BUILDER = "aiRestClientBuilder";

    @Bean(name = AI_REST_CLIENT_BUILDER)
    public RestClient.Builder aiRestClientBuilder(AiServiceProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        return RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory);
    }

    @Bean
    public RestClient aiRestClient(@Qualifier(AI_REST_CLIENT_BUILDER) RestClient.Builder builder) {
        return builder.build();
    }
}
