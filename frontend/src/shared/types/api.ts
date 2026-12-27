export type TransactionStatus =
  | 'CREATED'
  | 'PROCESSING'
  | 'SUCCESS'
  | 'FAILED'
  | 'PENDING'
  | 'RECONCILIATION_REQUIRED';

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
