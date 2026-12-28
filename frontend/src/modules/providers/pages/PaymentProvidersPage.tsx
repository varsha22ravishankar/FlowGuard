import { Lock, Plus, RefreshCw, RotateCcw, Server, X } from 'lucide-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { providersApi, recoveryApi } from '../../../shared/api/flowguardApi';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type { ProviderHealthResponse, ProviderStatus } from '../../../shared/types/api';
import { formatPercent } from '../../../shared/utils/formatters';
import { useAuth } from '../../auth/AuthContext';

export function PaymentProvidersPage() {
  const { user } = useAuth();
  const isAdmin = user?.role === 'ADMIN';
  const [providers, setProviders] = useState<ProviderHealthResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);
  const [busyCode, setBusyCode] = useState<string | null>(null);

  // Register provider modal
  const [showCreate, setShowCreate] = useState(false);
  const [code, setCode] = useState('UPI_SIM_PRIMARY');
  const [name, setName] = useState('Simulated UPI Primary Rail');
  const [status, setStatus] = useState<ProviderStatus>('ACTIVE');
  const [baseLatencyMs, setBaseLatencyMs] = useState('120');
  const [failureRate, setFailureRate] = useState('0.05');
  const [timeoutRate, setTimeoutRate] = useState('0.02');
  const [maxRetryAttempts, setMaxRetryAttempts] = useState('3');
  const [submitting, setSubmitting] = useState(false);

  const loadProviders = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await providersApi.getAllHealth();
      setProviders(list);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadProviders();
  }, [loadProviders]);

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    setBanner(null);
    try {
      await providersApi.create({
        code: code.trim().toUpperCase(),
        name: name.trim(),
        status,
        baseLatencyMs: Number(baseLatencyMs),
        failureRate: Number(failureRate),
        timeoutRate: Number(timeoutRate),
        maxRetryAttempts: Number(maxRetryAttempts),
      });
      setBanner(`Registered simulated provider ${code.trim().toUpperCase()}.`);
      setShowCreate(false);
      await loadProviders();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  const handleStatusChange = async (providerCode: string, nextStatus: ProviderStatus) => {
    setBusyCode(providerCode);
    setError(null);
    setBanner(null);
    try {
      await providersApi.update(providerCode, { status: nextStatus });
      setBanner(`Updated ${providerCode} status to ${nextStatus}.`);
      await loadProviders();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyCode(null);
    }
  };

  const handleResetBreaker = async (providerCode: string) => {
    setBusyCode(providerCode);
    setError(null);
    setBanner(null);
    try {
      await recoveryApi.resetCircuitBreaker(providerCode);
      setBanner(`Reset circuit breaker for ${providerCode} to CLOSED.`);
      await loadProviders();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyCode(null);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Payment Providers</h1>
          <p className="mt-1 text-sm text-slate-400">
            Configure simulated payment rails, inject controlled failure/outage states, and monitor
            circuit-breaker telemetry.
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={() => void loadProviders()}
            disabled={loading}
            className="fg-btn-secondary"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /> Refresh
          </button>
          <button
            type="button"
            onClick={() => setShowCreate(true)}
            disabled={!isAdmin}
            title={isAdmin ? 'Register a new simulated provider' : 'ADMIN role required to register payment providers'}
            className="fg-btn-primary disabled:opacity-50 disabled:cursor-not-allowed"
          >
            <Plus className="h-4 w-4" /> Register Provider
          </button>
        </div>
      </div>

      {!isAdmin && (
        <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-xs text-amber-200 flex items-center gap-2.5">
          <Lock className="h-4 w-4 shrink-0 text-amber-400" aria-hidden="true" />
          <span>
            Signed in as <span className="font-mono font-semibold">{user?.role ?? 'OPERATOR'}</span>.
            Viewing provider health is permitted, while registering, modifying providers, or resetting
            circuit breakers requires an <span className="font-mono font-semibold">ADMIN</span> account.
          </span>
        </div>
      )}

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadProviders()} />}

      {loading && providers.length === 0 ? (
        <LoadingState label="Loading payment provider health telemetry..." />
      ) : providers.length === 0 ? (
        <EmptyState
          title="No simulated payment providers registered"
          description="Register a simulated UPI/bank provider to begin processing and monitoring transactions."
          action={
            isAdmin ? (
              <button type="button" onClick={() => setShowCreate(true)} className="fg-btn-primary text-xs">
                <Plus className="h-3.5 w-3.5" /> Register First Provider
              </button>
            ) : undefined
          }
        />
      ) : (
        <>
          {/* Telemetry Outcome Comparison Chart */}
          <section className="fg-card p-5">
            <h2 className="text-base font-semibold text-white mb-1">Provider Outcome Telemetry</h2>
            <p className="text-xs text-slate-400 mb-4">
              Live recorded outcomes across simulated payment rails
            </p>
            <div className="h-64 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={providers}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#1e293b" />
                  <XAxis dataKey="code" stroke="#64748b" tick={{ fontSize: 11 }} />
                  <YAxis allowDecimals={false} stroke="#64748b" tick={{ fontSize: 11 }} />
                  <Tooltip
                    contentStyle={{
                      backgroundColor: '#0b1120',
                      borderColor: '#334155',
                      borderRadius: '0.5rem',
                      fontSize: '12px',
                    }}
                  />
                  <Legend wrapperStyle={{ fontSize: '12px' }} />
                  <Bar dataKey="successCount" name="Success" fill="#10b981" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="failureCount" name="Failure" fill="#f43f5e" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="timeoutCount" name="Timeout" fill="#f59e0b" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="pendingCount" name="Pending" fill="#38bdf8" radius={[4, 4, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </section>

          {/* Provider Cards */}
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            {providers.map((p) => (
              <div key={p.code} className="fg-card p-5 space-y-4">
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-center gap-3">
                    <div className="rounded-lg border border-slate-800 bg-navy-950 p-2.5 text-sky-400">
                      <Server className="h-5 w-5" />
                    </div>
                    <div>
                      <h3 className="font-mono text-sm font-semibold text-white">{p.code}</h3>
                      <p className="text-xs text-slate-400">{p.name}</p>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5 justify-end">
                    <StatusBadge value={p.operationalStatus} />
                    <StatusBadge value={p.circuitBreakerState} />
                  </div>
                </div>

                <dl className="grid grid-cols-2 sm:grid-cols-4 gap-3 rounded-lg border border-slate-800 bg-navy-950/70 p-3 text-xs tabular-nums">
                  <div>
                    <dt className="text-slate-400">Total Calls</dt>
                    <dd className="mt-0.5 font-mono font-semibold text-white">{p.totalRequests}</dd>
                  </div>
                  <div>
                    <dt className="text-slate-400">Observed SR</dt>
                    <dd className="mt-0.5 font-mono font-semibold text-emerald-300">
                      {formatPercent(p.observedSuccessRate, true)}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-400">Failure / Timeout</dt>
                    <dd className="mt-0.5 font-mono text-slate-200">
                      {formatPercent(p.configuredFailureRate, true)} /{' '}
                      {formatPercent(p.configuredTimeoutRate, true)}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-400">Base / Avg Latency</dt>
                    <dd className="mt-0.5 font-mono text-slate-200">
                      {p.baseLatencyMs}ms /{' '}
                      {p.averageLatencyMs != null ? `${Math.round(p.averageLatencyMs)}ms` : '—'}
                    </dd>
                  </div>
                </dl>

                <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                  <div className="flex items-center gap-1.5">
                    {(['ACTIVE', 'DEGRADED', 'DISABLED'] as ProviderStatus[]).map((st) => (
                      <button
                        key={st}
                        type="button"
                        disabled={!isAdmin || busyCode === p.code || p.configuredStatus === st}
                        onClick={() => void handleStatusChange(p.code, st)}
                        className={`rounded-md border px-2.5 py-1 text-xs font-medium transition-colors ${
                          p.configuredStatus === st
                            ? 'border-sky-500/40 bg-sky-500/15 text-sky-300'
                            : 'border-slate-700 bg-slate-800/70 text-slate-300 hover:bg-slate-700'
                        } disabled:opacity-60`}
                      >
                        {st}
                      </button>
                    ))}
                  </div>

                  {p.circuitBreakerState !== 'CLOSED' && (
                    <button
                      type="button"
                      disabled={!isAdmin || busyCode === p.code}
                      onClick={() => void handleResetBreaker(p.code)}
                      className="fg-btn-secondary text-xs px-2.5 py-1"
                    >
                      <RotateCcw className="h-3.5 w-3.5" /> Reset Breaker ({p.consecutiveFailures})
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>
        </>
      )}

      {/* Register Provider Modal */}
      {showCreate && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-sm"
          role="dialog"
          aria-modal="true"
        >
          <div className="fg-card w-full max-w-lg p-6">
            <div className="flex items-center justify-between border-b border-slate-800 pb-4">
              <h2 className="text-lg font-semibold text-white">Register Simulated Provider</h2>
              <button
                type="button"
                onClick={() => setShowCreate(false)}
                aria-label="Close modal"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <form onSubmit={handleCreate} className="mt-4 space-y-4">
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Provider Code</label>
                  <input
                    type="text"
                    required
                    value={code}
                    onChange={(e) => setCode(e.target.value.toUpperCase())}
                    placeholder="UPI_SIM_PRIMARY"
                    className="fg-input font-mono"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Initial Status</label>
                  <select
                    value={status}
                    onChange={(e) => setStatus(e.target.value as ProviderStatus)}
                    className="fg-select w-full"
                  >
                    <option value="ACTIVE">ACTIVE</option>
                    <option value="DEGRADED">DEGRADED</option>
                    <option value="DISABLED">DISABLED</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">Display Name</label>
                <input
                  type="text"
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  className="fg-input"
                />
              </div>

              <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Latency (ms)</label>
                  <input
                    type="number"
                    min="0"
                    max="60000"
                    required
                    value={baseLatencyMs}
                    onChange={(e) => setBaseLatencyMs(e.target.value)}
                    className="fg-input"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Failure Rate</label>
                  <input
                    type="number"
                    step="0.01"
                    min="0"
                    max="1"
                    required
                    value={failureRate}
                    onChange={(e) => setFailureRate(e.target.value)}
                    className="fg-input"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Timeout Rate</label>
                  <input
                    type="number"
                    step="0.01"
                    min="0"
                    max="1"
                    required
                    value={timeoutRate}
                    onChange={(e) => setTimeoutRate(e.target.value)}
                    className="fg-input"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Max Retries</label>
                  <input
                    type="number"
                    min="0"
                    max="10"
                    required
                    value={maxRetryAttempts}
                    onChange={(e) => setMaxRetryAttempts(e.target.value)}
                    className="fg-input"
                  />
                </div>
              </div>

              <div className="flex justify-end gap-2.5 pt-2">
                <button type="button" onClick={() => setShowCreate(false)} className="fg-btn-secondary">
                  Cancel
                </button>
                <button type="submit" disabled={submitting} className="fg-btn-primary">
                  {submitting ? 'Saving...' : 'Register Provider'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
