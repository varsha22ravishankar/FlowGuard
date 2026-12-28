import {
  Activity,
  AlertTriangle,
  ArrowLeftRight,
  FileSearch,
  LayoutDashboard,
  LogIn,
  LogOut,
  Menu,
  RotateCcw,
  Scale,
  Server,
  ShieldCheck,
  X,
} from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { Link, NavLink } from 'react-router-dom';
import { useAuth } from '../../modules/auth/AuthContext';
import { monitoringApi } from '../../shared/api/flowguardApi';
import { StatusBadge } from '../../shared/components/StatusBadge';
import { env } from '../../shared/config/env';
import type { HealthStatusResponse } from '../../shared/types/api';

interface AppShellProps {
  children: ReactNode;
}

const NAV_ITEMS = [
  { to: '/', label: 'Overview Dashboard', icon: LayoutDashboard, end: true },
  { to: '/transactions', label: 'Transactions', icon: ArrowLeftRight, end: false },
  { to: '/providers', label: 'Payment Providers', icon: Server, end: false },
  { to: '/recovery', label: 'Recovery Center', icon: RotateCcw, end: false },
  { to: '/reconciliation', label: 'Reconciliation', icon: Scale, end: false },
  { to: '/alerts', label: 'Alerts & Anomalies', icon: AlertTriangle, end: false },
  { to: '/audit-logs', label: 'Audit Logs', icon: FileSearch, end: false },
];

export function AppShell({ children }: AppShellProps) {
  const { user, isAuthenticated, logout } = useAuth();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [health, setHealth] = useState<HealthStatusResponse | null>(null);
  const [healthOffline, setHealthOffline] = useState(false);

  useEffect(() => {
    let active = true;
    monitoringApi
      .getHealth()
      .then((res) => {
        if (active) {
          setHealth(res);
          setHealthOffline(false);
        }
      })
      .catch(() => {
        if (active) {
          setHealthOffline(true);
        }
      });
    return () => {
      active = false;
    };
  }, []);

  const sidebarContent = (
    <div className="flex h-full flex-col justify-between">
      <div>
        <div className="flex items-center justify-between px-4 py-5 border-b border-slate-800/90">
          <Link
            to="/"
            onClick={() => setMobileMenuOpen(false)}
            className="flex items-center gap-3"
          >
            <div className="flex h-9 w-9 items-center justify-center rounded-lg border border-sky-400/40 bg-sky-500/15 text-sky-400">
              <ShieldCheck className="h-5 w-5" aria-hidden="true" />
            </div>
            <div>
              <p className="text-sm font-semibold tracking-tight text-white">{env.appName}</p>
              <p className="text-[11px] text-slate-400">Reliability Console</p>
            </div>
          </Link>
          <button
            type="button"
            onClick={() => setMobileMenuOpen(false)}
            aria-label="Close navigation menu"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-800 hover:text-white lg:hidden"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <nav aria-label="Primary navigation" className="space-y-1 p-3">
          {NAV_ITEMS.map(({ to, label, icon: Icon, end }) => (
            <NavLink
              key={to}
              to={to}
              end={end}
              onClick={() => setMobileMenuOpen(false)}
              className={({ isActive }) =>
                `flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-medium transition-colors ${
                  isActive
                    ? 'border border-sky-500/30 bg-sky-500/15 text-sky-300'
                    : 'border border-transparent text-slate-400 hover:bg-navy-800/80 hover:text-slate-100'
                }`
              }
            >
              <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{label}</span>
            </NavLink>
          ))}
        </nav>
      </div>

      <div className="border-t border-slate-800/90 p-4 space-y-3">
        <div className="rounded-lg border border-slate-800 bg-navy-950/90 p-3">
          <div className="flex items-center justify-between">
            <span className="flex items-center gap-1.5 text-xs font-medium text-slate-300">
              <Activity className="h-3.5 w-3.5 text-sky-400" aria-hidden="true" />
              Backend API
            </span>
            <span
              className={`h-2 w-2 rounded-full ${
                health?.status === 'UP'
                  ? 'bg-emerald-400'
                  : healthOffline
                    ? 'bg-rose-400'
                    : 'bg-amber-400'
              }`}
            />
          </div>
          <p className="mt-1 text-[11px] text-slate-400 truncate">
            {health
              ? `UP · v${health.version} (${health.activeProfiles.join(', ') || 'default'})`
              : healthOffline
                ? 'Offline — start Spring Boot on :8080'
                : 'Checking health...'}
          </p>
        </div>

        <div className="text-[11px] text-slate-500">
          Simulated rails only · No real funds
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-screen bg-navy-950 text-slate-100 flex">
      {/* Desktop Sidebar */}
      <aside className="hidden lg:fixed lg:inset-y-0 lg:flex lg:w-64 lg:flex-col border-r border-slate-800/90 bg-navy-900">
        {sidebarContent}
      </aside>

      {/* Mobile Drawer */}
      {mobileMenuOpen && (
        <div className="fixed inset-0 z-50 flex lg:hidden" role="dialog" aria-modal="true">
          <div
            className="fixed inset-0 bg-black/70 backdrop-blur-sm"
            onClick={() => setMobileMenuOpen(false)}
          />
          <aside className="relative z-10 flex w-72 max-w-[85vw] flex-col border-r border-slate-800 bg-navy-900">
            {sidebarContent}
          </aside>
        </div>
      )}

      {/* Main Content Area */}
      <div className="flex min-w-0 flex-1 flex-col lg:pl-64">
        <header className="sticky top-0 z-30 flex h-16 items-center justify-between gap-4 border-b border-slate-800/90 bg-navy-900/85 px-4 sm:px-6 backdrop-blur">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              aria-label="Open navigation menu"
              className="rounded-lg border border-slate-800 p-2 text-slate-300 hover:bg-slate-800 lg:hidden"
            >
              <Menu className="h-5 w-5" />
            </button>
            <div className="hidden sm:block">
              <p className="text-xs font-medium uppercase tracking-wider text-slate-400">
                Financial Transaction Reliability &amp; Monitoring
              </p>
            </div>
          </div>

          <div className="flex items-center gap-3">
            <span className="hidden md:inline-flex rounded-full border border-slate-800 bg-navy-950 px-2.5 py-1 text-[11px] font-medium text-slate-400">
              {env.appEnv}
            </span>

            {isAuthenticated && user ? (
              <div className="flex items-center gap-3">
                <div className="text-right hidden sm:block">
                  <p className="text-xs font-medium text-slate-100">{user.fullName}</p>
                  <p className="text-[11px] text-slate-400 font-mono">@{user.username}</p>
                </div>
                <StatusBadge value={user.role} />
                <button
                  type="button"
                  onClick={logout}
                  className="fg-btn-secondary px-2.5 py-1.5 text-xs"
                >
                  <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                  <span className="hidden sm:inline">Sign Out</span>
                </button>
              </div>
            ) : (
              <Link to="/login" className="fg-btn-primary px-3 py-1.5 text-xs">
                <LogIn className="h-3.5 w-3.5" aria-hidden="true" />
                Operator Login
              </Link>
            )}
          </div>
        </header>

        <main className="flex-1 p-4 sm:p-6 lg:p-8 max-w-[1600px] w-full mx-auto">
          {children}
        </main>
      </div>
    </div>
  );
}
