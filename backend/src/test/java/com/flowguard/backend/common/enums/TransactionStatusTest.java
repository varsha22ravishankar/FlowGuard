package com.flowguard.backend.common.enums;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TransactionStatusTest {

    @Test
    void allowsExpectedLifecycleTransitions() {
        assertThat(TransactionStatus.CREATED.canTransitionTo(TransactionStatus.PROCESSING)).isTrue();
        assertThat(TransactionStatus.CREATED.canTransitionTo(TransactionStatus.FAILED)).isTrue();

        assertThat(TransactionStatus.PROCESSING.canTransitionTo(TransactionStatus.SUCCESS)).isTrue();
        assertThat(TransactionStatus.PROCESSING.canTransitionTo(TransactionStatus.FAILED)).isTrue();
        assertThat(TransactionStatus.PROCESSING.canTransitionTo(TransactionStatus.PENDING)).isTrue();
        assertThat(TransactionStatus.PROCESSING.canTransitionTo(TransactionStatus.RECONCILIATION_REQUIRED)).isTrue();

        assertThat(TransactionStatus.PENDING.canTransitionTo(TransactionStatus.SUCCESS)).isTrue();
        assertThat(TransactionStatus.PENDING.canTransitionTo(TransactionStatus.FAILED)).isTrue();
        assertThat(TransactionStatus.PENDING.canTransitionTo(TransactionStatus.RECONCILIATION_REQUIRED)).isTrue();

        assertThat(TransactionStatus.FAILED.canTransitionTo(TransactionStatus.PROCESSING)).isTrue();

        assertThat(TransactionStatus.RECONCILIATION_REQUIRED.canTransitionTo(TransactionStatus.SUCCESS)).isTrue();
        assertThat(TransactionStatus.RECONCILIATION_REQUIRED.canTransitionTo(TransactionStatus.FAILED)).isTrue();
    }

    @Test
    void rejectsInvalidAndTerminalTransitions() {
        assertThat(TransactionStatus.CREATED.canTransitionTo(TransactionStatus.SUCCESS)).isFalse();
        assertThat(TransactionStatus.CREATED.canTransitionTo(TransactionStatus.PENDING)).isFalse();
        assertThat(TransactionStatus.FAILED.canTransitionTo(TransactionStatus.SUCCESS)).isFalse();
        assertThat(TransactionStatus.CREATED.canTransitionTo(null)).isFalse();

        for (TransactionStatus target : TransactionStatus.values()) {
            assertThat(TransactionStatus.SUCCESS.canTransitionTo(target)).isFalse();
        }
    }

    @Test
    void onlySuccessIsTerminal() {
        assertThat(TransactionStatus.SUCCESS.isTerminal()).isTrue();
        assertThat(TransactionStatus.CREATED.isTerminal()).isFalse();
        assertThat(TransactionStatus.PROCESSING.isTerminal()).isFalse();
        assertThat(TransactionStatus.PENDING.isTerminal()).isFalse();
        assertThat(TransactionStatus.FAILED.isTerminal()).isFalse();
        assertThat(TransactionStatus.RECONCILIATION_REQUIRED.isTerminal()).isFalse();
    }

    @Test
    void providerOutcomeIdentifiesAmbiguousResponses() {
        assertThat(ProviderOutcome.TIMEOUT.isAmbiguous()).isTrue();
        assertThat(ProviderOutcome.PENDING.isAmbiguous()).isTrue();
        assertThat(ProviderOutcome.SUCCESS.isAmbiguous()).isFalse();
        assertThat(ProviderOutcome.FAILURE.isAmbiguous()).isFalse();
    }
}
