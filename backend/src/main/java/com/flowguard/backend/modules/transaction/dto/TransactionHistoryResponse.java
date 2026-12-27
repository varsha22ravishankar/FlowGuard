package com.flowguard.backend.modules.transaction.dto;

import com.flowguard.backend.modules.monitoring.dto.AuditLogResponse;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.recovery.dto.RetryAttemptResponse;
import java.util.List;

/**
 * Unified chronological history view for a transaction, combining its current state,
 * ordered lifecycle events, recorded provider requests/responses, recovery retry
 * attempts, and append-only audit logs.
 */
public record TransactionHistoryResponse(
        TransactionResponse transaction,
        List<TransactionEventResponse> events,
        List<ProviderResponseDto> providerResponses,
        List<RetryAttemptResponse> retryAttempts,
        List<AuditLogResponse> auditLogs) {
}
