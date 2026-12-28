import {
  ChevronLeft,
  ChevronRight,
  ExternalLink,
  Filter,
  KeyRound,
  Plus,
  RefreshCw,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { providersApi, transactionsApi } from '../../../shared/api/flowguardApi';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  SuccessBanner,
} from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type {
  PagedResponse,
  PaymentProviderResponse,
  SimulationScenario,
  TransactionResponse,
  TransactionStatus,
} from '../../../shared/types/api';
import { formatAmount, formatDateTime } from '../../../shared/utils/formatters';

const STATUS_OPTIONS: Array<TransactionStatus | ''> = [
  '',
  'CREATED',
  'PROCESSING',
  'SUCCESS',
  'FAILED',
  'PENDING',
  'RECONCILIATION_REQUIRED',
];

const SCENARIO_OPTIONS: SimulationScenario[] = [
  'AUTO',
  'SUCCESS',
  'FAILURE',
  'PENDING',
  'TIMEOUT',
  'TIMEOUT_THEN_SUCCESS',
  'TIMEOUT_THEN_FAILURE',
  'PENDING_THEN_SUCCESS',
  'PENDING_THEN_FAILURE',
];

export function TransactionsPage() {
  const [pageData, setPageData] = useState<PagedResponse<TransactionResponse> | null>(null);
  const [providers, setProviders] = useState<PaymentProviderResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<string | null>(null);

  // Filters & pagination
  const [status, setStatus] = useState<TransactionStatus | ''>('');
  const [providerCode, setProviderCode] = useState('');
  const [currency, setCurrency] = useState('');
  const [minAmount, setMinAmount] = useState('');
  const [maxAmount, setMaxAmount] = useState('');
  const [sortBy, setSortBy] = useState('createdAt');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');
  const [page, setPage] = useState(0);
  const size = 15;

  // Create transaction modal state
  const [showCreate, setShowCreate] = useState(false);
  const [creating, setCreating] = useState(false);
  const [amountInput, setAmountInput] = useState('250.00');
  const [currencyInput, setCurrencyInput] = useState('INR');
  const [providerInput, setProviderInput] = useState('');
  const [payerInput, setPayerInput] = useState('alice@flowsim');
  const [payeeInput, setPayeeInput] = useState('merchant@flowsim');
  const [idempotencyKeyInput, setIdempotencyKeyInput] = useState('');
  const [scenarioInput, setScenarioInput] = useState<SimulationScenario>('AUTO');
  const [autoDispatch, setAutoDispatch] = useState(true);

  const loadTransactions = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [txPage, providerList] = await Promise.all([
        transactionsApi.list({
          status,
          providerCode,
          currency,
          minAmount,
          maxAmount,
          page,
          size,
          sortBy,
          sortDir,
        }),
        providersApi.list(),
      ]);
      setPageData(txPage);
      setProviders(providerList);
      if (!providerInput && providerList.length > 0) {
        setProviderInput(providerList[0].code);
      }
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [status, providerCode, currency, minAmount, maxAmount, page, sortBy, sortDir, providerInput]);

  useEffect(() => {
    void loadTransactions();
  }, [loadTransactions]);

  const clearFilters = () => {
    setStatus('');
    setProviderCode('');
    setCurrency('');
    setMinAmount('');
    setMaxAmount('');
    setSortBy('createdAt');
    setSortDir('desc');
    setPage(0);
  };

  const generateKey = () => {
    const rand =
      typeof crypto !== 'undefined' && crypto.randomUUID
        ? crypto.randomUUID().slice(0, 12)
        : String(Date.now());
    setIdempotencyKeyInput(`fg-idem-${rand}`);
  };

  const handleCreate = async (e: FormEvent) => {
    e.preventDefault();
    setCreating(true);
    setError(null);
    setBanner(null);
    try {
      const parsedAmount = Number(amountInput);
      const { transaction, replayed } = await transactionsApi.create(
        {
          amount: parsedAmount,
          currency: currencyInput.trim().toUpperCase(),
          providerCode: providerInput,
          payerIdentifier: payerInput.trim(),
          payeeIdentifier: payeeInput.trim(),
          metadata: scenarioInput !== 'AUTO' ? { simulationScenario: scenarioInput } : undefined,
        },
        idempotencyKeyInput || undefined,
      );

      let finalTx = transaction;
      if (autoDispatch && !replayed && transaction.status === 'CREATED') {
        finalTx = await transactionsApi.process(
          transaction.id,
          scenarioInput,
          idempotencyKeyInput ? `${idempotencyKeyInput}-proc` : undefined,
        );
      }

      setBanner(
        replayed
          ? `Idempotency replay returned existing transaction ${finalTx.referenceCode} (${finalTx.status}).`
          : `Transaction ${finalTx.referenceCode} created — current status: ${finalTx.status}.`,
      );
      setShowCreate(false);
      setIdempotencyKeyInput('');
      await loadTransactions();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setCreating(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Transactions</h1>
          <p className="mt-1 text-sm text-slate-400">
            Inspect, filter, create, and dispatch simulated payment transactions with idempotency protection.
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={() => void loadTransactions()}
            disabled={loading}
            className="fg-btn-secondary"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
            Refresh
          </button>
          <button
            type="button"
            onClick={() => setShowCreate(true)}
            className="fg-btn-primary"
          >
            <Plus className="h-4 w-4" aria-hidden="true" />
            New Transaction
          </button>
        </div>
      </div>

      {banner && <SuccessBanner message={banner} onDismiss={() => setBanner(null)} />}
      {error && <ErrorBanner message={error} onRetry={() => void loadTransactions()} />}

      {/* Filter Bar */}
      <section aria-label="Transaction filters" className="fg-card p-4">
        <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-slate-400 mb-3">
          <Filter className="h-3.5 w-3.5" aria-hidden="true" />
          Filters &amp; Sorting
        </div>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3">
          <select
            aria-label="Filter by status"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as TransactionStatus | '');
              setPage(0);
            }}
            className="fg-select"
          >
            {STATUS_OPTIONS.map((opt) => (
              <option key={opt || 'ALL'} value={opt}>
                {opt || 'All Statuses'}
              </option>
            ))}
          </select>

          <select
            aria-label="Filter by provider"
            value={providerCode}
            onChange={(e) => {
              setProviderCode(e.target.value);
              setPage(0);
            }}
            className="fg-select"
          >
            <option value="">All Providers</option>
            {providers.map((p) => (
              <option key={p.code} value={p.code}>
                {p.code}
              </option>
            ))}
          </select>

          <input
            type="text"
            aria-label="Filter by currency"
            placeholder="Currency (e.g. INR)"
            value={currency}
            onChange={(e) => {
              setCurrency(e.target.value.toUpperCase());
              setPage(0);
            }}
            maxLength={3}
            className="fg-input"
          />

          <input
            type="number"
            aria-label="Minimum amount"
            placeholder="Min amount"
            value={minAmount}
            onChange={(e) => {
              setMinAmount(e.target.value);
              setPage(0);
            }}
            className="fg-input"
          />

          <input
            type="number"
            aria-label="Maximum amount"
            placeholder="Max amount"
            value={maxAmount}
            onChange={(e) => {
              setMaxAmount(e.target.value);
              setPage(0);
            }}
            className="fg-input"
          />

          <div className="flex items-center gap-2">
            <select
              aria-label="Sort field"
              value={sortBy}
              onChange={(e) => setSortBy(e.target.value)}
              className="fg-select flex-1"
            >
              <option value="createdAt">Newest</option>
              <option value="amount">Amount</option>
              <option value="status">Status</option>
            </select>
            <button
              type="button"
              onClick={() => setSortDir((d) => (d === 'desc' ? 'asc' : 'desc'))}
              className="fg-btn-secondary px-2.5 text-xs"
              title="Toggle sort direction"
            >
              {sortDir.toUpperCase()}
            </button>
            <button type="button" onClick={clearFilters} className="fg-btn-secondary px-2.5 text-xs">
              Reset
            </button>
          </div>
        </div>
      </section>

      {/* Transactions Table */}
      {loading && !pageData ? (
        <LoadingState label="Fetching transactions..." />
      ) : !pageData || pageData.items.length === 0 ? (
        <EmptyState
          title="No transactions found"
          description="Adjust your active filters or create a new simulated transaction."
          action={
            <button type="button" onClick={() => setShowCreate(true)} className="fg-btn-primary text-xs">
              <Plus className="h-3.5 w-3.5" /> Create Transaction
            </button>
          }
        />
      ) : (
        <div className="fg-card overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-800 bg-navy-950/70 text-xs uppercase tracking-wider text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">Reference</th>
                  <th className="px-4 py-3 font-medium">Provider</th>
                  <th className="px-4 py-3 font-medium">Parties</th>
                  <th className="px-4 py-3 font-medium text-right">Amount</th>
                  <th className="px-4 py-3 font-medium">Status</th>
                  <th className="px-4 py-3 font-medium">Retries</th>
                  <th className="px-4 py-3 font-medium">Created</th>
                  <th className="px-4 py-3 font-medium text-right">Inspect</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/80">
                {pageData.items.map((tx) => (
                  <tr key={tx.id} className="hover:bg-navy-800/40 transition-colors">
                    <td className="px-4 py-3">
                      <Link
                        to={`/transactions/${tx.id}`}
                        className="font-mono text-xs font-semibold text-sky-400 hover:underline"
                      >
                        {tx.referenceCode}
                      </Link>
                      <p className="text-[11px] font-mono text-slate-500">{tx.id.slice(0, 12)}…</p>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-200">{tx.providerCode}</td>
                    <td className="px-4 py-3 text-xs text-slate-300">
                      <p className="truncate max-w-[180px]">{tx.payerIdentifier}</p>
                      <p className="text-slate-500 truncate max-w-[180px]">→ {tx.payeeIdentifier}</p>
                    </td>
                    <td className="px-4 py-3 text-right font-mono text-xs font-medium text-white tabular-nums">
                      {formatAmount(tx.amount, tx.currency)}
                    </td>
                    <td className="px-4 py-3">
                      <StatusBadge value={tx.status} />
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-300 tabular-nums">
                      {tx.retryCount}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-400 tabular-nums">
                      {formatDateTime(tx.createdAt)}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <Link
                        to={`/transactions/${tx.id}`}
                        className="inline-flex items-center gap-1 rounded-md border border-slate-700 px-2.5 py-1 text-xs text-slate-200 hover:border-sky-500/50 hover:text-sky-300"
                      >
                        Details <ExternalLink className="h-3 w-3" />
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="flex items-center justify-between border-t border-slate-800 px-4 py-3 text-xs text-slate-400">
            <span>
              Showing page {pageData.page + 1} of {Math.max(1, pageData.totalPages)} ({pageData.totalElements}{' '}
              total)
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

      {/* Create Transaction Modal */}
      {showCreate && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-sm"
          role="dialog"
          aria-modal="true"
          aria-labelledby="create-tx-title"
        >
          <div className="fg-card w-full max-w-lg p-6">
            <div className="flex items-center justify-between border-b border-slate-800 pb-4">
              <h2 id="create-tx-title" className="text-lg font-semibold text-white">
                Create Simulated Transaction
              </h2>
              <button
                type="button"
                onClick={() => setShowCreate(false)}
                aria-label="Close modal"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            {providers.length === 0 ? (
              <div className="mt-4 space-y-4">
                <p className="text-sm text-amber-200">
                  No payment providers are registered yet. Register a simulated provider before creating transactions.
                </p>
                <Link to="/providers" className="fg-btn-primary">
                  Go to Payment Providers
                </Link>
              </div>
            ) : (
              <form onSubmit={handleCreate} className="mt-4 space-y-4">
                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">Amount</label>
                    <input
                      type="number"
                      step="0.01"
                      min="0.01"
                      required
                      value={amountInput}
                      onChange={(e) => setAmountInput(e.target.value)}
                      className="fg-input"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">Currency</label>
                    <input
                      type="text"
                      required
                      maxLength={3}
                      value={currencyInput}
                      onChange={(e) => setCurrencyInput(e.target.value.toUpperCase())}
                      className="fg-input"
                    />
                  </div>
                </div>

                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">Payment Provider</label>
                  <select
                    required
                    value={providerInput}
                    onChange={(e) => setProviderInput(e.target.value)}
                    className="fg-select w-full"
                  >
                    {providers.map((p) => (
                      <option key={p.code} value={p.code}>
                        {p.code} — {p.name} ({p.status})
                      </option>
                    ))}
                  </select>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">Payer Handle</label>
                    <input
                      type="text"
                      required
                      value={payerInput}
                      onChange={(e) => setPayerInput(e.target.value)}
                      className="fg-input"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">Payee Handle</label>
                    <input
                      type="text"
                      required
                      value={payeeInput}
                      onChange={(e) => setPayeeInput(e.target.value)}
                      className="fg-input"
                    />
                  </div>
                </div>

                <div>
                  <label className="block text-xs font-medium text-slate-300 mb-1">
                    Idempotency-Key (optional)
                  </label>
                  <div className="flex gap-2">
                    <input
                      type="text"
                      placeholder="e.g. fg-idem-abc123"
                      value={idempotencyKeyInput}
                      onChange={(e) => setIdempotencyKeyInput(e.target.value)}
                      className="fg-input flex-1 font-mono text-xs"
                    />
                    <button type="button" onClick={generateKey} className="fg-btn-secondary text-xs">
                      <KeyRound className="h-3.5 w-3.5" /> Generate
                    </button>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3 items-end">
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">
                      Simulation Scenario
                    </label>
                    <select
                      value={scenarioInput}
                      onChange={(e) => setScenarioInput(e.target.value as SimulationScenario)}
                      className="fg-select w-full"
                    >
                      {SCENARIO_OPTIONS.map((sc) => (
                        <option key={sc} value={sc}>
                          {sc}
                        </option>
                      ))}
                    </select>
                  </div>
                  <label className="flex items-center gap-2 text-xs text-slate-300 pb-2.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={autoDispatch}
                      onChange={(e) => setAutoDispatch(e.target.checked)}
                      className="rounded border-slate-600 bg-navy-950 text-sky-500"
                    />
                    Dispatch to provider immediately
                  </label>
                </div>

                <div className="flex justify-end gap-2.5 pt-2">
                  <button
                    type="button"
                    onClick={() => setShowCreate(false)}
                    className="fg-btn-secondary"
                  >
                    Cancel
                  </button>
                  <button type="submit" disabled={creating} className="fg-btn-primary">
                    {creating ? 'Submitting...' : 'Create Transaction'}
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
