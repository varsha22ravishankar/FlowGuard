import type { ReactNode } from 'react';

interface MetricCardProps {
  label: string;
  value: string | number;
  subtitle?: string;
  icon: ReactNode;
  accent?: 'sky' | 'emerald' | 'rose' | 'amber' | 'slate';
}

const ACCENT_STYLES: Record<NonNullable<MetricCardProps['accent']>, string> = {
  sky: 'text-sky-400 bg-sky-500/10 border-sky-500/20',
  emerald: 'text-emerald-400 bg-emerald-500/10 border-emerald-500/20',
  rose: 'text-rose-400 bg-rose-500/10 border-rose-500/20',
  amber: 'text-amber-400 bg-amber-500/10 border-amber-500/20',
  slate: 'text-slate-300 bg-slate-800 border-slate-700',
};

export function MetricCard({
  label,
  value,
  subtitle,
  icon,
  accent = 'sky',
}: MetricCardProps) {
  return (
    <div className="fg-card p-5 flex items-start justify-between gap-4">
      <div className="min-w-0">
        <p className="text-xs font-medium uppercase tracking-wider text-slate-400">{label}</p>
        <p className="mt-2 text-2xl font-semibold tracking-tight text-white tabular-nums">
          {value}
        </p>
        {subtitle && <p className="mt-1 text-xs text-slate-400 truncate">{subtitle}</p>}
      </div>
      <div className={`rounded-lg border p-2.5 shrink-0 ${ACCENT_STYLES[accent]}`}>{icon}</div>
    </div>
  );
}
