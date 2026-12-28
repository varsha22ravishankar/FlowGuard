import {
  AlertTriangle,
  Brain,
  Check,
  Info,
  Plus,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { alertsApi, providersApi } from '../../../shared/api/flowguardApi';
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
  AiFeatureExplanation,
  AiServiceStatusResponse,
  AnomalyAlertResponse,
  AnomalyAlertStatus,
  AnomalySeverity,
  PaymentProviderResponse,
} from '../../../shared/types/api';
import { formatDateTime } from '../../../shared/utils/formatters';

interface ParsedAlertMetadata {
  source?: string;
  modelVersion?: string;
  advisoryOnly?: boolean;
  explanations?: AiFeatureExplanation[];
}

function parseAlertMetadata(raw?: string): ParsedAlertMetadata | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as ParsedAlertMetadata;
    return parsed && typeof parsed === 'object' ? parsed : null;
  } catch {
    return null;
  }
}

export function AlertsAndAnomaliesPage() {
  const { user } = useAuth();
  const [alerts, setAlerts] = useState<AnomalyAlertResponse[]>([]);
  const [providers, setProviders] = useState<PaymentProviderResponse[]>([]);
  const [aiStatus, setAiStatus] = useState<AiServiceStatusResponse | null>(null);
  const [selectedProvider, setSelectedProvider] = useState('');
  const [analyzingProvider, setAnalyzingProvider] = useState(false);
  const [lastAiResult, setLastAiResult] = useState<AiAnomalyAnalysisResult | null>(null);
  const [showLimitations, setShowLimitations] = useState(false);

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
      const [list, statusResp, providerList] = await Promise.all([
        alertsApi.list({ status: statusFilter, severity: severityFilter }),
        alertsApi.getAiStatus(),
        providersApi.list(),
      ]);
      setAlerts(list);
      setAiStatus(statusResp);
      setProviders(providerList);
      setSelectedProvider((prev) => prev || (providerList[0]?.code ?? ''));
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [statusFilter, severityFilter]);

  useEffect(() => {
    void loadAlerts();
  }, [loadAlerts]);

  const handleAnalyzeProvider = async () => {
    if (!selectedProvider) return;
    setAnalyzingProvider(true);
    setError(null);
    setBanner(null);
    try {
      const result = await alertsApi.analyzeProvider(selectedProvider);
      setLastAiResult(result);
      if (!result.aiServiceAvailable) {
        setBanner(`AI service unavailable: ${result.summary}`);
      } else if (result.alertCreated) {
        setBanner(
          `AI flagged ${result.alertType} for ${selectedProvider} (score=${result.anomalyScore.toFixed(4)}) and logged a new alert.`,
        );
        await loadAlerts();
      } else {
        setBanner(
          `AI checked ${selectedProvider}: behavior within baseline (score=${result.anomalyScore.toFixed(4)}).`,
        );
      }
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setAnalyzingProvider(false);
    }
  };

  const handleAction = async (
    id: string,
    action: 'ack' | 'resolve' | 'false_positive',
  ) => {
    setBusyId(id);
    setError(null);
    setBanner(null);
    try {
      if (action === 'ack') {
        await alertsApi.acknowledge(id, user?.username);
        setBanner('Alert acknowledged.');
      } else if (action === 'resolve') {
        await alertsApi.resolve(id, 'RESOLVED', user?.username);
        setBanner('Alert marked RESOLVED.');
      } else {
        await alertsApi.resolve(id, 'FALSE_POSITIVE', user?.username);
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
            AI-powered Scikit-learn anomaly detection and operational risk triage across
            transactions and payment providers.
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

      {/* AI Anomaly Detection Engine Telemetry & Live Trigger */}
      <section className="fg-card p-5 space-y-4 border-sky-500/20">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1.5">
            <div className="flex flex-wrap items-center gap-2.5">
              <Brain className="h-5 w-5 text-sky-400" />
              <h2 className="text-sm font-semibold text-white">
                AI Anomaly Detection Engine (FastAPI + Scikit-learn IsolationForest)
              </h2>
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-medium border ${
                  aiStatus?.available
                    ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300'
                    : 'border-amber-500/30 bg-amber-500/10 text-amber-300'
                }`}
              >
                {aiStatus?.available ? 'ONLINE' : 'OFFLINE / DEGRADED'}
              </span>
              <span className="inline-flex items-center gap-1 rounded-full border border-sky-500/30 bg-sky-500/10 px-2.5 py-0.5 text-[11px] font-medium text-sky-300">
                <ShieldCheck className="h-3 w-3" /> Advisory Only — Never Mutates Payment Status
              </span>
            </div>
            <p className="text-xs text-slate-400">
              {aiStatus?.message ?? 'Checking AI anomaly microservice connectivity...'}
              {aiStatus?.modelVersion && (
                <span className="ml-2 font-mono text-slate-300">
                  model={aiStatus.modelVersion}
                </span>
              )}
            </p>
          </div>

          {/* Live Provider AI Scan */}
          <div className="flex flex-wrap items-center gap-2">
            <select
              aria-label="Select payment provider for AI anomaly analysis"
              value={selectedProvider}
              onChange={(e) => setSelectedProvider(e.target.value)}
              disabled={providers.length === 0 || analyzingProvider}
              className="fg-select text-xs font-mono"
            >
              {providers.length === 0 ? (
                <option value="">No providers</option>
              ) : (
                providers.map((p) => (
                  <option key={p.code} value={p.code}>
                    {p.code}
                  </option>
                ))
              )}
            </select>
            <button
              type="button"
              disabled={!selectedProvider || analyzingProvider}
              onClick={() => void handleAnalyzeProvider()}
              className="fg-btn-primary text-xs"
            >
              <Sparkles className="h-3.5 w-3.5" />
              {analyzingProvider ? 'Analyzing...' : 'Analyze Provider with AI'}
            </button>
          </div>
        </div>

        {/* Holdout Evaluation Metrics */}
        {aiStatus?.available && aiStatus.transactionMetrics && (
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-3 pt-2 border-t border-slate-800/80">
            <div className="rounded-lg bg-navy-950/70 border border-slate-800 p-2.5">
              <p className="text-[11px] text-slate-400">Synthetic Precision</p>
              <p className="font-mono text-sm font-semibold text-white">
                {(aiStatus.transactionMetrics.precision * 100).toFixed(1)}%
              </p>
            </div>
            <div className="rounded-lg bg-navy-950/70 border border-slate-800 p-2.5">
              <p className="text-[11px] text-slate-400">Synthetic Recall</p>
              <p className="font-mono text-sm font-semibold text-white">
                {(aiStatus.transactionMetrics.recall * 100).toFixed(1)}%
              </p>
            </div>
            <div className="rounded-lg bg-navy-950/70 border border-slate-800 p-2.5">
              <p className="text-[11px] text-slate-400">F1 Score</p>
              <p className="font-mono text-sm font-semibold text-sky-300">
                {aiStatus.transactionMetrics.f1Score.toFixed(4)}
              </p>
            </div>
            <div className="rounded-lg bg-navy-950/70 border border-slate-800 p-2.5">
              <p className="text-[11px] text-slate-400">ROC-AUC</p>
              <p className="font-mono text-sm font-semibold text-emerald-300">
                {aiStatus.transactionMetrics.rocAuc.toFixed(4)}
              </p>
            </div>
            <div className="rounded-lg bg-navy-950/70 border border-slate-800 p-2.5">
              <p className="text-[11px] text-slate-400">PR-AUC</p>
              <p className="font-mono text-sm font-semibold text-emerald-300">
                {aiStatus.transactionMetrics.prAuc.toFixed(4)}
              </p>
            </div>
          </div>
        )}

        {aiStatus?.limitations && aiStatus.limitations.length > 0 && (
          <div>
            <button
              type="button"
              onClick={() => setShowLimitations((v) => !v)}
              className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-sky-300"
            >
              <Info className="h-3.5 w-3.5" />
              {showLimitations ? 'Hide model limitations' : 'View model governance & limitations'}
            </button>
            {showLimitations && (
              <ul className="mt-2 space-y-1 rounded-lg border border-slate-800 bg-navy-950/70 p-3 text-xs text-slate-300 list-disc list-inside">
                {aiStatus.limitations.map((lim, idx) => (
                  <li key={idx}>{lim}</li>
                ))}
              </ul>
            )}
          </div>
        )}

        {/* Latest On-Demand AI Provider Scan Result */}
        {lastAiResult && (
          <div className="rounded-lg border border-slate-800 bg-navy-950/80 p-3.5 space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <StatusBadge value={lastAiResult.severity} />
                <span className="font-mono text-xs font-semibold text-white">
                  {lastAiResult.alertType}
                </span>
                <span className="font-mono text-xs text-sky-300">
                  score={lastAiResult.anomalyScore.toFixed(4)} (threshold=
                  {lastAiResult.threshold.toFixed(2)})
                </span>
              </div>
              <span className="text-[11px] text-slate-400">
                Subject: <span className="font-mono text-slate-200">{lastAiResult.subjectId}</span>
              </span>
            </div>
            <p className="text-xs text-slate-200">{lastAiResult.summary}</p>
            {lastAiResult.explanations.length > 0 && (
              <div className="grid grid-cols-1 md:grid-cols-2 gap-2 pt-1">
                {lastAiResult.explanations.slice(0, 4).map((exp) => (
                  <div
                    key={exp.feature}
                    className="rounded border border-slate-800 bg-navy-900/80 px-2.5 py-2 text-[11px]"
                  >
                    <div className="flex items-center justify-between font-mono text-slate-200">
                      <span>{exp.feature}</span>
                      <span className="text-sky-300">
                        z={exp.zScore >= 0 ? `+${exp.zScore}` : exp.zScore} ·{' '}
                        {(exp.contribution * 100).toFixed(0)}%
                      </span>
                    </div>
                    <p className="mt-0.5 text-slate-400">{exp.reason}</p>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </section>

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
          description="Run an AI provider or transaction anomaly scan, or log an operational alert."
        />
      ) : (
        <div className="space-y-3">
          {alerts.map((alert) => {
            const isClosed = alert.status === 'RESOLVED' || alert.status === 'FALSE_POSITIVE';
            const parsedMeta = parseAlertMetadata(alert.metadata);
            const explanations = parsedMeta?.explanations ?? [];

            return (
              <div
                key={alert.id}
                className="fg-card p-5 flex flex-wrap items-start justify-between gap-4"
              >
                <div className="space-y-2.5 min-w-0 flex-1">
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
                    {parsedMeta?.source === 'AI_ANOMALY_SERVICE' && (
                      <span className="inline-flex items-center gap-1 rounded border border-sky-500/30 bg-sky-500/10 px-2 py-0.5 text-[10px] font-medium text-sky-300">
                        <Brain className="h-3 w-3" /> AI · {parsedMeta.modelVersion ?? 'ML'}
                      </span>
                    )}
                  </div>
                  <p className="text-sm text-slate-200">{alert.summary}</p>

                  {explanations.length > 0 && (
                    <div className="rounded-lg border border-slate-800/90 bg-navy-950/70 p-3 space-y-1.5">
                      <p className="text-[11px] font-semibold uppercase tracking-wider text-slate-400">
                        AI Feature Attributions (Advisory)
                      </p>
                      <div className="grid grid-cols-1 lg:grid-cols-2 gap-2">
                        {explanations.slice(0, 4).map((exp) => (
                          <div
                            key={exp.feature}
                            className="text-[11px] text-slate-300 flex items-start justify-between gap-2 rounded bg-navy-900/80 px-2.5 py-1.5 border border-slate-800/70"
                          >
                            <div className="min-w-0">
                              <span className="font-mono text-sky-300">{exp.feature}</span>
                              <p className="text-slate-400">{exp.reason}</p>
                            </div>
                            <span className="shrink-0 font-mono text-amber-300">
                              {(exp.contribution * 100).toFixed(0)}%
                            </span>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}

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
                <button
                  type="button"
                  onClick={() => setShowCreate(false)}
                  className="fg-btn-secondary"
                >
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
