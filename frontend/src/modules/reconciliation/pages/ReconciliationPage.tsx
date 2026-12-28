import { Play, RefreshCw, Scale } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { providersApi, reconciliationApi } from '../../../shared/api/flowguardApi';
import { useAuth } from '../../auth/AuthContext';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type {
  DiscrepancyType,
  PaymentProviderResponse,
  ReconciliationDiscrepancyResponse,
  ReconciliationReportResponse,
  ReconciliationStatus,
} from '../../../shared/types/api';
import { formatAmount, formatDateTime } from '../../../shared/utils/formatters';

export function ReconciliationPage() {
  const { user } = useAuth();
  const [reports, setReports] = useState<ReconciliationReportResponse[]>([]);
  const [selectedReport, setSelectedReport] = useState<ReconciliationReportResponse | null>(null);
  const [discrepancies, setDiscrepancies] = useState<ReconciliationDiscrepancyResponse[]>([]);
  const [providers, setProviders] = useState<PaymentProviderResponse[]>([]);
  const [runProvider, setRunProvider] = useState('');
  const [statusFilter, setStatusFilter] = useState<ReconciliationStatus | ''>('OPEN');
  const [typeFilter, setTypeFilter] = useState<DiscrepancyType | ''>('');
  const [loading, setLoading] = useState(true);
  const [running, setRunning] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);
  const [resolutionNotes, setResolutionNotes] = useState<Record<string, string>>({});

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [reportList, discrepancyList, providerList] = await Promise.all([
        reconciliationApi.listReports(),
        reconciliationApi.listDiscrepancies({
          status: statusFilter,
          discrepancyType: typeFilter,
        }),
        providersApi.list(),
      ]);
      setReports(reportList);
      setDiscrepancies(discrepancyList);
      setProviders(providerList);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [statusFilter, typeFilter]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleRun = async () => {
    setRunning(true);
    setError(null);
    setBanner(null);
    try {
      const report = await reconciliationApi.run({
        providerCode: runProvider || undefined,
        actor: user?.username,
      });
      setSelectedReport(report);
      setBanner(
        `Reconciliation completed (${report.status}): ${report.matchedCount} matched, ${report.discrepancyCount} discrepancies found.`,
      );
      await loadData();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setRunning(false);
    }
  };

  const handleInspectReport = async (reportId: string) => {
    setError(null);
    try {
      const detail = await reconciliationApi.getReport(reportId);
      setSelectedReport(detail);
    } catch (err) {
      setError(extractErrorMessage(err));
    }
  };

  const handleResolve = async (
    discrepancyId: string,
    resolutionStatus: 'RESOLVED_SUCCESS' | 'RESOLVED_FAILED' | 'ESCALATED',
  ) => {
    const notes = (resolutionNotes[discrepancyId] ?? '').trim();
    if (!notes) {
      setError('Provide resolution notes before resolving or escalating a discrepancy.');
      return;
    }
    setBusyId(discrepancyId);
    setError(null);
    setBanner(null);
    try {
      await reconciliationApi.resolveDiscrepancy(discrepancyId, {
        resolutionStatus,
        resolutionNotes: notes,
        actor: user?.username,
      });
      setBanner(`Discrepancy updated to ${resolutionStatus}.`);
      setResolutionNotes((prev) => ({ ...prev, [discrepancyId]: '' }));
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
          <h1 className="text-2xl font-semibold tracking-tight text-white">Reconciliation</h1>
          <p className="mt-1 text-sm text-slate-400">
            Compare internal transactions against simulated provider settlement ledgers, detect
            mismatches and missing records, and resolve flagged cases.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2.5">
          <select
            aria-label="Select provider scope for reconciliation"
            value={runProvider}
            onChange={(e) => setRunProvider(e.target.value)}
            className="fg-select text-xs"
          >
            <option value="">All Providers</option>
            {providers.map((p) => (
              <option key={p.code} value={p.code}>
                {p.code}
              </option>
            ))}
          </select>
          <button
            type="button"
            disabled={running}
            onClick={() => void handleRun()}
            className="fg-btn-primary"
          >
            <Play className="h-4 w-4" />
            {running ? 'Reconciling...' : 'Run Reconciliation'}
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

      {/* Selected Report Summary */}
      {selectedReport && (
        <section className="fg-card p-5 space-y-4 border-sky-500/30">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <Scale className="h-4 w-4 text-sky-400" />
              <h2 className="text-base font-semibold text-white">
                Report {selectedReport.id.slice(0, 8)}… ({selectedReport.providerCode ?? 'ALL'})
              </h2>
              <StatusBadge value={selectedReport.status} />
            </div>
            <span className="text-xs text-slate-400">
              Executed {formatDateTime(selectedReport.executedAt)} by {selectedReport.triggeredBy}
            </span>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 lg:grid-cols-7 gap-3 text-xs tabular-nums">
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Internal</p>
              <p className="mt-1 font-mono text-base font-semibold text-white">
                {selectedReport.totalInternalRecords}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Provider</p>
              <p className="mt-1 font-mono text-base font-semibold text-white">
                {selectedReport.totalProviderRecords}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Matched</p>
              <p className="mt-1 font-mono text-base font-semibold text-emerald-400">
                {selectedReport.matchedCount}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Discrepancies</p>
              <p className="mt-1 font-mono text-base font-semibold text-amber-300">
                {selectedReport.discrepancyCount}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Missing Ext / Int</p>
              <p className="mt-1 font-mono text-base font-semibold text-rose-300">
                {selectedReport.missingInProviderCount} / {selectedReport.missingInternallyCount}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Amt / Cur / St</p>
              <p className="mt-1 font-mono text-base font-semibold text-amber-200">
                {selectedReport.amountMismatchCount} / {selectedReport.currencyMismatchCount} /{' '}
                {selectedReport.statusMismatchCount}
              </p>
            </div>
            <div className="rounded-lg border border-slate-800 bg-navy-950 p-3">
              <p className="text-slate-400">Delta Amount</p>
              <p className="mt-1 font-mono text-sm font-semibold text-white">
                {formatAmount(selectedReport.totalDiscrepancyAmount)}
              </p>
            </div>
          </div>
        </section>
      )}

      {loading && reports.length === 0 && discrepancies.length === 0 ? (
        <LoadingState label="Loading reconciliation reports and discrepancies..." />
      ) : (
        <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
          {/* Reports History */}
          <section className="fg-card p-5 space-y-3">
            <h2 className="text-base font-semibold text-white">Reconciliation Reports</h2>
            {reports.length === 0 ? (
              <EmptyState
                title="No reconciliation reports yet"
                description="Click Run Reconciliation above to compare internal and simulated provider records."
              />
            ) : (
              <div className="space-y-2.5 max-h-[540px] overflow-y-auto pr-1">
                {reports.map((rep) => (
                  <button
                    key={rep.id}
                    type="button"
                    onClick={() => void handleInspectReport(rep.id)}
                    className={`w-full text-left rounded-lg border p-3.5 transition-colors ${
                      selectedReport?.id === rep.id
                        ? 'border-sky-500/50 bg-sky-500/10'
                        : 'border-slate-800 bg-navy-950/70 hover:border-slate-700'
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-mono text-xs font-semibold text-slate-100">
                        {rep.providerCode ?? 'ALL PROVIDERS'}
                      </span>
                      <StatusBadge value={rep.status} />
                    </div>
                    <p className="mt-1.5 text-xs text-slate-400 tabular-nums">
                      Matched {rep.matchedCount} · Discrepancies {rep.discrepancyCount}
                    </p>
                    <p className="mt-1 text-[11px] text-slate-500">
                      {formatDateTime(rep.executedAt)}
                    </p>
                  </button>
                ))}
              </div>
            )}
          </section>

          {/* Discrepancies List */}
          <section className="fg-card p-5 xl:col-span-2 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="text-base font-semibold text-white">
                Discrepancies ({discrepancies.length})
              </h2>
              <div className="flex flex-wrap items-center gap-2">
                <select
                  aria-label="Filter discrepancy status"
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value as ReconciliationStatus | '')}
                  className="fg-select text-xs"
                >
                  <option value="">All Statuses</option>
                  <option value="OPEN">OPEN</option>
                  <option value="ESCALATED">ESCALATED</option>
                  <option value="RESOLVED_SUCCESS">RESOLVED_SUCCESS</option>
                  <option value="RESOLVED_FAILED">RESOLVED_FAILED</option>
                </select>
                <select
                  aria-label="Filter discrepancy type"
                  value={typeFilter}
                  onChange={(e) => setTypeFilter(e.target.value as DiscrepancyType | '')}
                  className="fg-select text-xs"
                >
                  <option value="">All Types</option>
                  <option value="MISSING_IN_PROVIDER">MISSING_IN_PROVIDER</option>
                  <option value="MISSING_INTERNALLY">MISSING_INTERNALLY</option>
                  <option value="AMOUNT_MISMATCH">AMOUNT_MISMATCH</option>
                  <option value="CURRENCY_MISMATCH">CURRENCY_MISMATCH</option>
                  <option value="STATUS_MISMATCH">STATUS_MISMATCH</option>
                  <option value="MULTIPLE_MISMATCHES">MULTIPLE_MISMATCHES</option>
                </select>
              </div>
            </div>

            {discrepancies.length === 0 ? (
              <EmptyState
                title="No matching discrepancies"
                description="All transactions matching the current filters are reconciled."
              />
            ) : (
              <div className="space-y-3">
                {discrepancies.map((d) => {
                  const isResolved =
                    d.status === 'RESOLVED_SUCCESS' || d.status === 'RESOLVED_FAILED';
                  return (
                    <div
                      key={d.id}
                      className="rounded-lg border border-slate-800 bg-navy-950/80 p-4 space-y-2.5"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex flex-wrap items-center gap-2">
                          <StatusBadge value={d.discrepancyType} />
                          <StatusBadge value={d.status} />
                          {d.transactionId ? (
                            <Link
                              to={`/transactions/${d.transactionId}`}
                              className="font-mono text-xs font-semibold text-sky-400 hover:underline"
                            >
                              {d.transactionReferenceCode ?? d.transactionId.slice(0, 8)}
                            </Link>
                          ) : (
                            <span className="font-mono text-xs text-rose-300">
                              Orphan Ref: {d.externalReference ?? 'N/A'}
                            </span>
                          )}
                        </div>
                        <span className="text-[11px] text-slate-400">
                          {formatDateTime(d.flaggedAt)}
                        </span>
                      </div>

                      <p className="text-xs text-slate-200">{d.discrepancyReason}</p>

                      <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 text-[11px] font-mono text-slate-400">
                        <div>
                          Internal: {formatAmount(d.expectedAmount, d.expectedCurrency ?? 'INR')} (
                          {d.expectedStatus})
                        </div>
                        <div>
                          Provider:{' '}
                          {d.providerReportedAmount != null
                            ? formatAmount(
                                d.providerReportedAmount,
                                d.providerReportedCurrency ?? 'INR',
                              )
                            : 'MISSING'}{' '}
                          ({d.providerReportedStatus ?? 'NONE'})
                        </div>
                      </div>

                      {!isResolved ? (
                        <div className="flex flex-wrap gap-2 pt-1">
                          <input
                            type="text"
                            placeholder="Enter operator resolution notes..."
                            value={resolutionNotes[d.id] ?? ''}
                            onChange={(e) =>
                              setResolutionNotes((prev) => ({ ...prev, [d.id]: e.target.value }))
                            }
                            className="fg-input flex-1 text-xs"
                          />
                          <button
                            type="button"
                            disabled={busyId === d.id}
                            onClick={() => void handleResolve(d.id, 'RESOLVED_SUCCESS')}
                            className="fg-btn-primary text-xs px-2.5 py-1.5"
                          >
                            Resolve Success
                          </button>
                          <button
                            type="button"
                            disabled={busyId === d.id}
                            onClick={() => void handleResolve(d.id, 'RESOLVED_FAILED')}
                            className="fg-btn-danger text-xs px-2.5 py-1.5"
                          >
                            Resolve Failed
                          </button>
                          <button
                            type="button"
                            disabled={busyId === d.id}
                            onClick={() => void handleResolve(d.id, 'ESCALATED')}
                            className="fg-btn-secondary text-xs px-2.5 py-1.5"
                          >
                            Escalate
                          </button>
                        </div>
                      ) : (
                        d.resolutionNotes && (
                          <p className="text-xs text-emerald-300">
                            Resolved: {d.resolutionNotes} ({formatDateTime(d.resolvedAt)})
                          </p>
                        )
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
