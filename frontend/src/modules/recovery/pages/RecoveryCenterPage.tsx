import { CheckCircle2, Play, RefreshCw, RotateCcw, ShieldAlert } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { recoveryApi } from '../../../shared/api/flowguardApi';
import { useAuth } from '../../auth/AuthContext';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type {
  CircuitBreakerSnapshot,
  DeadLetterResponse,
  DeadLetterStatus,
  EligibleRecoveryOverview,
  SimulationScenario,
} from '../../../shared/types/api';
import { formatAmount, formatDateTime } from '../../../shared/utils/formatters';

export function RecoveryCenterPage() {
  const { user } = useAuth();
  const [eligible, setEligible] = useState<EligibleRecoveryOverview | null>(null);
  const [dlqEntries, setDlqEntries] = useState<DeadLetterResponse[]>([]);
  const [breakers, setBreakers] = useState<CircuitBreakerSnapshot[]>([]);
  const [dlqFilter, setDlqFilter] = useState<DeadLetterStatus | ''>('OPEN');
  const [scenario, setScenario] = useState<SimulationScenario>('AUTO');
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);
  const [resolveNotes, setResolveNotes] = useState<Record<string, string>>({});

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [elig, dlq, cbs] = await Promise.all([
        recoveryApi.getEligible(),
        recoveryApi.listDlq(dlqFilter),
        recoveryApi.getCircuitBreakers(),
      ]);
      setEligible(elig);
      setDlqEntries(dlq);
      setBreakers(cbs);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [dlqFilter]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleRunCycle = async () => {
    setBusyId('CYCLE');
    setError(null);
    setBanner(null);
    try {
      const summary = await recoveryApi.runCycle(scenario === 'AUTO' ? undefined : scenario);
      setBanner(
        `Recovery cycle complete: ${summary.uncertainResolved}/${summary.uncertainChecked} uncertain resolved, ${summary.retriesSucceeded}/${summary.retriesExecuted} retries succeeded, ${summary.retriesDeferred} deferred, ${summary.deadLettered} dead-lettered.`,
      );
      await loadData();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const handleTxRecovery = async (txId: string, mode: 'schedule' | 'recover') => {
    setBusyId(txId);
    setError(null);
    setBanner(null);
    try {
      const res =
        mode === 'schedule'
          ? await recoveryApi.scheduleRetry(txId)
          : await recoveryApi.recoverTransaction(txId, {
              simulationScenario: scenario === 'AUTO' ? undefined : scenario,
              ignoreBackoffWindow: true,
            });
      setBanner(`${res.referenceCode}: ${res.outcome} — ${res.details}`);
      await loadData();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const handleResolveDlq = async (dlqId: string) => {
    const notes = (resolveNotes[dlqId] ?? '').trim();
    if (!notes) {
      setError('Enter resolution notes before resolving a Dead Letter Queue entry.');
      return;
    }
    setBusyId(dlqId);
    setError(null);
    setBanner(null);
    try {
      await recoveryApi.resolveDlq(dlqId, notes, user?.username);
      setBanner(`Dead Letter Queue entry ${dlqId.slice(0, 8)}… resolved.`);
      setResolveNotes((prev) => ({ ...prev, [dlqId]: '' }));
      await loadData();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const handleResetBreaker = async (providerCode: string) => {
    setBusyId(providerCode);
    setError(null);
    setBanner(null);
    try {
      await recoveryApi.resetCircuitBreaker(providerCode);
      setBanner(`Circuit breaker reset to CLOSED for ${providerCode}.`);
      await loadData();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Recovery Center</h1>
          <p className="mt-1 text-sm text-slate-400">
            Verify uncertain transactions safely, run exponential-backoff retries, manage Dead Letter
            Queue entries, and monitor provider circuit breakers.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2.5">
          <select
            aria-label="Recovery simulation scenario"
            value={scenario}
            onChange={(e) => setScenario(e.target.value as SimulationScenario)}
            className="fg-select text-xs"
          >
            <option value="AUTO">Scenario: AUTO</option>
            <option value="SUCCESS">Scenario: SUCCESS</option>
            <option value="FAILURE">Scenario: FAILURE</option>
            <option value="TIMEOUT">Scenario: TIMEOUT</option>
            <option value="PENDING">Scenario: PENDING</option>
          </select>
          <button
            type="button"
            disabled={busyId === 'CYCLE'}
            onClick={() => void handleRunCycle()}
            className="fg-btn-primary"
          >
            <Play className="h-4 w-4" />
            {busyId === 'CYCLE' ? 'Running Cycle...' : 'Run Recovery Cycle'}
          </button>
          <button
            type="button"
            onClick={() => void loadData()}
            disabled={loading}
            className="fg-btn-secondary"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /> Refresh
          </button>
        </div>
      </div>

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadData()} />}

      {loading && !eligible ? (
        <LoadingState label="Loading recovery queues and circuit breakers..." />
      ) : (
        <>
          {/* Uncertain Transactions Requiring Verification First */}
          <section className="fg-card p-5 space-y-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <ShieldAlert className="h-4 w-4 text-amber-400" />
                <h2 className="text-base font-semibold text-white">
                  Uncertain Transactions Requiring Verification (
                  {eligible?.uncertainRequiringVerification.length ?? 0})
                </h2>
              </div>
              <span className="text-xs text-amber-300/90">
                Blind retries are blocked until provider outcome is verified
              </span>
            </div>

            {!eligible || eligible.uncertainRequiringVerification.length === 0 ? (
              <EmptyState
                title="No uncertain transactions"
                description="All pending or timed-out transactions have been verified."
              />
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead className="border-b border-slate-800 text-slate-400 uppercase">
                    <tr>
                      <th className="py-2 pr-4">Reference</th>
                      <th className="py-2 pr-4">Provider</th>
                      <th className="py-2 pr-4">Amount</th>
                      <th className="py-2 pr-4">Status</th>
                      <th className="py-2 text-right">Safe Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/80">
                    {eligible.uncertainRequiringVerification.map((tx) => (
                      <tr key={tx.id}>
                        <td className="py-2.5 pr-4">
                          <Link
                            to={`/transactions/${tx.id}`}
                            className="font-mono font-semibold text-sky-400 hover:underline"
                          >
                            {tx.referenceCode}
                          </Link>
                        </td>
                        <td className="py-2.5 pr-4 font-mono text-slate-300">{tx.providerCode}</td>
                        <td className="py-2.5 pr-4 font-mono text-white">
                          {formatAmount(tx.amount, tx.currency)}
                        </td>
                        <td className="py-2.5 pr-4">
                          <StatusBadge value={tx.status} />
                        </td>
                        <td className="py-2.5 text-right">
                          <button
                            type="button"
                            disabled={busyId === tx.id}
                            onClick={() => void handleTxRecovery(tx.id, 'recover')}
                            className="fg-btn-primary px-3 py-1 text-xs"
                          >
                            <CheckCircle2 className="h-3.5 w-3.5" /> Verify &amp; Recover
                          </button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          {/* Retry-Eligible Failed Transactions */}
          <section className="fg-card p-5 space-y-4">
            <h2 className="text-base font-semibold text-white">
              Retry-Eligible Failed Transactions ({eligible?.retryEligibleFailed.length ?? 0})
            </h2>

            {!eligible || eligible.retryEligibleFailed.length === 0 ? (
              <EmptyState
                title="No retry-eligible failed transactions"
                description="Confirmed failed transactions within retry limits will appear here."
              />
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead className="border-b border-slate-800 text-slate-400 uppercase">
                    <tr>
                      <th className="py-2 pr-4">Reference</th>
                      <th className="py-2 pr-4">Provider</th>
                      <th className="py-2 pr-4">Amount</th>
                      <th className="py-2 pr-4">Retries</th>
                      <th className="py-2 pr-4">Failure Reason</th>
                      <th className="py-2 text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/80">
                    {eligible.retryEligibleFailed.map((tx) => (
                      <tr key={tx.id}>
                        <td className="py-2.5 pr-4">
                          <Link
                            to={`/transactions/${tx.id}`}
                            className="font-mono font-semibold text-sky-400 hover:underline"
                          >
                            {tx.referenceCode}
                          </Link>
                        </td>
                        <td className="py-2.5 pr-4 font-mono text-slate-300">{tx.providerCode}</td>
                        <td className="py-2.5 pr-4 font-mono text-white">
                          {formatAmount(tx.amount, tx.currency)}
                        </td>
                        <td className="py-2.5 pr-4 font-mono text-slate-300">{tx.retryCount}</td>
                        <td className="py-2.5 pr-4 text-rose-300 max-w-xs truncate">
                          {tx.failureReason ?? '—'}
                        </td>
                        <td className="py-2.5 text-right space-x-2">
                          <button
                            type="button"
                            disabled={busyId === tx.id}
                            onClick={() => void handleTxRecovery(tx.id, 'schedule')}
                            className="fg-btn-secondary px-2.5 py-1 text-xs"
                          >
                            Schedule Backoff
                          </button>
                          <button
                            type="button"
                            disabled={busyId === tx.id}
                            onClick={() => void handleTxRecovery(tx.id, 'recover')}
                            className="fg-btn-primary px-2.5 py-1 text-xs"
                          >
                            <RotateCcw className="h-3.5 w-3.5" /> Retry Now
                          </button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          {/* Dead Letter Queue + Circuit Breakers */}
          <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
            <section className="fg-card p-5 xl:col-span-2 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h2 className="text-base font-semibold text-white">
                  Dead Letter Queue ({dlqEntries.length})
                </h2>
                <select
                  aria-label="Filter DLQ status"
                  value={dlqFilter}
                  onChange={(e) => setDlqFilter(e.target.value as DeadLetterStatus | '')}
                  className="fg-select text-xs"
                >
                  <option value="">All Statuses</option>
                  <option value="OPEN">OPEN</option>
                  <option value="RESOLVED">RESOLVED</option>
                  <option value="REQUEUED">REQUEUED</option>
                  <option value="DISCARDED">DISCARDED</option>
                </select>
              </div>

              {dlqEntries.length === 0 ? (
                <EmptyState
                  title="Dead Letter Queue is clear"
                  description="Transactions that exhaust their exponential-backoff retry budget will be routed here."
                />
              ) : (
                <div className="space-y-3">
                  {dlqEntries.map((entry) => (
                    <div
                      key={entry.id}
                      className="rounded-lg border border-slate-800 bg-navy-950/80 p-4 space-y-2.5"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex flex-wrap items-center gap-2">
                          <Link
                            to={`/transactions/${entry.transactionId}`}
                            className="font-mono text-xs font-semibold text-sky-400 hover:underline"
                          >
                            {entry.transactionReferenceCode}
                          </Link>
                          <StatusBadge value={entry.status} />
                          <span className="font-mono text-[11px] text-rose-300">
                            {entry.failureCategory} ({entry.totalAttempts} attempts)
                          </span>
                        </div>
                        <span className="text-[11px] text-slate-400">
                          {formatDateTime(entry.deadLetteredAt)}
                        </span>
                      </div>
                      <p className="text-xs text-slate-300">
                        {entry.lastErrorMessage ?? entry.lastErrorCode ?? 'Retry limit exceeded'}
                      </p>
                      {entry.status === 'OPEN' ? (
                        <div className="flex flex-wrap gap-2 pt-1">
                          <input
                            type="text"
                            placeholder="Operator resolution notes..."
                            value={resolveNotes[entry.id] ?? ''}
                            onChange={(e) =>
                              setResolveNotes((prev) => ({ ...prev, [entry.id]: e.target.value }))
                            }
                            className="fg-input flex-1 text-xs"
                          />
                          <button
                            type="button"
                            disabled={busyId === entry.id}
                            onClick={() => void handleResolveDlq(entry.id)}
                            className="fg-btn-primary text-xs px-3 py-1.5"
                          >
                            Resolve Entry
                          </button>
                        </div>
                      ) : (
                        entry.resolutionNotes && (
                          <p className="text-xs text-emerald-300">
                            Resolution: {entry.resolutionNotes}
                          </p>
                        )
                      )}
                    </div>
                  ))}
                </div>
              )}
            </section>

            <section className="fg-card p-5 space-y-4">
              <h2 className="text-base font-semibold text-white">Circuit Breakers</h2>
              {breakers.length === 0 ? (
                <EmptyState
                  title="No active breaker events"
                  description="Per-provider circuit breaker snapshots appear once dispatches occur."
                />
              ) : (
                <div className="space-y-3">
                  {breakers.map((cb) => (
                    <div
                      key={cb.providerCode}
                      className="rounded-lg border border-slate-800 bg-navy-950/80 p-3.5 space-y-2"
                    >
                      <div className="flex items-center justify-between">
                        <span className="font-mono text-xs font-semibold text-white">
                          {cb.providerCode}
                        </span>
                        <StatusBadge value={cb.state} />
                      </div>
                      <p className="text-xs text-slate-400">
                        Consecutive failures: <span className="font-mono text-slate-200">{cb.consecutiveFailures}</span>
                      </p>
                      {cb.openUntil && (
                        <p className="text-[11px] text-amber-300">
                          Open until: {formatDateTime(cb.openUntil)}
                        </p>
                      )}
                      {cb.state !== 'CLOSED' && (
                        <button
                          type="button"
                          disabled={busyId === cb.providerCode}
                          onClick={() => void handleResetBreaker(cb.providerCode)}
                          className="fg-btn-secondary w-full text-xs py-1.5"
                        >
                          Reset to CLOSED
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </section>
          </div>
        </>
      )}
    </div>
  );
}
