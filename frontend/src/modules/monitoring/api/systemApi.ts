import { apiGet } from '../../../shared/api/httpClient';
import type {
  ActuatorHealthResponse,
  ApiResponse,
  HealthStatusResponse,
  SystemInfoResponse,
} from '../../../shared/types/api';

export function fetchApiHealth(signal?: AbortSignal): Promise<ApiResponse<HealthStatusResponse>> {
  return apiGet<ApiResponse<HealthStatusResponse>>('/api/v1/health', signal);
}

export function fetchSystemInfo(signal?: AbortSignal): Promise<ApiResponse<SystemInfoResponse>> {
  return apiGet<ApiResponse<SystemInfoResponse>>('/api/v1/system/info', signal);
}

export function fetchActuatorHealth(signal?: AbortSignal): Promise<ActuatorHealthResponse> {
  return apiGet<ActuatorHealthResponse>('/actuator/health', signal);
}
