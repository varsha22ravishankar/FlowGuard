import { axiosClient, unwrapApi } from './axiosClient';
import type {
  AiAnomalyAnalysisResult,
  AiServiceStatusResponse,
  AnomalyAlertResponse,
  AnomalyAlertStatus,
  AnomalySeverity,
  ApiResponse,
  AuditLogResponse,
  AuthResponse,
  CircuitBreakerSnapshot,
  CreateTransactionPayload,
  DashboardSummaryResponse,
  DeadLetterResponse,
  DeadLetterStatus,
  DiscrepancyType,
  EligibleRecoveryOverview,
  EventType,
  HealthStatusResponse,
  MessagingStatusResponse,
  OutboxEventResponse,
  OutboxRelaySummary,
  PagedResponse,
  PaymentProviderResponse,
  ProviderHealthResponse,
  ProviderResponseDto,
  ProviderStatus,
  ReconciliationDiscrepancyResponse,
  ReconciliationReportResponse,
  ReconciliationStatus,
  RecoveryActionResult,
  RecoveryCycleSummary,
  RetryAttemptResponse,
  SimulationScenario,
  TransactionEventResponse,
  TransactionHistoryResponse,
  TransactionResponse,
  TransactionStatus,
  UserProfileResponse,
  UserRole,
} from '../types/api';

export const monitoringApi = {
  getHealth: () => unwrapApi(axiosClient.get<ApiResponse<HealthStatusResponse>>('/api/v1/health')),
  getDashboard: () =>
    unwrapApi(axiosClient.get<ApiResponse<DashboardSummaryResponse>>('/api/v1/monitoring/dashboard')),
};

export interface TransactionQueryParams {
  status?: TransactionStatus | '';
  providerCode?: string;
  currency?: string;
  correlationId?: string;
  minAmount?: string;
  maxAmount?: string;
  page?: number;
  size?: number;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
}

export const transactionsApi = {
  list: (params: TransactionQueryParams) => {
    const cleanParams = Object.fromEntries(
      Object.entries(params).filter(([, v]) => v !== '' && v !== undefined && v !== null),
    );
    return unwrapApi(
      axiosClient.get<ApiResponse<PagedResponse<TransactionResponse>>>('/api/v1/transactions', {
        params: cleanParams,
      }),
    );
  },

  create: async (payload: CreateTransactionPayload, idempotencyKey?: string) => {
    const headers: Record<string, string> = {};
    if (idempotencyKey && idempotencyKey.trim()) {
      headers['Idempotency-Key'] = idempotencyKey.trim();
    }
    const res = await axiosClient.post<ApiResponse<TransactionResponse>>(
      '/api/v1/transactions',
      payload,
      { headers },
    );
    return {
      transaction: res.data.data,
      replayed: res.headers['idempotency-replayed'] === 'true',
      correlationId: res.data.correlationId,
    };
  },

  getById: (id: string) =>
    unwrapApi(axiosClient.get<ApiResponse<TransactionResponse>>(`/api/v1/transactions/${id}`)),

  getHistory: (id: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<TransactionHistoryResponse>>(`/api/v1/transactions/${id}/history`),
    ),

  getEvents: (id: string, eventType?: EventType) =>
    unwrapApi(
      axiosClient.get<ApiResponse<TransactionEventResponse[]>>(`/api/v1/transactions/${id}/events`, {
        params: eventType ? { eventType } : undefined,
      }),
    ),

  getProviderResponses: (id: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<ProviderResponseDto[]>>(
        `/api/v1/transactions/${id}/provider-responses`,
      ),
    ),

  getOutboxEvents: (id: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<OutboxEventResponse[]>>(
        `/api/v1/transactions/${id}/outbox-events`,
      ),
    ),

  process: (id: string, simulationScenario?: SimulationScenario, idempotencyKey?: string) => {
    const headers: Record<string, string> = {};
    if (idempotencyKey && idempotencyKey.trim()) {
      headers['Idempotency-Key'] = idempotencyKey.trim();
    }
    return unwrapApi(
      axiosClient.post<ApiResponse<TransactionResponse>>(
        `/api/v1/transactions/${id}/process`,
        simulationScenario ? { simulationScenario } : {},
        { headers },
      ),
    );
  },

  verify: (id: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<TransactionResponse>>(`/api/v1/transactions/${id}/verify`),
    ),

  transitionStatus: (
    id: string,
    payload: {
      targetStatus: TransactionStatus;
      failureReason?: string;
      providerTransactionRef?: string;
      actor?: string;
      notes?: string;
    },
  ) =>
    unwrapApi(
      axiosClient.patch<ApiResponse<TransactionResponse>>(
        `/api/v1/transactions/${id}/status`,
        payload,
      ),
    ),
};

export const providersApi = {
  list: () => unwrapApi(axiosClient.get<ApiResponse<PaymentProviderResponse[]>>('/api/v1/providers')),
  getAllHealth: () =>
    unwrapApi(axiosClient.get<ApiResponse<ProviderHealthResponse[]>>('/api/v1/providers/health')),
  create: (payload: {
    code: string;
    name: string;
    status: ProviderStatus;
    baseLatencyMs: number;
    failureRate: number;
    timeoutRate: number;
    maxRetryAttempts: number;
  }) => unwrapApi(axiosClient.post<ApiResponse<PaymentProviderResponse>>('/api/v1/providers', payload)),
  update: (
    code: string,
    payload: {
      name?: string;
      status?: ProviderStatus;
      baseLatencyMs?: number;
      failureRate?: number;
      timeoutRate?: number;
      maxRetryAttempts?: number;
      active?: boolean;
    },
  ) =>
    unwrapApi(
      axiosClient.patch<ApiResponse<PaymentProviderResponse>>(`/api/v1/providers/${code}`, payload),
    ),
};

export const recoveryApi = {
  getEligible: () =>
    unwrapApi(axiosClient.get<ApiResponse<EligibleRecoveryOverview>>('/api/v1/recovery/eligible')),
  scheduleRetry: (txId: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<RecoveryActionResult>>(
        `/api/v1/recovery/transactions/${txId}/schedule`,
      ),
    ),
  recoverTransaction: (
    txId: string,
    options?: { simulationScenario?: SimulationScenario; ignoreBackoffWindow?: boolean },
  ) =>
    unwrapApi(
      axiosClient.post<ApiResponse<RecoveryActionResult>>(
        `/api/v1/recovery/transactions/${txId}/recover`,
        null,
        { params: options },
      ),
    ),
  runCycle: (simulationScenario?: SimulationScenario) =>
    unwrapApi(
      axiosClient.post<ApiResponse<RecoveryCycleSummary>>('/api/v1/recovery/run', null, {
        params: simulationScenario ? { simulationScenario } : undefined,
      }),
    ),
  getRetryAttempts: (txId: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<RetryAttemptResponse[]>>(
        `/api/v1/recovery/transactions/${txId}/retries`,
      ),
    ),
  listDlq: (status?: DeadLetterStatus | '') =>
    unwrapApi(
      axiosClient.get<ApiResponse<DeadLetterResponse[]>>('/api/v1/recovery/dlq', {
        params: status ? { status } : undefined,
      }),
    ),
  resolveDlq: (dlqId: string, resolutionNotes: string, actor?: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<DeadLetterResponse>>(`/api/v1/recovery/dlq/${dlqId}/resolve`, {
        resolutionNotes,
        actor,
      }),
    ),
  getCircuitBreakers: () =>
    unwrapApi(
      axiosClient.get<ApiResponse<CircuitBreakerSnapshot[]>>('/api/v1/recovery/circuit-breakers'),
    ),
  resetCircuitBreaker: (providerCode: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<CircuitBreakerSnapshot>>(
        `/api/v1/recovery/circuit-breakers/${providerCode}/reset`,
      ),
    ),
};

export const reconciliationApi = {
  run: (payload?: { providerCode?: string; actor?: string }) =>
    unwrapApi(
      axiosClient.post<ApiResponse<ReconciliationReportResponse>>(
        '/api/v1/reconciliation/run',
        payload ?? {},
      ),
    ),
  listReports: (providerCode?: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<ReconciliationReportResponse[]>>('/api/v1/reconciliation/reports', {
        params: providerCode ? { providerCode } : undefined,
      }),
    ),
  getReport: (reportId: string) =>
    unwrapApi(
      axiosClient.get<ApiResponse<ReconciliationReportResponse>>(
        `/api/v1/reconciliation/reports/${reportId}`,
      ),
    ),
  listDiscrepancies: (params?: {
    status?: ReconciliationStatus | '';
    discrepancyType?: DiscrepancyType | '';
    providerCode?: string;
    transactionId?: string;
  }) => {
    const cleanParams = params
      ? Object.fromEntries(Object.entries(params).filter(([, v]) => v !== '' && v !== undefined))
      : undefined;
    return unwrapApi(
      axiosClient.get<ApiResponse<ReconciliationDiscrepancyResponse[]>>(
        '/api/v1/reconciliation/discrepancies',
        { params: cleanParams },
      ),
    );
  },
  resolveDiscrepancy: (
    id: string,
    payload: { resolutionStatus: ReconciliationStatus; resolutionNotes: string; actor?: string },
  ) =>
    unwrapApi(
      axiosClient.post<ApiResponse<ReconciliationDiscrepancyResponse>>(
        `/api/v1/reconciliation/discrepancies/${id}/resolve`,
        payload,
      ),
    ),
};

export const alertsApi = {
  list: (params?: { status?: AnomalyAlertStatus | ''; severity?: AnomalySeverity | '' }) => {
    const cleanParams = params
      ? Object.fromEntries(Object.entries(params).filter(([, v]) => v !== '' && v !== undefined))
      : undefined;
    return unwrapApi(
      axiosClient.get<ApiResponse<AnomalyAlertResponse[]>>('/api/v1/alerts', { params: cleanParams }),
    );
  },
  create: (payload: {
    alertType: string;
    severity: AnomalySeverity;
    anomalyScore: number;
    summary: string;
    providerCode?: string;
    transactionId?: string;
  }) => unwrapApi(axiosClient.post<ApiResponse<AnomalyAlertResponse>>('/api/v1/alerts', payload)),
  acknowledge: (id: string, actor?: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<AnomalyAlertResponse>>(`/api/v1/alerts/${id}/acknowledge`, null, {
        params: actor ? { actor } : undefined,
      }),
    ),
  resolve: (id: string, status: 'RESOLVED' | 'FALSE_POSITIVE', actor?: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<AnomalyAlertResponse>>(`/api/v1/alerts/${id}/resolve`, null, {
        params: { status, ...(actor ? { actor } : {}) },
      }),
    ),
  getAiStatus: () =>
    unwrapApi(axiosClient.get<ApiResponse<AiServiceStatusResponse>>('/api/v1/alerts/ai/status')),
  analyzeTransaction: (transactionId: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<AiAnomalyAnalysisResult>>(
        `/api/v1/alerts/analyze/transaction/${transactionId}`,
      ),
    ),
  analyzeProvider: (providerCode: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<AiAnomalyAnalysisResult>>(
        `/api/v1/alerts/analyze/provider/${encodeURIComponent(providerCode)}`,
      ),
    ),
};

export const auditApi = {
  search: (params: {
    entityType?: string;
    entityId?: string;
    action?: string;
    correlationId?: string;
    actorIdentifier?: string;
    page?: number;
    size?: number;
  }) => {
    const cleanParams = Object.fromEntries(
      Object.entries(params).filter(([, v]) => v !== '' && v !== undefined && v !== null),
    );
    return unwrapApi(
      axiosClient.get<ApiResponse<PagedResponse<AuditLogResponse>>>('/api/v1/audit-logs', {
        params: cleanParams,
      }),
    );
  },
};

export const authApi = {
  login: (usernameOrEmail: string, password: string) =>
    unwrapApi(
      axiosClient.post<ApiResponse<AuthResponse>>('/api/v1/auth/login', {
        usernameOrEmail,
        password,
      }),
    ),
  register: (payload: {
    username: string;
    email: string;
    password: string;
    fullName: string;
    role?: UserRole;
  }) => unwrapApi(axiosClient.post<ApiResponse<AuthResponse>>('/api/v1/auth/register', payload)),
  me: () => unwrapApi(axiosClient.get<ApiResponse<UserProfileResponse>>('/api/v1/auth/me')),
};

export const messagingApi = {
  getStatus: () =>
    unwrapApi(axiosClient.get<ApiResponse<MessagingStatusResponse>>('/api/v1/messaging/status')),
  relayOutbox: () =>
    unwrapApi(axiosClient.post<ApiResponse<OutboxRelaySummary>>('/api/v1/messaging/outbox/relay')),
};
