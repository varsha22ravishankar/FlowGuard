package com.flowguard.backend.modules.transaction.dto;

import java.math.BigDecimal;
import java.time.Instant;
import com.flowguard.backend.common.enums.TransactionStatus;

/**
 * Immutable filter criteria for paginated transaction search queries.
 */
public record TransactionFilterCriteria(
        TransactionStatus status,
        String providerCode,
        String currency,
        String correlationId,
        BigDecimal minAmount,
        BigDecimal maxAmount,
        Instant createdFrom,
        Instant createdTo) {

    public static TransactionFilterCriteria empty() {
        return new TransactionFilterCriteria(null, null, null, null, null, null, null, null);
    }
}
