import { AlertTriangle, Check, Plus, RefreshCw, X } from 'lucide-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { alertsApi } from '../../../shared/api/flowguardApi';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type {
  AnomalyAlertResponse,
  AnomalyAlertStatus,
  AnomalySeverity,
} from '../../../shared/types/api';
import { formatDateTime } from '../../../shared/utils/formatters';

export function AlertsAndAnomaliesPage() {
  const [alerts, setAlerts] = useState<AnomalyAlertResponse[]>([]);
  const [statusFilter, setStatusFilter] = useState<AnomalyAlertStatus | ''>('');
  const [severityFilter, setSeverityFilter] = useState<AnomalySeverity | ''>('');
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);

  // Create alert modal
  const [showCreate, setShowCreate] = useState(false);
  const [alertType, setAlertType] = useState('FAILURE_RATE_SPIKE');
  const [severity, setSeverity] = useState<AnomalySeverity>('HIGH');
  const [anomalyScore, setAnomalyScore] = useState('0.8750');
  const [summary, setSummary] = useState('');
  const [providerCode, setProviderCode] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const loadAlerts = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await alertsApi.list({ status: statusFilter, severity: severityFilter });
      setAlerts(list);
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [statusFilter, severityFilter]);

  useEffect(() => {
    void loadAlerts();
  }, [loadAlerts]);

  const handleAction = async (
    id: string,
    action: 'ack' | 'resolve' | 'false_positive',
  ) => {
    setBusyId(id);
    setError(null);
    setBanner(null);
    try {
      if (action === 'ack') {
        await alertsApi.acknowledge(id, 'CONSOLE_OPERATOR');
        setBanner('Alert acknowledged.');
      } else if (action === 'resolve') {
        await alertsApi.resolve(id, 'RESOLVED', 'CONSOLE_OPERATOR');
        setBanner('Alert marked RESOLVED.');
      } else {
        await alertsApi.resolve(id, 'FALSE_POSITIVE', 'CONSOLE_OPERATOR');
        setBanner('Alert marked FALSE_POSITIVE.');
      }
      await loadAlerts();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  };

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    setBanner(null);
    try {
      await alertsApi.create({
        alertType: alertType.trim(),
        severity,
        anomalyScore: Number(anomalyScore),
        summary: summary.trim(),
        providerCode: providerCode.trim() || undefined,
      });
      setBanner('Anomaly alert logged to PostgreSQL.');
      setShowCreate(false);
      setSummary('');
      await loadAlerts();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">
            Alerts &amp; Anomalies
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            Triage threshold and ML anomaly signals across transactions and payment providers.
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={() => void loadAlerts()}
            disabled={loading}
            className="fg-btn-secondary"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /> Refresh
          </button>
          <button type="button" onClick={() => setShowCreate(true)} className="fg-btn-primary">
            <Plus className="h-4 w-4" /> Log Alert
          </button>
        </div>
      </div>

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadAlerts()} />}

      <div className="fg-card p-4 flex flex-wrap items-center gap-3">
        <select
          aria-label="Filter alert status"
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value as AnomalyAlertStatus | '')}
          className="fg-select text-xs"
        >
          <option value="">All Statuses</option>
          <option value="OPEN">OPEN</option>
          <option value="ACKNOWLEDGED">ACKNOWLEDGED</option>
          <option value="RESOLVED">RESOLVED</option>
          <option value="FALSE_POSITIVE">FALSE_POSITIVE</option>
        </select>
        <select
          aria-label="Filter alert severity"
          value={severityFilter}
          onChange={(e) => setSeverityFilter(e.target.value as AnomalySeverity | '')}
          className="fg-select text-xs"
        >
          <option value="">All Severities</option>
          <option value="CRITICAL">CRITICAL</option>
          <option value="HIGH">HIGH</option>
          <option value="MEDIUM">MEDIUM</option>
          <option value="LOW">LOW</option>
        </select>
        {(statusFilter || severityFilter) && (
          <button
            type="button"
            onClick={() => {
              setStatusFilter('');
              setSeverityFilter('');
            }}
            className="fg-btn-secondary text-xs"
          >
            Clear Filters
          </button>
        )}
      </div>

      {loading && alerts.length === 0 ? (
        <LoadingState label="Loading anomaly alerts..." />
      ) : alerts.length === 0 ? (
        <EmptyState
          title="No anomaly alerts match your filters"
          description="Operational monitors and future ML anomaly detectors report risk signals here."
        />
      ) : (
        <div className="space-y-3">
          {alerts.map((alert) => {
            const isClosed = alert.status === 'RESOLVED' || alert.status === 'FALSE_POSITIVE';
            return (
              <div
                key={alert.id}
                className="fg-card p-5 flex flex-wrap items-start justify-between gap-4"
              >
                <div className="space-y-2 min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <AlertTriangle className="h-4 w-4 text-amber-400" />
                    <StatusBadge value={alert.severity} />
                    <StatusBadge value={alert.status} />
                    <span className="font-mono text-xs font-semibold text-white">
                      {alert.alertType}
                    </span>
                    <span className="font-mono text-xs text-sky-300">
                      score={alert.anomalyScore.toFixed(4)}
                    </span>
                  </div>
                  <p className="text-sm text-slate-200">{alert.summary}</p>
                  <div className="flex flex-wrap items-center gap-4 text-xs text-slate-400">
                    <span>Detected: {formatDateTime(alert.detectedAt)}</span>
                    {alert.providerCode && (
                      <span className="font-mono">Provider: {alert.providerCode}</span>
                    )}
                    {alert.transactionId && (
                      <Link
                        to={`/transactions/${alert.transactionId}`}
                        className="font-mono text-sky-400 hover:underline"
                      >
                        Tx: {alert.transactionReferenceCode ?? alert.transactionId.slice(0, 8)}
                      </Link>
                    )}
                  </div>
                </div>

                {!isClosed && (
                  <div className="flex flex-wrap items-center gap-2">
                    {alert.status === 'OPEN' && (
                      <button
                        type="button"
                        disabled={busyId === alert.id}
                        onClick={() => void handleAction(alert.id, 'ack')}
                        className="fg-btn-secondary text-xs px-3 py-1.5"
                      >
                        Acknowledge
                      </button>
                    )}
                    <button
                      type="button"
                      disabled={busyId === alert.id}
                      onClick={() => void handleAction(alert.id, 'resolve')}
                      className="fg-btn-primary text-xs px-3 py-1.5"
                    >
                      <Check className="h-3.5 w-3.5" /> Resolve
                    </button>
                    <button
                      type="button"
                      disabled={busyId === alert.id}
                      onClick={() => void handleAction(alert.id, 'false_positive')}
                      className="fg-btn-secondary text-xs px-3 py-1.5"
                    >
                      False Positive
                    </button>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {showCreate && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-sm"
          role="dialog"
          aria-modal="true"
        >
          <div className="fg-card w-full max-w-md p-6">
            <div className="flex items-center justify-between border-b border-slate-800 pb-4">
              <h2 className="text-lg font-semibold text-white">Log Anomaly Alert</h2>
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
              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">Alert Type</label>
                <input
                  type="text"
                  required
                  value={alertType}
                  onChange={(e) => setAlertType(e.target.value)}
                  className="fg-input font-mono"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Severity</label>
                  <select
                    value={severity}
                    onChange={(e) => setSeverity(e.target.value as AnomalySeverity)}
                    className="fg-select w-full"
                  >
                    <option value="LOW">LOW</option>
                    <option value="MEDIUM">MEDIUM</option>
                    <option value="HIGH">HIGH</option>
                    <option value="CRITICAL">CRITICAL</option>
                  </select>
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">
                    Score (0.0 - 1.0)
                  </label>
                  <input
                    type="number"
                    step="0.0001"
                    min="0"
                    max="1"
                    required
                    value={anomalyScore}
                    onChange={(e) => setAnomalyScore(e.target.value)}
                    className="fg-input font-mono"
                  />
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  Provider Code (optional)
                </label>
                <input
                  type="text"
                  value={providerCode}
                  onChange={(e) => setProviderCode(e.target.value.toUpperCase())}
                  placeholder="e.g. UPI_SIM_PRIMARY"
                  className="fg-input font-mono"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">Summary</label>
                <textarea
                  rows={3}
                  required
                  value={summary}
                  onChange={(e) => setSummary(e.target.value)}
                  placeholder="Describe the detected anomaly..."
                  className="fg-input"
                />
              </div>
              <div className="flex justify-end gap-2">
                <button type="button" onClick={() => setShowCreate(false)} className="fg-btn-secondary">
                  Cancel
                </button>
                <button type="submit" disabled={submitting} className="fg-btn-primary">
                  {submitting ? 'Saving...' : 'Create Alert'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
