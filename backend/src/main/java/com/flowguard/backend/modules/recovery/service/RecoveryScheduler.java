package com.flowguard.backend.modules.recovery.service;

import com.flowguard.backend.modules.recovery.dto.RecoveryCycleSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Periodic background scheduler executing due exponential-backoff retries and
 * verifying uncertain transactions. Controlled via {@code flowguard.recovery.scheduler-enabled}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "flowguard.recovery.scheduler-enabled", havingValue = "true")
public class RecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecoveryScheduler.class);

    private final RecoveryService recoveryService;

    public RecoveryScheduler(RecoveryService recoveryService) {
        this.recoveryService = recoveryService;
    }

    @Scheduled(fixedDelayString = "${flowguard.recovery.scheduler-fixed-delay-ms:10000}")
    public void runScheduledRecoveryCycle() {
        RecoveryCycleSummary summary = recoveryService.runRecoveryCycle(null);
        if (!summary.actions().isEmpty()) {
            log.info(
                    "Recovery cycle completed: uncertainChecked={} resolved={} retriesExecuted={} succeeded={} deferred={} dlq={}",
                    summary.uncertainChecked(),
                    summary.uncertainResolved(),
                    summary.retriesExecuted(),
                    summary.retriesSucceeded(),
                    summary.retriesDeferred(),
                    summary.deadLettered());
        }
    }
}
