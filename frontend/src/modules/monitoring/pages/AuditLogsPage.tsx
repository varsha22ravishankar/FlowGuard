import { ChevronLeft, ChevronRight, RefreshCw, Search } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { auditApi } from '../../../shared/api/flowguardApi';
import { EmptyState, ErrorBanner, LoadingState } from '../../../shared/components/StateFeedback';
import type { AuditLogResponse, PagedResponse } from '../../../shared/types/api';
import { formatDateTime } from '../../../shared/utils/formatters';

export function AuditLogsPage() {
  const [pageData, setPageData] = useState<PagedResponse<AuditLogResponse> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [entityType, setEntityType] = useState('');
  const [action, setAction] = useState('');
  const [actorIdentifier, setActorIdentifier] = useState('');
  const [correlationId, setCorrelationId] = useState('');
  const [page, setPage] = useState(0);

  const loadLogs = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await auditApi.search({
        entityType,
        action,
        actorIdentifier,
        correlationId,
        page,
        size: 20,
      });
      setPageData(res);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [entityType, action, actorIdentifier, correlationId, page]);

  useEffect(() => {
    void loadLogs();
  }, [loadLogs]);

  const resetFilters = () => {
    setEntityType('');
    setAction('');
    setActorIdentifier('');
    setCorrelationId('');
    setPage(0);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Audit Logs</h1>
          <p className="mt-1 text-sm text-slate-400">
            Immutable, append-only compliance trail of every transaction, recovery, reconciliation,
            and operator action.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadLogs()}
          disabled={loading}
          className="fg-btn-secondary"
        >
          <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /> Refresh
        </button>
      </div>

      {error && <ErrorBanner message={error} onRetry={() => void loadLogs()} />}

      <section className="fg-card p-4">
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3">
          <select
            aria-label="Filter by entity type"
            value={entityType}
            onChange={(e) => {
              setEntityType(e.target.value);
              setPage(0);
            }}
            className="fg-select"
          >
            <option value="">All Entity Types</option>
            <option value="Transaction">Transaction</option>
            <option value="ReconciliationReport">ReconciliationReport</option>
            <option value="ReconciliationRecord">ReconciliationRecord</option>
            <option value="AnomalyAlert">AnomalyAlert</option>
            <option value="User">User</option>
          </select>

          <input
            type="text"
            placeholder="Action (e.g. DEAD_LETTERED)"
            value={action}
            onChange={(e) => {
              setAction(e.target.value);
              setPage(0);
            }}
            className="fg-input font-mono text-xs"
          />

          <input
            type="text"
            placeholder="Actor (e.g. RECOVERY_ENGINE)"
            value={actorIdentifier}
            onChange={(e) => {
              setActorIdentifier(e.target.value);
              setPage(0);
            }}
            className="fg-input font-mono text-xs"
          />

          <input
            type="text"
            placeholder="Correlation ID"
            value={correlationId}
            onChange={(e) => {
              setCorrelationId(e.target.value);
              setPage(0);
            }}
            className="fg-input font-mono text-xs"
          />

          <div className="flex gap-2">
            <button type="button" onClick={() => void loadLogs()} className="fg-btn-primary flex-1 text-xs">
              <Search className="h-3.5 w-3.5" /> Search
            </button>
            <button type="button" onClick={resetFilters} className="fg-btn-secondary text-xs">
              Reset
            </button>
          </div>
        </div>
      </section>

      {loading && !pageData ? (
        <LoadingState label="Querying append-only audit logs..." />
      ) : !pageData || pageData.items.length === 0 ? (
        <EmptyState
          title="No audit records found"
          description="Try broadening your search filters or perform platform operations to generate audit records."
        />
      ) : (
        <div className="fg-card overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="border-b border-slate-800 bg-navy-950/70 uppercase tracking-wider text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">Timestamp</th>
                  <th className="px-4 py-3 font-medium">Action</th>
                  <th className="px-4 py-3 font-medium">Actor</th>
                  <th className="px-4 py-3 font-medium">Entity</th>
                  <th className="px-4 py-3 font-medium">Correlation ID</th>
                  <th className="px-4 py-3 font-medium">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/80">
                {pageData.items.map((row) => (
                  <tr key={row.id} className="hover:bg-navy-800/30">
                    <td className="px-4 py-3 text-slate-400 whitespace-nowrap tabular-nums">
                      {formatDateTime(row.occurredAt)}
                    </td>
                    <td className="px-4 py-3 font-mono font-semibold text-sky-300 whitespace-nowrap">
                      {row.action}
                    </td>
                    <td className="px-4 py-3 font-mono text-slate-200 whitespace-nowrap">
                      {row.actorIdentifier}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      <span className="text-slate-300">{row.entityType}</span>
                      {row.entityId &&
                        (row.entityType === 'Transaction' ? (
                          <Link
                            to={`/transactions/${row.entityId}`}
                            className="ml-1.5 font-mono text-sky-400 hover:underline"
                          >
                            {row.entityId.slice(0, 8)}…
                          </Link>
                        ) : (
                          <span className="ml-1.5 font-mono text-slate-500">
                            {row.entityId.slice(0, 8)}…
                          </span>
                        ))}
                    </td>
                    <td className="px-4 py-3 font-mono text-slate-400 whitespace-nowrap">
                      {row.correlationId.slice(0, 14)}…
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-slate-400 max-w-md truncate">
                      {row.details ?? '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="flex items-center justify-between border-t border-slate-800 px-4 py-3 text-xs text-slate-400">
            <span>
              Page {pageData.page + 1} of {Math.max(1, pageData.totalPages)} ({pageData.totalElements}{' '}
              audit entries)
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={pageData.first}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                className="fg-btn-secondary px-2.5 py-1 text-xs"
              >
                <ChevronLeft className="h-3.5 w-3.5" /> Prev
              </button>
              <button
                type="button"
                disabled={pageData.last}
                onClick={() => setPage((p) => p + 1)}
                className="fg-btn-secondary px-2.5 py-1 text-xs"
              >
                Next <ChevronRight className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
