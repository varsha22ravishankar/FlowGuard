package com.flowguard.backend.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides an injectable UTC {@link Clock} so time-dependent reliability logic
 * (idempotency expiration, exponential backoff, reconciliation windows) can be
 * tested deterministically without relying on wall-clock sleeps.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock utcClock() {
        return Clock.systemUTC();
    }
}
