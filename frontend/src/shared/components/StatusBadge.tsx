interface StatusBadgeProps {
  value: string;
  size?: 'sm' | 'md';
}

const STYLE_MAP: Record<string, string> = {
  // Positive / healthy
  SUCCESS: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  ACTIVE: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  UP: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  CLOSED: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  SUCCEEDED: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  COMPLETED: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  RESOLVED: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  RESOLVED_SUCCESS: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',
  LOW: 'border-emerald-500/30 bg-emerald-500/15 text-emerald-300',

  // In-progress / informational
  CREATED: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  PROCESSING: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  IN_PROGRESS: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  SCHEDULED: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  ACKNOWLEDGED: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  ADMIN: 'border-sky-500/30 bg-sky-500/15 text-sky-300',
  OPERATOR: 'border-indigo-500/30 bg-indigo-500/15 text-indigo-300',

  // Warning / uncertain / degraded
  PENDING: 'border-amber-500/30 bg-amber-500/15 text-amber-300',
  DEGRADED: 'border-amber-500/30 bg-amber-500/15 text-amber-300',
  HALF_OPEN: 'border-amber-500/30 bg-amber-500/15 text-amber-300',
  RECONCILIATION_REQUIRED: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  COMPLETED_WITH_DISCREPANCIES: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  MEDIUM: 'border-amber-500/30 bg-amber-500/15 text-amber-300',
  TIMEOUT: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  ESCALATED: 'border-orange-500/40 bg-orange-500/15 text-orange-200',

  // Critical / failed / open alert
  FAILED: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  FAILURE: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  DISABLED: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  DOWN: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  OPEN: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  HIGH: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  CRITICAL: 'border-rose-500/60 bg-rose-600/25 text-rose-200',
  RESOLVED_FAILED: 'border-rose-500/30 bg-rose-500/15 text-rose-300',
  MISSING_IN_PROVIDER: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  MISSING_INTERNALLY: 'border-rose-500/40 bg-rose-500/15 text-rose-300',
  AMOUNT_MISMATCH: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  CURRENCY_MISMATCH: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  STATUS_MISMATCH: 'border-amber-500/40 bg-amber-500/15 text-amber-200',
  MULTIPLE_MISMATCHES: 'border-rose-500/50 bg-rose-600/20 text-rose-200',
  FALSE_POSITIVE: 'border-slate-600 bg-slate-800 text-slate-300',
  DISCARDED: 'border-slate-600 bg-slate-800 text-slate-400',
  CANCELLED: 'border-slate-600 bg-slate-800 text-slate-400',
};

export function StatusBadge({ value, size = 'sm' }: StatusBadgeProps) {
  const style = STYLE_MAP[value] ?? 'border-slate-700 bg-slate-800 text-slate-300';
  const sizing = size === 'md' ? 'px-2.5 py-1 text-xs' : 'px-2 py-0.5 text-[11px]';

  return (
    <span
      className={`inline-flex items-center rounded-md border font-mono font-medium tracking-tight ${style} ${sizing}`}
    >
      {value}
    </span>
  );
}
