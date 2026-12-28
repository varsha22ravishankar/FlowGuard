import {
  ArrowLeft,
  Brain,
  CheckCircle,
  Play,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
} from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { alertsApi, recoveryApi, transactionsApi } from '../../../shared/api/flowguardApi';
import { useAuth } from '../../auth/AuthContext';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type {
  AiAnomalyAnalysisResult,
  OutboxEventResponse,
  SimulationScenario,
  TransactionHistoryResponse,
  TransactionStatus,
} from '../../../shared/types/api';
import { formatAmount, formatDateTime } from '../../../shared/utils/formatters';

type TabKey = 'events' | 'provider' | 'retries' | 'audit' | 'outbox';

const SCENARIOS: SimulationScenario[] = [
  'AUTO',
  'SUCCESS',
  'FAILURE',
  'PENDING',
  'TIMEOUT',
  'TIMEOUT_THEN_SUCCESS',
  'TIMEOUT_THEN_FAILURE',
];

export function TransactionDetailsPage() {
  const { user } = useAuth();
  const { id } = useParams<{ id: string }>();
  const [history, setHistory] = useState<TransactionHistoryResponse | null>(null);
  const [outbox, setOutbox] = useState<OutboxEventResponse[]>([]);
  const [activeTab, setActiveTab] = useState<TabKey>('events');
  const [loading, setLoading] = useState(true);
  const [actionBusy, setActionBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);
  const [scenario, setScenario] = useState<SimulationScenario>('SUCCESS');
  const [aiResult, setAiResult] = useState<AiAnomalyAnalysisResult | null>(null);

  const loadDetails = useCallback(async () => {
    if (!id) return;
    setLoading(true);
    setError(null);
    try {
      const [hist, outboxRows] = await Promise.all([
        transactionsApi.getHistory(id),
        transactionsApi.getOutboxEvents(id),
      ]);
      setHistory(hist);
      setOutbox(outboxRows);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    void loadDetails();
  }, [loadDetails]);

  const runAction = async (label: string, fn: () => Promise<void>) => {
    setActionBusy(true);
    setError(null);
    setBanner(null);
    try {
      await fn();
      setBanner(label);
      await loadDetails();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setActionBusy(false);
    }
  };

  if (loading && !history) {
    return <LoadingState label="Loading transaction history and telemetry..." />;
  }

  if (!history) {
    return (
      <div className="space-y-4">
        <Link to="/transactions" className="fg-btn-secondary w-fit">
          <ArrowLeft className="h-4 w-4" /> Back to Transactions
        </Link>
        {error && <ErrorBanner message={error} onRetry={() => void loadDetails()} />}
      </div>
    );
  }

  const tx = history.transaction;
  const isUncertain = tx.status === 'PENDING' || tx.status === 'RECONCILIATION_REQUIRED';
  const canProcess = tx.status === 'CREATED' || tx.status === 'FAILED';

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="space-y-1">
          <Link
            to="/transactions"
            className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-400 hover:text-sky-300"
          >
            <ArrowLeft className="h-3.5 w-3.5" /> Back to Transactions
          </Link>
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="text-xl font-semibold font-mono text-white">{tx.referenceCode}</h1>
            <StatusBadge value={tx.status} size="md" />
          </div>
          <p className="text-xs font-mono text-slate-500">ID: {tx.id}</p>
        </div>

        <button
          type="button"
          onClick={() => void loadDetails()}
          disabled={loading}
          className="fg-btn-secondary"
        >
          <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
          Refresh
        </button>
      </div>

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadDetails()} />}

      {/* Summary & Action Bar */}
      <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
        <section className="fg-card p-5 xl:col-span-2">
          <h2 className="text-sm font-semibold uppercase tracking-wider text-slate-400 mb-4">
            Transaction Details
          </h2>
          <dl className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4 text-sm">
            <div>
              <dt className="text-xs text-slate-400">Amount</dt>
              <dd className="mt-1 font-mono text-base font-semibold text-white tabular-nums">
                {formatAmount(tx.amount, tx.currency)}
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Provider</dt>
              <dd className="mt-1 font-mono text-xs text-slate-200">
                {tx.providerCode} ({tx.providerName})
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Retry Count</dt>
              <dd className="mt-1 font-mono text-slate-100">{tx.retryCount}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Payer</dt>
              <dd className="mt-1 font-mono text-xs text-slate-200">{tx.payerIdentifier}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Payee</dt>
              <dd className="mt-1 font-mono text-xs text-slate-200">{tx.payeeIdentifier}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Provider Reference</dt>
              <dd className="mt-1 font-mono text-xs text-sky-300">
                {tx.providerTransactionRef ?? '—'}
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Correlation ID</dt>
              <dd className="mt-1 font-mono text-xs text-slate-300 break-all">{tx.correlationId}</dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Idempotency Key</dt>
              <dd className="mt-1 font-mono text-xs text-slate-300 break-all">
                {tx.idempotencyKey ?? '—'}
              </dd>
            </div>
            <div>
              <dt className="text-xs text-slate-400">Created / Completed</dt>
              <dd className="mt-1 text-xs text-slate-300">
                {formatDateTime(tx.createdAt)}
                {tx.completedAt ? ` · ${formatDateTime(tx.completedAt)}` : ''}
              </dd>
            </div>
          </dl>

          {tx.failureReason && (
            <div className="mt-4 rounded-lg border border-rose-500/30 bg-rose-500/10 p-3 text-xs text-rose-200">
              <span className="font-semibold">Failure Reason: </span>
              {tx.failureReason}
            </div>
          )}

          {tx.metadata && Object.keys(tx.metadata).length > 0 && (
            <div className="mt-4">
              <p className="text-xs font-medium text-slate-400 mb-1.5">Metadata</p>
              <pre className="rounded-lg border border-slate-800 bg-navy-950 p-3 font-mono text-xs text-slate-300 overflow-x-auto">
                {JSON.stringify(tx.metadata, null, 2)}
              </pre>
            </div>
          )}
        </section>

        {/* Lifecycle & Provider Controls */}
        <section className="fg-card p-5 space-y-4">
          <h2 className="text-sm font-semibold uppercase tracking-wider text-slate-400">
            Lifecycle &amp; Recovery Controls
          </h2>

          {canProcess && (
            <div className="space-y-2.5 rounded-lg border border-slate-800 bg-navy-950/70 p-3.5">
              <label className="block text-xs font-medium text-slate-300">
                Simulated Provider Dispatch Scenario
              </label>
              <select
                value={scenario}
                onChange={(e) => setScenario(e.target.value as SimulationScenario)}
                className="fg-select w-full"
              >
                {SCENARIOS.map((sc) => (
                  <option key={sc} value={sc}>
                    {sc}
                  </option>
                ))}
              </select>
              <button
                type="button"
                disabled={actionBusy}
                onClick={() =>
                  void runAction(`Dispatched transaction with scenario ${scenario}.`, async () => {
                    await transactionsApi.process(tx.id, scenario);
                  })
                }
                className="fg-btn-primary w-full"
              >
                <Play className="h-4 w-4" />
                {tx.status === 'FAILED' ? 'Retry via Provider' : 'Process via Provider'}
              </button>
            </div>
          )}

          {isUncertain && (
            <div className="space-y-2.5 rounded-lg border border-amber-500/30 bg-amber-500/10 p-3.5">
              <div className="flex items-start gap-2 text-xs text-amber-200">
                <ShieldAlert className="h-4 w-4 shrink-0 mt-0.5" />
                <span>
                  Outcome is uncertain ({tx.status}). Blind retries are blocked—verify authoritative
                  provider status first.
                </span>
              </div>
              <button
                type="button"
                disabled={actionBusy}
                onClick={() =>
                  void runAction('Verified transaction outcome with provider.', async () => {
                    await transactionsApi.verify(tx.id);
                  })
                }
                className="fg-btn-primary w-full"
              >
                <CheckCircle className="h-4 w-4" /> Verify Provider Status
              </button>
            </div>
          )}

          {(tx.status === 'FAILED' || isUncertain) && (
            <button
              type="button"
              disabled={actionBusy}
              onClick={() =>
                void runAction('Executed controlled recovery check.', async () => {
                  await recoveryApi.recoverTransaction(tx.id, {
                    simulationScenario: scenario,
                    ignoreBackoffWindow: true,
                  });
                })
              }
              className="fg-btn-secondary w-full"
            >
              <RotateCcw className="h-4 w-4" /> Run Controlled Recovery
            </button>
          )}

          {tx.allowedNextStatuses.length > 0 && (
            <div className="pt-2 border-t border-slate-800">
              <p className="text-xs font-medium text-slate-400 mb-2">Manual Valid State Transitions</p>
              <div className="flex flex-wrap gap-2">
                {tx.allowedNextStatuses.map((target: TransactionStatus) => (
                  <button
                    key={target}
                    type="button"
                    disabled={actionBusy}
                    onClick={() =>
                      void runAction(`Transitioned status to ${target}.`, async () => {
                        await transactionsApi.transitionStatus(tx.id, {
                          targetStatus: target,
                          actor: user?.username,
                        });
                      })
                    }
                    className="fg-btn-secondary text-xs px-2.5 py-1.5"
                  >
                    → {target}
                  </button>
                ))}
              </div>
            </div>
          )}

          {/* Advisory AI Anomaly Analysis */}
          <div className="pt-3 border-t border-slate-800 space-y-2.5">
            <div className="flex items-center justify-between">
              <p className="text-xs font-medium text-sky-300 flex items-center gap-1.5">
                <Brain className="h-3.5 w-3.5" /> AI Anomaly Analysis
              </p>
              <span className="text-[10px] text-slate-400">Advisory only</span>
            </div>
            <button
              type="button"
              disabled={actionBusy}
              onClick={() =>
                void runAction('Completed advisory AI anomaly check (transaction status unchanged).', async () => {
                  const res = await alertsApi.analyzeTransaction(tx.id);
                  setAiResult(res);
                })
              }
              className="fg-btn-secondary w-full border-sky-500/30 text-sky-200 hover:border-sky-400/60"
            >
              <Brain className="h-4 w-4 text-sky-400" /> Run AI Anomaly Analysis
            </button>
            {aiResult && (
              <div className="rounded-lg border border-slate-800 bg-navy-950/80 p-3 space-y-2 text-xs">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-1.5">
                    <StatusBadge value={aiResult.severity} />
                    <span className="font-mono text-[11px] text-white">{aiResult.alertType}</span>
                  </div>
                  <span className="font-mono text-sky-300">
                    score={aiResult.anomalyScore.toFixed(4)}
                  </span>
                </div>
                <p className="text-[11px] text-slate-300">{aiResult.summary}</p>
                {aiResult.explanations.slice(0, 3).map((exp) => (
                  <div
                    key={exp.feature}
                    className="rounded border border-slate-800/80 bg-navy-900/70 px-2 py-1.5 text-[11px]"
                  >
                    <div className="flex justify-between font-mono text-sky-300">
                      <span>{exp.feature}</span>
                      <span>
                        z={exp.zScore >= 0 ? `+${exp.zScore}` : exp.zScore} ·{' '}
                        {(exp.contribution * 100).toFixed(0)}%
                      </span>
                    </div>
                    <p className="text-slate-400">{exp.reason}</p>
                  </div>
                ))}
              </div>
            )}
          </div>
        </section>
      </div>

      {/* Detailed Tabs */}
      <section className="fg-card overflow-hidden">
        <div
          role="tablist"
          aria-label="Transaction telemetry sections"
          className="flex flex-wrap border-b border-slate-800 bg-navy-950/70 px-3"
        >
          {(
            [
              ['events', `Events (${history.events.length})`],
              ['provider', `Provider Calls (${history.providerResponses.length})`],
              ['retries', `Retries (${history.retryAttempts.length})`],
              ['audit', `Audit Logs (${history.auditLogs.length})`],
              ['outbox', `Outbox (${outbox.length})`],
            ] as Array<[TabKey, string]>
          ).map(([key, label]) => (
            <button
              key={key}
              type="button"
              role="tab"
              aria-selected={activeTab === key}
              onClick={() => setActiveTab(key)}
              className={`px-4 py-3 text-xs font-medium border-b-2 transition-colors ${
                activeTab === key
                  ? 'border-sky-400 text-sky-300'
                  : 'border-transparent text-slate-400 hover:text-slate-200'
              }`}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="p-5">
          {activeTab === 'events' && (
            history.events.length === 0 ? (
              <EmptyState title="No events" description="No lifecycle events recorded yet." />
            ) : (
              <ol className="space-y-3">
                {history.events.map((ev) => (
                  <li
                    key={ev.id}
                    className="rounded-lg border border-slate-800 bg-navy-950/70 p-3.5 flex flex-wrap items-start justify-between gap-3"
                  >
                    <div className="space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-xs text-slate-500">#{ev.sequenceNumber}</span>
                        <StatusBadge value={ev.eventType} />
                        {ev.fromStatus && (
                          <span className="text-xs text-slate-400 font-mono">
                            {ev.fromStatus} → {ev.toStatus}
                          </span>
                        )}
                      </div>
                      <p className="text-xs text-slate-200">{ev.details}</p>
                      <p className="text-[11px] text-slate-500 font-mono">
                        actor={ev.actor} · cid={ev.correlationId}
                      </p>
                    </div>
                    <span className="text-xs text-slate-400 tabular-nums">
                      {formatDateTime(ev.occurredAt)}
                    </span>
                  </li>
                ))}
              </ol>
            )
          )}

          {activeTab === 'provider' && (
            history.providerResponses.length === 0 ? (
              <EmptyState
                title="No provider calls yet"
                description="Process this transaction through its simulated payment provider to record request/response payloads."
              />
            ) : (
              <div className="space-y-4">
                {history.providerResponses.map((pr) => (
                  <div
                    key={pr.id}
                    className="rounded-lg border border-slate-800 bg-navy-950/70 p-4 space-y-2.5"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex flex-wrap items-center gap-2">
                        <StatusBadge value={pr.operationType} />
                        <StatusBadge value={pr.outcome} />
                        <span className="font-mono text-xs text-slate-300">
                          HTTP {pr.httpStatusCode ?? '—'} · {pr.responseCode ?? '—'} · {pr.latencyMs}ms
                        </span>
                      </div>
                      <span className="text-xs text-slate-400">{formatDateTime(pr.receivedAt)}</span>
                    </div>
                    {pr.responseMessage && (
                      <p className="text-xs text-slate-300">{pr.responseMessage}</p>
                    )}
                    <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 text-[11px] font-mono">
                      <div>
                        <p className="text-slate-400 mb-1">Outbound Request</p>
                        <pre className="rounded border border-slate-800 bg-navy-900 p-2.5 text-slate-300 overflow-x-auto">
                          {pr.requestPayload ?? '—'}
                        </pre>
                      </div>
                      <div>
                        <p className="text-slate-400 mb-1">Inbound Response</p>
                        <pre className="rounded border border-slate-800 bg-navy-900 p-2.5 text-slate-300 overflow-x-auto">
                          {pr.rawPayload ?? '—'}
                        </pre>
                      </div>
                    </div>
                  </div>
                ))}
              </div>
            )
          )}

          {activeTab === 'retries' && (
            history.retryAttempts.length === 0 ? (
              <EmptyState
                title="No retry attempts"
                description="Controlled exponential-backoff retry records appear here when recovery runs."
              />
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead className="border-b border-slate-800 text-slate-400 uppercase">
                    <tr>
                      <th className="py-2 pr-4">Attempt</th>
                      <th className="py-2 pr-4">Status</th>
                      <th className="py-2 pr-4">Backoff</th>
                      <th className="py-2 pr-4">Scheduled</th>
                      <th className="py-2 pr-4">Executed</th>
                      <th className="py-2">Error</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/80">
                    {history.retryAttempts.map((r) => (
                      <tr key={r.id}>
                        <td className="py-2.5 pr-4 font-mono text-white">#{r.attemptNumber}</td>
                        <td className="py-2.5 pr-4">
                          <StatusBadge value={r.status} />
                        </td>
                        <td className="py-2.5 pr-4 font-mono text-slate-300">{r.backoffDelayMs}ms</td>
                        <td className="py-2.5 pr-4 text-slate-400">{formatDateTime(r.scheduledAt)}</td>
                        <td className="py-2.5 pr-4 text-slate-400">{formatDateTime(r.executedAt)}</td>
                        <td className="py-2.5 text-rose-300">{r.errorMessage ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )
          )}

          {activeTab === 'audit' && (
            history.auditLogs.length === 0 ? (
              <EmptyState title="No audit logs" description="Append-only audit entries appear here." />
            ) : (
              <div className="space-y-2.5">
                {history.auditLogs.map((log) => (
                  <div
                    key={log.id}
                    className="rounded-lg border border-slate-800 bg-navy-950/70 p-3 flex flex-wrap items-start justify-between gap-2 text-xs"
                  >
                    <div>
                      <p className="font-mono font-semibold text-sky-300">{log.action}</p>
                      <p className="text-slate-400 mt-0.5">
                        Actor: <span className="text-slate-200">{log.actorIdentifier}</span> · cid:{' '}
                        <span className="font-mono">{log.correlationId}</span>
                      </p>
                      {log.details && (
                        <p className="mt-1 font-mono text-[11px] text-slate-400 break-all">
                          {log.details}
                        </p>
                      )}
                    </div>
                    <span className="text-slate-400">{formatDateTime(log.occurredAt)}</span>
                  </div>
                ))}
              </div>
            )
          )}

          {activeTab === 'outbox' && (
            outbox.length === 0 ? (
              <EmptyState title="No outbox entries" description="Outbox records appear atomically with events." />
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead className="border-b border-slate-800 text-slate-400 uppercase">
                    <tr>
                      <th className="py-2 pr-4">Seq</th>
                      <th className="py-2 pr-4">Event Type</th>
                      <th className="py-2 pr-4">Topic</th>
                      <th className="py-2 pr-4">Status</th>
                      <th className="py-2">Partition Key</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/80 font-mono">
                    {outbox.map((oe) => (
                      <tr key={oe.id}>
                        <td className="py-2.5 pr-4 text-slate-400">#{oe.sequenceNumber}</td>
                        <td className="py-2.5 pr-4 text-slate-200">{oe.eventType}</td>
                        <td className="py-2.5 pr-4 text-sky-300">{oe.topic}</td>
                        <td className="py-2.5 pr-4">
                          <StatusBadge value={oe.status} />
                        </td>
                        <td className="py-2.5 text-slate-400">{oe.partitionKey}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )
          )}
        </div>
      </section>
    </div>
  );
}
