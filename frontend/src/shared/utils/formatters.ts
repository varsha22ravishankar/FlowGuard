export function formatAmount(amount: number | undefined | null, currency = 'INR'): string {
  if (amount === undefined || amount === null || Number.isNaN(amount)) {
    return '—';
  }
  try {
    return new Intl.NumberFormat('en-IN', {
      style: 'currency',
      currency,
      minimumFractionDigits: 2,
      maximumFractionDigits: 4,
    }).format(amount);
  } catch {
    return `${amount.toFixed(2)} ${currency}`;
  }
}

export function formatDateTime(iso?: string | null): string {
  if (!iso) {
    return '—';
  }
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return new Intl.DateTimeFormat('en-US', {
    year: 'numeric',
    month: 'short',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  }).format(date);
}

export function formatPercent(ratioOrPercent: number | undefined | null, isRatio = false): string {
  if (ratioOrPercent === undefined || ratioOrPercent === null || Number.isNaN(ratioOrPercent)) {
    return '—';
  }
  const pct = isRatio ? ratioOrPercent * 100 : ratioOrPercent;
  return `${pct.toFixed(2)}%`;
}
