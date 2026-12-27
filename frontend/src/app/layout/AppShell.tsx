import type { ReactNode } from 'react';
import { env } from '../../shared/config/env';

interface AppShellProps {
  children: ReactNode;
}

const MODULES = [
  { name: 'System Health', badge: 'Active', active: true },
  { name: 'Transactions', badge: 'Phase 3', active: false },
  { name: 'Providers', badge: 'Phase 4', active: false },
  { name: 'Recovery Queue', badge: 'Phase 6', active: false },
  { name: 'Reconciliation', badge: 'Phase 7', active: false },
  { name: 'Access Control', badge: 'Phase 8', active: false },
];

export function AppShell({ children }: AppShellProps) {
  return (
    <div className="min-h-screen bg-slate-950 text-slate-100 flex flex-col">
      <header className="border-b border-slate-800 bg-slate-900/80 backdrop-blur">
        <div className="mx-auto max-w-7xl px-6 py-4 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="h-9 w-9 rounded-lg bg-sky-500/15 border border-sky-400/40 flex items-center justify-center font-semibold text-sky-400">
              FG
            </div>
            <div>
              <h1 className="text-base font-semibold tracking-tight text-white">{env.appName}</h1>
              <p className="text-xs text-slate-400">
                Intelligent Financial Transaction Reliability &amp; Monitoring
              </p>
            </div>
          </div>

          <span className="rounded-full border border-slate-700 bg-slate-800 px-3 py-1 text-xs font-medium text-slate-300">
            Env: {env.appEnv}
          </span>
        </div>
      </header>

      <div className="mx-auto w-full max-w-7xl flex-1 grid grid-cols-1 lg:grid-cols-[240px_1fr] gap-6 px-6 py-6">
        <aside className="rounded-xl border border-slate-800 bg-slate-900/60 p-4 h-fit">
          <p className="px-2 pb-2 text-xs font-semibold uppercase tracking-wider text-slate-400">
            Platform Modules
          </p>
          <nav className="space-y-1">
            {MODULES.map((mod) => (
              <div
                key={mod.name}
                className={`flex items-center justify-between rounded-lg px-3 py-2 text-sm ${
                  mod.active
                    ? 'bg-sky-500/15 text-sky-300 border border-sky-500/30 font-medium'
                    : 'text-slate-400'
                }`}
              >
                <span>{mod.name}</span>
                <span
                  className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${
                    mod.active
                      ? 'bg-emerald-500/20 text-emerald-300'
                      : 'bg-slate-800 text-slate-500'
                  }`}
                >
                  {mod.badge}
                </span>
              </div>
            ))}
          </nav>
        </aside>

        <main>{children}</main>
      </div>
    </div>
  );
}
