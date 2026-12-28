import {
  Activity,
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  Clock,
  Radio,
  RefreshCw,
  Scale,
  Send,
  Server,
  XCircle,
} from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Area,
  AreaChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { messagingApi, monitoringApi } from '../../../shared/api/flowguardApi';
import { MetricCard } from '../../../shared/components/MetricCard';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type { DashboardSummaryResponse, MessagingStatusResponse } from '../../../shared/types/api';
import { formatAmount, formatDateTime, formatPercent } from '../../../shared/utils/formatters';

export function OverviewDashboardPage() {
  const [data, setData] = useState<DashboardSummaryResponse | null>(null);
  const [messagingStatus, setMessagingStatus] = useState<MessagingStatusResponse | null>(null);
  const [relaying, setRelaying] = useState(false);
  const [banner, setBanner] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadDashboard = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [summary, msgStatus] = await Promise.all([
        monitoringApi.getDashboard(),
        messagingApi.getStatus(),
      ]);
      setData(summary);
      setMessagingStatus(msgStatus);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, []);

  const handleRelayOutbox = async () => {
    setRelaying(true);
    setError(null);
    setBanner(null);
    try {
      const res = await messagingApi.relayOutbox();
      setBanner(
        `Outbox relay complete: ${res.publishedCount} published, ${res.failedCount} failed, ${res.remainingPending} pending.`,
      );
      await loadDashboard();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setRelaying(false);
    }
  };

  useEffect(() => {
    void loadDashboard();
  }, [loadDashboard]);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Overview Dashboard</h1>
          <p className="mt-1 text-sm text-slate-400">
            Real-time financial transaction reliability, provider health, and reconciliation posture.
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          <Link to="/transactions" className="fg-btn-secondary">
            Manage Transactions
          </Link>
          <button
            type="button"
            onClick={() => void loadDashboard()}
            disabled={loading}
            className="fg-btn-primary"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadDashboard()} />}

      {loading && !data ? (
        <LoadingState label="Loading live dashboard telemetry..." />
      ) : data ? (
        <>
          {/* Primary KPI Row */}
          <section aria-label="Key reliability metrics" className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-4">
            <MetricCard
              label="Total Transactions"
              value={data.totalTransactions}
              subtitle={`Total volume: ${formatAmount(data.totalVolume)}`}
              icon={<Activity className="h-5 w-5" />}
              accent="sky"
            />
            <MetricCard
              label="Successful Transactions"
              value={data.successfulTransactions}
              subtitle={`Success rate: ${formatPercent(data.successRate)}`}
              icon={<CheckCircle2 className="h-5 w-5" />}
              accent="emerald"
            />
            <MetricCard
              label="Failed Transactions"
              value={data.failedTransactions}
              subtitle={`Open DLQ entries: ${data.openDeadLetterCount}`}
              icon={<XCircle className="h-5 w-5" />}
              accent="rose"
            />
            <MetricCard
              label="Pending & Uncertain"
              value={data.pendingTransactions + data.reconciliationRequiredTransactions}
              subtitle={`${data.pendingTransactions} pending · ${data.reconciliationRequiredTransactions} recon required`}
              icon={<Clock className="h-5 w-5" />}
              accent="amber"
            />
            <MetricCard
              label="Open Discrepancies"
              value={data.openDiscrepancies}
              subtitle="Flagged by reconciliation engine"
              icon={<Scale className="h-5 w-5" />}
              accent={data.openDiscrepancies > 0 ? 'amber' : 'emerald'}
            />
            <MetricCard
              label="Open Anomaly Alerts"
              value={data.openAlerts}
              subtitle="Active monitoring signals"
              icon={<AlertTriangle className="h-5 w-5" />}
              accent={data.openAlerts > 0 ? 'rose' : 'emerald'}
            />
          </section>

          {/* Event-Driven Messaging & Outbox Status */}
          {messagingStatus && (
            <section className="fg-card p-5 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex items-center gap-2.5">
                  <Radio className="h-4 w-4 text-sky-400" aria-hidden="true" />
                  <div>
                    <h2 className="text-base font-semibold text-white">
                      Event-Driven Messaging &amp; Transactional Outbox
                    </h2>
                    <p className="text-xs text-slate-400">
                      Kafka broker relay, Redis temporary coordination ({messagingStatus.recoveryLockBackend}), and durable consumer progress
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  disabled={relaying || !messagingStatus.kafkaEnabled}
                  onClick={() => void handleRelayOutbox()}
                  className="fg-btn-secondary text-xs"
                >
                  <Send className="h-3.5 w-3.5" aria-hidden="true" />
                  {relaying ? 'Relaying...' : 'Relay Outbox Now'}
                </button>
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3 text-xs tabular-nums">
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Kafka Messaging</p>
                  <p className="mt-1 font-mono font-semibold text-white">
                    {messagingStatus.kafkaEnabled ? 'ENABLED' : 'DISABLED'}
                  </p>
                </div>
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Redis Coordination</p>
                  <p className="mt-1 font-mono font-semibold text-white">
                    {messagingStatus.redisEnabled ? 'ENABLED' : 'FALLBACK'}
                  </p>
                </div>
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Outbox Pending</p>
                  <p className="mt-1 font-mono text-base font-semibold text-amber-300">
                    {messagingStatus.outboxPendingCount}
                  </p>
                </div>
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Outbox Published</p>
                  <p className="mt-1 font-mono text-base font-semibold text-emerald-400">
                    {messagingStatus.outboxPublishedCount}
                  </p>
                </div>
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Outbox Failed</p>
                  <p className="mt-1 font-mono text-base font-semibold text-rose-400">
                    {messagingStatus.outboxFailedCount}
                  </p>
                </div>
                <div className="rounded-lg border border-slate-800 bg-navy-950/70 p-3">
                  <p className="text-slate-400">Consumed Events</p>
                  <p className="mt-1 font-mono text-base font-semibold text-sky-300">
                    {messagingStatus.processedKafkaEventsCount}
                  </p>
                </div>
              </div>
            </section>
          )}

          {/* Charts + Provider Health */}
          <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
            <section className="fg-card p-5 xl:col-span-2">
              <div className="flex items-center justify-between mb-4">
                <div>
                  <h2 className="text-base font-semibold text-white">Transaction Trends</h2>
                  <p className="text-xs text-slate-400">
                    Hourly UTC volume breakdown by outcome from live PostgreSQL records
                  </p>
                </div>
              </div>

              {data.transactionTrends.length === 0 ? (
                <EmptyState
                  title="No transaction trend data yet"
                  description="Create and process transactions to populate live outcome trends."
                  action={
                    <Link to="/transactions" className="fg-btn-primary text-xs">
                      Create First Transaction
                    </Link>
                  }
                />
              ) : (
                <div className="h-72 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <AreaChart data={data.transactionTrends}>
                      <defs>
                        <linearGradient id="successGrad" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="5%" stopColor="#10b981" stopOpacity={0.35} />
                          <stop offset="95%" stopColor="#10b981" stopOpacity={0} />
                        </linearGradient>
                        <linearGradient id="failedGrad" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="5%" stopColor="#f43f5e" stopOpacity={0.35} />
                          <stop offset="95%" stopColor="#f43f5e" stopOpacity={0} />
                        </linearGradient>
                        <linearGradient id="pendingGrad" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="5%" stopColor="#f59e0b" stopOpacity={0.3} />
                          <stop offset="95%" stopColor="#f59e0b" stopOpacity={0} />
                        </linearGradient>
                      </defs>
                      <CartesianGrid strokeDasharray="3 3" stroke="#1e293b" />
                      <XAxis dataKey="bucket" stroke="#64748b" tick={{ fontSize: 11 }} />
                      <YAxis allowDecimals={false} stroke="#64748b" tick={{ fontSize: 11 }} />
                      <Tooltip
                        contentStyle={{
                          backgroundColor: '#0b1120',
                          borderColor: '#334155',
                          borderRadius: '0.5rem',
                          fontSize: '12px',
                        }}
                      />
                      <Area
                        type="monotone"
                        dataKey="success"
                        name="Success"
                        stroke="#10b981"
                        fill="url(#successGrad)"
                        strokeWidth={2}
                      />
                      <Area
                        type="monotone"
                        dataKey="failed"
                        name="Failed"
                        stroke="#f43f5e"
                        fill="url(#failedGrad)"
                        strokeWidth={2}
                      />
                      <Area
                        type="monotone"
                        dataKey="pending"
                        name="Pending / Recon"
                        stroke="#f59e0b"
                        fill="url(#pendingGrad)"
                        strokeWidth={2}
                      />
                    </AreaChart>
                  </ResponsiveContainer>
                </div>
              )}
            </section>

            {/* Provider Health */}
            <section className="fg-card p-5 flex flex-col">
              <div className="flex items-center justify-between mb-4">
                <div className="flex items-center gap-2">
                  <Server className="h-4 w-4 text-sky-400" aria-hidden="true" />
                  <h2 className="text-base font-semibold text-white">Provider Health</h2>
                </div>
                <Link
                  to="/providers"
                  className="inline-flex items-center gap-1 text-xs font-medium text-sky-400 hover:text-sky-300"
                >
                  Configure <ArrowRight className="h-3.5 w-3.5" />
                </Link>
              </div>

              {data.providerHealth.length === 0 ? (
                <EmptyState
                  title="No providers registered"
                  description="Register a simulated payment provider to process transactions."
                  action={
                    <Link to="/providers" className="fg-btn-primary text-xs">
                      Register Provider
                    </Link>
                  }
                />
              ) : (
                <div className="space-y-3 overflow-y-auto max-h-72 pr-1">
                  {data.providerHealth.map((p) => (
                    <div
                      key={p.code}
                      className="rounded-lg border border-slate-800 bg-navy-950/80 p-3.5"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-mono text-xs font-semibold text-slate-100">
                          {p.code}
                        </span>
                        <div className="flex items-center gap-1.5">
                          <StatusBadge value={p.operationalStatus} />
                          <StatusBadge value={p.circuitBreakerState} />
                        </div>
                      </div>
                      <p className="mt-1 text-xs text-slate-400 truncate">{p.name}</p>
                      <div className="mt-2.5 flex items-center justify-between text-[11px] text-slate-400 tabular-nums">
                        <span>Calls: {p.totalRequests}</span>
                        <span>Success: {formatPercent(p.observedSuccessRate, true)}</span>
                        <span>
                          Avg: {p.averageLatencyMs != null ? `${Math.round(p.averageLatencyMs)}ms` : '—'}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </section>
          </div>

          {/* Recent Events + Recent Alerts */}
          <div className="grid grid-cols-1 xl:grid-cols-2 gap-6">
            <section className="fg-card p-5">
              <div className="flex items-center justify-between mb-4">
                <h2 className="text-base font-semibold text-white">Recent Transaction Events</h2>
                <Link
                  to="/transactions"
                  className="text-xs font-medium text-sky-400 hover:text-sky-300"
                >
                  View all
                </Link>
              </div>

              {data.recentEvents.length === 0 ? (
                <EmptyState
                  title="No lifecycle events recorded"
                  description="Events will stream here as transactions move through creation, dispatch, recovery, and reconciliation."
                />
              ) : (
                <div className="divide-y divide-slate-800/80">
                  {data.recentEvents.slice(0, 8).map((ev) => (
                    <div key={ev.id} className="py-3 flex items-start justify-between gap-3">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-[11px] text-slate-500">
                            #{ev.sequenceNumber}
                          </span>
                          <StatusBadge value={ev.eventType} />
                          {ev.toStatus && <StatusBadge value={ev.toStatus} />}
                        </div>
                        <p className="mt-1 text-xs text-slate-300 truncate">
                          {ev.details ?? 'Lifecycle event recorded'}
                        </p>
                        <div className="mt-1 flex items-center gap-3 text-[11px] text-slate-500">
                          <Link
                            to={`/transactions/${ev.transactionId}`}
                            className="font-mono text-sky-400 hover:underline"
                          >
                            {ev.transactionId.slice(0, 8)}…
                          </Link>
                          <span>{ev.actor}</span>
                        </div>
                      </div>
                      <span className="shrink-0 text-[11px] text-slate-400 tabular-nums">
                        {formatDateTime(ev.occurredAt)}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </section>

            <section className="fg-card p-5">
              <div className="flex items-center justify-between mb-4">
                <h2 className="text-base font-semibold text-white">Recent Alerts &amp; Anomalies</h2>
                <Link to="/alerts" className="text-xs font-medium text-sky-400 hover:text-sky-300">
                  Open Alerts
                </Link>
              </div>

              {data.recentAlerts.length === 0 ? (
                <EmptyState
                  title="No anomaly alerts"
                  description="All monitored transactions and providers are operating within expected thresholds."
                />
              ) : (
                <div className="divide-y divide-slate-800/80">
                  {data.recentAlerts.slice(0, 8).map((alert) => (
                    <div key={alert.id} className="py-3 flex items-start justify-between gap-3">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <StatusBadge value={alert.severity} />
                          <StatusBadge value={alert.status} />
                          <span className="font-mono text-xs text-slate-200">{alert.alertType}</span>
                        </div>
                        <p className="mt-1 text-xs text-slate-300">{alert.summary}</p>
                        <p className="mt-1 text-[11px] text-slate-500">
                          Score: {alert.anomalyScore.toFixed(4)}
                          {alert.providerCode ? ` · Provider: ${alert.providerCode}` : ''}
                        </p>
                      </div>
                      <span className="shrink-0 text-[11px] text-slate-400 tabular-nums">
                        {formatDateTime(alert.detectedAt)}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </section>
          </div>
        </>
      ) : null}
    </div>
  );
}
