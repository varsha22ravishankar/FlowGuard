import { env } from '../config/env';
import type { ApiError } from '../types/api';

export class HttpClientError extends Error {
  readonly status: number;
  readonly errorCode: string;
  readonly correlationId?: string;

  constructor(message: string, status: number, errorCode = 'HTTP_ERROR', correlationId?: string) {
    super(message);
    this.name = 'HttpClientError';
    this.status = status;
    this.errorCode = errorCode;
    this.correlationId = correlationId;
  }
}

function generateCorrelationId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `ui-${crypto.randomUUID().slice(0, 12)}`;
  }
  return `ui-${Date.now()}`;
}

export async function apiGet<T>(path: string, signal?: AbortSignal): Promise<T> {
  const url = `${env.apiBaseUrl}${path}`;
  const correlationId = generateCorrelationId();

  const response = await fetch(url, {
    method: 'GET',
    headers: {
      Accept: 'application/json',
      'X-Correlation-Id': correlationId,
    },
    signal,
  });

  if (!response.ok) {
    let apiError: ApiError | undefined;
    try {
      apiError = (await response.json()) as ApiError;
    } catch {
      // Non-JSON error body
    }
    throw new HttpClientError(
      apiError?.message ?? `Request failed with status ${response.status}`,
      response.status,
      apiError?.errorCode ?? 'HTTP_ERROR',
      apiError?.correlationId ?? response.headers.get('X-Correlation-Id') ?? correlationId,
    );
  }

  return (await response.json()) as T;
}
