export type TransactionStatus =
  | 'CREATED'
  | 'PROCESSING'
  | 'SUCCESS'
  | 'FAILED'
  | 'PENDING'
  | 'RECONCILIATION_REQUIRED';

export type ProviderStatus = 'ACTIVE' | 'DEGRADED' | 'DISABLED';
export type ProviderOutcome = 'SUCCESS' | 'FAILURE' | 'TIMEOUT' | 'PENDING';
export type ProviderOperationType = 'PAYMENT_DISPATCH' | 'STATUS_VERIFICATION';
export type CircuitBreakerState = 'CLOSED' | 'OPEN' | 'HALF_OPEN';
export type RetryStatus = 'SCHEDULED' | 'IN_PROGRESS' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
export type DeadLetterStatus = 'OPEN' | 'REQUEUED' | 'RESOLVED' | 'DISCARDED';
export type ReconciliationStatus = 'OPEN' | 'IN_PROGRESS' | 'RESOLVED_SUCCESS' | 'RESOLVED_FAILED' | 'ESCALATED';
export type ReconciliationReportStatus = 'COMPLETED' | 'COMPLETED_WITH_DISCREPANCIES';
export type DiscrepancyType =
  | 'MISSING_IN_PROVIDER'
  | 'MISSING_INTERNALLY'
  | 'AMOUNT_MISMATCH'
  | 'CURRENCY_MISMATCH'
  | 'STATUS_MISMATCH'
  | 'MULTIPLE_MISMATCHES';
export type AnomalySeverity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
export type AnomalyAlertStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED' | 'FALSE_POSITIVE';
export type UserRole = 'ADMIN' | 'OPERATOR';
export type SimulationScenario =
  | 'AUTO'
  | 'SUCCESS'
  | 'FAILURE'
  | 'TIMEOUT'
  | 'PENDING'
  | 'TIMEOUT_THEN_SUCCESS'
  | 'TIMEOUT_THEN_FAILURE'
  | 'PENDING_THEN_SUCCESS'
  | 'PENDING_THEN_FAILURE';

export type EventType =
  | 'TRANSACTION_CREATED'
  | 'PROVIDER_DISPATCHED'
  | 'PROVIDER_RESPONSE_RECEIVED'
  | 'STATUS_CHANGED'
  | 'IDEMPOTENCY_REPLAYED'
  | 'IDEMPOTENCY_CONFLICT'
  | 'RETRY_SCHEDULED'
  | 'RETRY_EXECUTED'
  | 'RECONCILIATION_FLAGGED'
  | 'RECONCILIATION_RESOLVED'
  | 'ANOMALY_DETECTED'
  | 'DEAD_LETTERED';

export interface ApiResponse<T> {
  success: boolean;
  data: T;
  timestamp: string;
  correlationId?: string;
}

export interface ApiFieldError {
  field: string;
  message: string;
}

export interface ApiError {
  success: false;
  errorCode: string;
  message: string;
  status: number;
  path: string;
  timestamp: string;
  correlationId?: string;
  fieldErrors?: ApiFieldError[];
}

export interface PagedResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}

export interface HealthStatusResponse {
  status: string;
  service: string;
  version: string;
  phase: string;
  uptimeSeconds: number;
  activeProfiles: string[];
}

export interface SystemInfoResponse {
  service: string;
  version: string;
  phase: string;
  status: string;
  activeProfiles: string[];
  supportedStatuses: TransactionStatus[];
}

export interface ActuatorHealthResponse {
  status: string;
  components?: Record<string, { status: string }>;
}

export interface TransactionResponse {
  id: string;
  referenceCode: string;
  idempotencyKey?: string;
  providerCode: string;
  providerName: string;
  payerIdentifier: string;
  payeeIdentifier: string;
  amount: number;
  currency: string;
  status: TransactionStatus;
  allowedNextStatuses: TransactionStatus[];
  providerTransactionRef?: string;
  correlationId: string;
  failureReason?: string;
  retryCount: number;
  metadata?: Record<string, unknown>;
  completedAt?: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateTransactionPayload {
  amount: number;
  currency: string;
  providerCode: string;
  payerIdentifier: string;
  payeeIdentifier: string;
  metadata?: Record<string, unknown>;
}

export interface TransactionEventResponse {
  id: string;
  transactionId: string;
  sequenceNumber: number;
  eventType: EventType;
  fromStatus?: TransactionStatus;
  toStatus?: TransactionStatus;
  correlationId: string;
  actor: string;
  details?: string;
  metadata?: Record<string, unknown>;
  occurredAt: string;
}

export interface ProviderResponseDto {
  id: string;
  transactionId: string;
  providerCode: string;
  operationType: ProviderOperationType;
  outcome: ProviderOutcome;
  providerReference?: string;
  httpStatusCode?: number;
  responseCode?: string;
  responseMessage?: string;
  latencyMs: number;
  requestPayload?: string;
  rawPayload?: string;
  receivedAt: string;
}

export interface RetryAttemptResponse {
  id: string;
  transactionId: string;
  attemptNumber: number;
  status: RetryStatus;
  backoffDelayMs: number;
  scheduledAt: string;
  executedAt?: string;
  completedAt?: string;
  errorCode?: string;
  errorMessage?: string;
  createdAt: string;
}

export interface AuditLogResponse {
  id: string;
  actorUserId?: string;
  actorIdentifier: string;
  action: string;
  entityType: string;
  entityId?: string;
  correlationId: string;
  ipAddress?: string;
  details?: string;
  occurredAt: string;
  createdAt: string;
}

export interface OutboxEventResponse {
  id: string;
  aggregateType: string;
  aggregateId: string;
  sequenceNumber: number;
  eventType: string;
  topic: string;
  partitionKey: string;
  payload: string;
  headers?: string;
  status: 'PENDING' | 'PROCESSING' | 'PUBLISHED' | 'FAILED';
  retryCount: number;
  nextAttemptAt: string;
  publishedAt?: string;
  createdAt: string;
}

export interface TransactionHistoryResponse {
  transaction: TransactionResponse;
  events: TransactionEventResponse[];
  providerResponses: ProviderResponseDto[];
  retryAttempts: RetryAttemptResponse[];
  auditLogs: AuditLogResponse[];
}

export interface PaymentProviderResponse {
  id: string;
  code: string;
  name: string;
  status: ProviderStatus;
  baseLatencyMs: number;
  failureRate: number;
  timeoutRate: number;
  maxRetryAttempts: number;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface ProviderHealthResponse {
  code: string;
  name: string;
  providerType: string;
  configuredStatus: ProviderStatus;
  operationalStatus: string;
  circuitBreakerState: CircuitBreakerState;
  consecutiveFailures: number;
  active: boolean;
  simulated: boolean;
  baseLatencyMs: number;
  configuredFailureRate: number;
  configuredTimeoutRate: number;
  totalRequests: number;
  successCount: number;
  failureCount: number;
  timeoutCount: number;
  pendingCount: number;
  observedSuccessRate?: number;
  averageLatencyMs?: number;
  checkedAt: string;
  details: string;
}

export interface CircuitBreakerSnapshot {
  providerCode: string;
  state: CircuitBreakerState;
  consecutiveFailures: number;
  lastFailureAt?: string;
  openUntil?: string;
}

export interface DeadLetterResponse {
  id: string;
  transactionId: string;
  transactionReferenceCode: string;
  providerCode: string;
  status: DeadLetterStatus;
  failureCategory: string;
  totalAttempts: number;
  lastErrorCode?: string;
  lastErrorMessage?: string;
  deadLetteredAt: string;
  resolvedAt?: string;
  resolutionNotes?: string;
  createdAt: string;
}

export interface RecoveryActionResult {
  transactionId: string;
  referenceCode: string;
  outcome: string;
  transactionStatus: TransactionStatus;
  attemptNumber?: number;
  backoffDelayMs?: number;
  nextScheduledAt?: string;
  deadLetterId?: string;
  details: string;
}

export interface RecoveryCycleSummary {
  executedAt: string;
  uncertainChecked: number;
  uncertainResolved: number;
  retriesExecuted: number;
  retriesSucceeded: number;
  retriesDeferred: number;
  deadLettered: number;
  actions: RecoveryActionResult[];
}

export interface EligibleRecoveryOverview {
  retryEligibleFailed: TransactionResponse[];
  uncertainRequiringVerification: TransactionResponse[];
  openDeadLetterCount: number;
}

export interface ReconciliationDiscrepancyResponse {
  id: string;
  reportId?: string;
  transactionId?: string;
  transactionReferenceCode?: string;
  providerCode?: string;
  externalReference?: string;
  status: ReconciliationStatus;
  discrepancyType: DiscrepancyType;
  expectedStatus: TransactionStatus;
  providerReportedStatus?: TransactionStatus;
  expectedAmount: number;
  providerReportedAmount?: number;
  expectedCurrency?: string;
  providerReportedCurrency?: string;
  discrepancyReason: string;
  resolutionNotes?: string;
  flaggedAt: string;
  resolvedAt?: string;
  createdAt: string;
}

export interface ReconciliationReportResponse {
  id: string;
  providerCode?: string;
  windowStart?: string;
  windowEnd?: string;
  status: ReconciliationReportStatus;
  totalInternalRecords: number;
  totalProviderRecords: number;
  matchedCount: number;
  discrepancyCount: number;
  missingInProviderCount: number;
  missingInternallyCount: number;
  amountMismatchCount: number;
  currencyMismatchCount: number;
  statusMismatchCount: number;
  totalInternalAmount: number;
  totalProviderAmount: number;
  totalDiscrepancyAmount: number;
  triggeredBy: string;
  correlationId: string;
  executedAt: string;
  discrepancies?: ReconciliationDiscrepancyResponse[];
}

export interface AnomalyAlertResponse {
  id: string;
  transactionId?: string;
  transactionReferenceCode?: string;
  providerCode?: string;
  alertType: string;
  severity: AnomalySeverity;
  status: AnomalyAlertStatus;
  anomalyScore: number;
  summary: string;
  metadata?: string;
  detectedAt: string;
  resolvedAt?: string;
  createdAt: string;
}

export interface AiFeatureExplanation {
  feature: string;
  observedValue: number;
  baselineMean: number;
  zScore: number;
  contribution: number;
  reason: string;
}

export interface AiEvaluationMetricsSnapshot {
  datasetType: string;
  trainingSamples: number;
  holdoutNormalSamples: number;
  holdoutAnomalySamples: number;
  precision: number;
  recall: number;
  f1Score: number;
  rocAuc: number;
  prAuc: number;
  truePositives: number;
  falsePositives: number;
  trueNegatives: number;
  falseNegatives: number;
  threshold: number;
}

export interface AiServiceStatusResponse {
  enabled: boolean;
  available: boolean;
  baseUrl: string;
  service?: string;
  version?: string;
  modelVersion?: string;
  algorithm?: string;
  advisoryOnly: boolean;
  transactionFeatures?: string[];
  providerFeatures?: string[];
  transactionMetrics?: AiEvaluationMetricsSnapshot;
  providerMetrics?: AiEvaluationMetricsSnapshot;
  limitations?: string[];
  message: string;
}

export interface AiAnomalyAnalysisResult {
  subjectType: string;
  subjectId: string;
  providerCode?: string;
  aiServiceAvailable: boolean;
  anomalous: boolean;
  anomalyScore: number;
  threshold: number;
  severity: AnomalySeverity;
  alertType: string;
  summary: string;
  advisoryOnly: boolean;
  transactionStatusUnchanged: boolean;
  alertCreated: boolean;
  alertId?: string;
  modelVersion?: string;
  explanations: AiFeatureExplanation[];
  extractedFeatures?: Record<string, unknown>;
  analyzedAt: string;
  fallbackReason?: string;
}

export interface TransactionTrendPoint {
  bucket: string;
  total: number;
  success: number;
  failed: number;
  pending: number;
  volume: number;
}

export interface DashboardSummaryResponse {
  totalTransactions: number;
  successfulTransactions: number;
  failedTransactions: number;
  pendingTransactions: number;
  processingTransactions: number;
  reconciliationRequiredTransactions: number;
  openDiscrepancies: number;
  openAlerts: number;
  openDeadLetterCount: number;
  totalVolume: number;
  successRate: number;
  providerHealth: ProviderHealthResponse[];
  transactionTrends: TransactionTrendPoint[];
  recentEvents: TransactionEventResponse[];
  recentAlerts: AnomalyAlertResponse[];
}

export interface UserProfileResponse {
  id: string;
  username: string;
  email: string;
  fullName: string;
  role: UserRole;
  active: boolean;
  lastLoginAt?: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  user: UserProfileResponse;
}

export interface MessagingStatusResponse {
  kafkaEnabled: boolean;
  outboxRelayEnabled: boolean;
  redisEnabled: boolean;
  recoveryLockBackend: string;
  consumerGroup: string;
  topics: string[];
  outboxPendingCount: number;
  outboxPublishedCount: number;
  outboxFailedCount: number;
  processedKafkaEventsCount: number;
}

export interface OutboxRelaySummary {
  executedAt: string;
  polledCount: number;
  publishedCount: number;
  failedCount: number;
  skippedOrderingCount: number;
  remainingPending: number;
}
