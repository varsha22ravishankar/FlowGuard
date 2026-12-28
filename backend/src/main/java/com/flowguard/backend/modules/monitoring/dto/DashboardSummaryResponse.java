package com.flowguard.backend.modules.monitoring.dto;

import com.flowguard.backend.modules.provider.dto.ProviderHealthResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import java.math.BigDecimal;
import java.util.List;

/**
 * Real-time aggregated overview returned by {@code GET /api/v1/monitoring/dashboard}.
 */
public record DashboardSummaryResponse(
        long totalTransactions,
        long successfulTransactions,
        long failedTransactions,
        long pendingTransactions,
        long processingTransactions,
        long reconciliationRequiredTransactions,
        long openDiscrepancies,
        long openAlerts,
        long openDeadLetterCount,
        BigDecimal totalVolume,
        BigDecimal successRate,
        List<ProviderHealthResponse> providerHealth,
        List<TransactionTrendPoint> transactionTrends,
        List<TransactionEventResponse> recentEvents,
        List<AnomalyAlertResponse> recentAlerts) {

    public record TransactionTrendPoint(
            String bucket,
            long total,
            long success,
            long failed,
            long pending,
            BigDecimal volume) {
    }
}
