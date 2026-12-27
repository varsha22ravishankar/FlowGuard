import { useCallback, useEffect, useState } from 'react';
import {
  fetchActuatorHealth,
  fetchApiHealth,
  fetchSystemInfo,
} from '../api/systemApi';
import type {
  ActuatorHealthResponse,
  ApiResponse,
  HealthStatusResponse,
  SystemInfoResponse,
} from '../../../shared/types/api';

interface LoadState {
  loading: boolean;
  error: string | null;
  apiHealth: ApiResponse<HealthStatusResponse> | null;
  systemInfo: ApiResponse<SystemInfoResponse> | null;
  actuatorHealth: ActuatorHealthResponse | null;
}

export function FoundationStatusPage() {
  const [state, setState] = useState<LoadState>({
    loading: true,
    error: null,
    apiHealth: null,
    systemInfo: null,
    actuatorHealth: null,
  });

  const loadHealth = useCallback(async (signal?: AbortSignal) => {
    setState((prev) => ({ ...prev, loading: true, error: null }));
    try {
      const [apiHealthResult, systemInfoResult, actuatorHealthResult] = await Promise.allSettled([
        fetchApiHealth(signal),
        fetchSystemInfo(signal),
        fetchActuatorHealth(signal),
      ]);

      if (apiHealthResult.status === 'rejected') {
        throw apiHealthResult.reason;
      }

      setState({
        loading: false,
        error: null,
        apiHealth: apiHealthResult.value,
        systemInfo: systemInfoResult.status === 'fulfilled' ? systemInfoResult.value : null,
        actuatorHealth:
          actuatorHealthResult.status === 'fulfilled' ? actuatorHealthResult.value : null,
      });
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        return;
      }
      const message =
        err instanceof Error ? err.message : 'Unable to reach FlowGuard backend service.';
      setState((prev) => ({ ...prev, loading: false, error: message }));
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void loadHealth(controller.signal);
    return () => controller.abort();
  }, [loadHealth]);

  const isHealthy =
    state.apiHealth?.data.status === 'UP' && state.actuatorHealth?.status === 'UP';

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-slate-800 bg-slate-900/60 p-6">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <h2 className="text-xl font-semibold text-white">Platform Foundation Status</h2>
            <p className="mt-1 text-sm text-slate-400">
              Live connectivity and health verification between the React operations console and the
              Spring Boot modular monolith backend.
            </p>
          </div>
          <button
            type="button"
            onClick={() => void loadHealth()}
            disabled={state.loading}
            className="rounded-lg bg-sky-600 px-4 py-2 text-sm font-medium text-white hover:bg-sky-500 disabled:opacity-50 transition-colors"
          >
            {state.loading ? 'Checking...' : 'Refresh Probes'}
          </button>
        </div>

        {state.error && (
          <div className="mt-4 rounded-lg border border-rose-500/40 bg-rose-500/10 p-4 text-sm text-rose-200">
            <p className="font-medium">Backend unreachable</p>
            <p className="mt-1 text-rose-300/90">{state.error}</p>
            <p className="mt-2 text-xs text-rose-300/75">
              Start the backend via <code className="font-mono">mvn -f backend/pom.xml spring-boot:run</code>{' '}
              and click Refresh Probes.
            </p>
          </div>
        )}

        <div className="mt-6 grid grid-cols-1 md:grid-cols-3 gap-4">
          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-4">
            <p className="text-xs uppercase tracking-wider text-slate-400">Backend API Health</p>
            <div className="mt-2 flex items-center gap-2">
              <span
                className={`h-2.5 w-2.5 rounded-full ${
                  isHealthy ? 'bg-emerald-400' : state.loading ? 'bg-amber-400' : 'bg-rose-400'
                }`}
              />
              <span className="text-lg font-semibold text-white">
                {state.loading ? 'Probing...' : state.apiHealth?.data.status ?? 'OFFLINE'}
              </span>
            </div>
            <p className="mt-2 text-xs text-slate-400 font-mono">/api/v1/health</p>
          </div>

          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-4">
            <p className="text-xs uppercase tracking-wider text-slate-400">Actuator Health</p>
            <p className="mt-2 text-lg font-semibold text-white">
              {state.loading ? 'Probing...' : state.actuatorHealth?.status ?? 'OFFLINE'}
            </p>
            <p className="mt-2 text-xs text-slate-400 font-mono">/actuator/health</p>
          </div>

          <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-4">
            <p className="text-xs uppercase tracking-wider text-slate-400">Active Profile &amp; Uptime</p>
            <p className="mt-2 text-lg font-semibold text-white">
              {state.apiHealth?.data.activeProfiles?.join(', ') || '—'}
            </p>
            <p className="mt-2 text-xs text-slate-400">
              {state.apiHealth ? `Uptime: ${state.apiHealth.data.uptimeSeconds}s` : 'Awaiting response'}
            </p>
          </div>
        </div>
      </section>

      {state.systemInfo && (
        <section className="rounded-xl border border-slate-800 bg-slate-900/60 p-6">
          <h3 className="text-base font-semibold text-white">Runtime Metadata</h3>
          <dl className="mt-4 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4 text-sm">
            <div>
              <dt className="text-xs text-slate-400">Service</dt>
              <dd className="mt-1 font-medium text-slate-100">{state.systemInfo.data.service}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Version</dt>
              <dd className="mt-1 font-mono text-slate-100">{state.systemInfo.data.version}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Current Phase</dt>
              <dd className="mt-1 text-slate-100">{state.systemInfo.data.phase}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Correlation ID</dt>
              <dd className="mt-1 font-mono text-xs text-sky-300">
                {state.systemInfo.correlationId ?? '—'}
              </dd>
            </div>
          </dl>

          <div className="mt-6">
            <p className="text-xs font-medium uppercase tracking-wider text-slate-400">
              Declared Lifecycle States (Read-Only Foundation Contract)
            </p>
            <div className="mt-2 flex flex-wrap gap-2">
              {state.systemInfo.data.supportedStatuses.map((status) => (
                <span
                  key={status}
                  className="rounded-md border border-slate-700 bg-slate-800/80 px-2.5 py-1 font-mono text-xs text-slate-200"
                >
                  {status}
                </span>
              ))}
            </div>
          </div>
        </section>
      )}
    </div>
  );
}
