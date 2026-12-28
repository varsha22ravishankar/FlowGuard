package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.enums.ProviderStatus;
import java.time.Instant;
import java.util.List;

/**
 * Service Provider Interface (SPI) for payment processing integrations in FlowGuard.
 *
 * <p>Additional simulated providers can be added by implementing this interface and
 * registering a Spring bean; {@link PaymentProviderRegistry} resolves the matching
 * provider by code.</p>
 *
 * <p>Safety invariant: {@link #processPayment(ProviderPaymentRequest)} may return
 * ambiguous outcomes ({@code TIMEOUT}, {@code PENDING}). Callers must verify the
 * authoritative outcome via {@link #checkTransactionStatus(ProviderStatusCheckRequest)}
 * before treating a transaction as failed or scheduling a retry.</p>
 */
public interface PaymentProvider {

    /** Human-readable identifier of this provider implementation (e.g. {@code SIMULATED_DEFAULT}). */
    String providerType();

    /** Returns {@code true} if this implementation handles the given configured provider code. */
    boolean supports(String providerCode);

    /** Dispatches a payment processing request to the provider. */
    ProviderExecutionResult processPayment(ProviderPaymentRequest request);

    /** Queries the provider for the authoritative status of a previously dispatched transaction. */
    ProviderExecutionResult checkTransactionStatus(ProviderStatusCheckRequest request);

    /** Fetches simulated settlement ledger records for reconciliation within an optional time window. */
    default List<ProviderLedgerRecord> fetchTransactionRecords(String providerCode, Instant from, Instant to) {
        return List.of();
    }

    /** Reports current health and operational readiness of this provider implementation. */
    ProviderHealthCheckResult checkHealth(String providerCode, ProviderStatus configuredStatus, boolean active);
}
