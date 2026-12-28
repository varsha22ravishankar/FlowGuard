package com.flowguard.backend.modules.reconciliation.service;

import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationDiscrepancyResponse;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationReportResponse;
import com.flowguard.backend.modules.reconciliation.dto.ResolveDiscrepancyRequest;
import com.flowguard.backend.modules.reconciliation.dto.RunReconciliationRequest;
import java.util.List;
import java.util.UUID;

/**
 * Orchestrates FlowGuard's Transaction Reconciliation Engine: comparing internal
 * transaction records against simulated payment-provider settlement records, flagging
 * discrepancies, generating persisted reports, and resolving cases with full audit logs.
 */
public interface ReconciliationService {

    ReconciliationReportResponse runReconciliation(RunReconciliationRequest request);

    List<ReconciliationReportResponse> listReports(String providerCode);

    ReconciliationReportResponse getReportById(UUID reportId);

    List<ReconciliationDiscrepancyResponse> listDiscrepancies(
            ReconciliationStatus status,
            DiscrepancyType discrepancyType,
            String providerCode,
            UUID transactionId);

    ReconciliationDiscrepancyResponse getDiscrepancyById(UUID discrepancyId);

    ReconciliationDiscrepancyResponse resolveDiscrepancy(UUID discrepancyId, ResolveDiscrepancyRequest request);
}
