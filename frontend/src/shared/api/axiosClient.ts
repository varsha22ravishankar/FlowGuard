import axios, { AxiosError, type AxiosResponse } from 'axios';
import { env } from '../config/env';
import type { ApiError, ApiFieldError, ApiResponse } from '../types/api';

const TOKEN_STORAGE_KEY = 'flowguard_access_token';
export const UNAUTHORIZED_EVENT = 'flowguard:unauthorized';

export class ApiClientError extends Error {
  readonly status: number;
  readonly errorCode: string;
  readonly correlationId?: string;
  readonly fieldErrors?: ApiFieldError[];

  constructor(
    message: string,
    status: number,
    errorCode = 'HTTP_ERROR',
    correlationId?: string,
    fieldErrors?: ApiFieldError[],
  ) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.errorCode = errorCode;
    this.correlationId = correlationId;
    this.fieldErrors = fieldErrors;
  }
}

export function getStoredToken(): string | null {
  try {
    return localStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function setStoredToken(token: string | null): void {
  try {
    if (token) {
      localStorage.setItem(TOKEN_STORAGE_KEY, token);
    } else {
      localStorage.removeItem(TOKEN_STORAGE_KEY);
    }
  } catch {
    // Storage unavailable
  }
}

function generateCorrelationId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `ui-${crypto.randomUUID().slice(0, 12)}`;
  }
  return `ui-${Date.now()}`;
}

export const axiosClient = axios.create({
  baseURL: env.apiBaseUrl,
  timeout: 15000,
  headers: {
    Accept: 'application/json',
    'Content-Type': 'application/json',
  },
});

axiosClient.interceptors.request.use((config) => {
  config.headers = config.headers ?? {};
  if (!config.headers['X-Correlation-Id']) {
    config.headers['X-Correlation-Id'] = generateCorrelationId();
  }
  const requestUrl = config.url ?? '';
  const isLoginRequest = requestUrl.includes('/api/v1/auth/login');
  const token = getStoredToken();
  if (token && !isLoginRequest && !config.headers.Authorization) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

axiosClient.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiError>) => {
    if (error.response) {
      const requestUrl = error.config?.url ?? '';
      const isAuthCredentialEndpoint =
        requestUrl.includes('/api/v1/auth/login') || requestUrl.includes('/api/v1/auth/register');

      if (error.response.status === 401 && !isAuthCredentialEndpoint) {
        setStoredToken(null);
        if (typeof window !== 'undefined') {
          window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
        }
      }

      const apiErr = error.response.data;
      const correlationId =
        apiErr?.correlationId ??
        (error.response.headers?.['x-correlation-id'] as string | undefined);
      const message =
        apiErr?.message ?? `Request failed with status ${error.response.status}`;
      return Promise.reject(
        new ApiClientError(
          message,
          error.response.status,
          apiErr?.errorCode ?? 'HTTP_ERROR',
          correlationId,
          apiErr?.fieldErrors,
        ),
      );
    }
    return Promise.reject(
      new ApiClientError(
        error.message || 'Unable to connect to FlowGuard backend API',
        0,
        'NETWORK_ERROR',
      ),
    );
  },
);

export async function unwrapApi<T>(promise: Promise<AxiosResponse<ApiResponse<T>>>): Promise<T> {
  const response = await promise;
  return response.data.data;
}

export function extractErrorMessage(err: unknown): string {
  if (err instanceof ApiClientError) {
    if (err.fieldErrors && err.fieldErrors.length > 0) {
      return `${err.message}: ${err.fieldErrors.map((f) => `${f.field} (${f.message})`).join(', ')}`;
    }
    return err.message;
  }
  if (err instanceof Error) {
    return err.message;
  }
  return 'An unexpected error occurred';
}
