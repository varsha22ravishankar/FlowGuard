package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Authoritative transaction record returned by a simulated payment provider's settlement
 * ledger for reconciliation against FlowGuard's internal records.
 */
public record ProviderLedgerRecord(
        UUID transactionId,
        String referenceCode,
        String providerCode,
        String providerReference,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        Instant recordedAt) {
}
