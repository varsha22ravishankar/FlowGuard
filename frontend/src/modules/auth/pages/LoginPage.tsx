import { ArrowRight, LogIn, ShieldCheck, UserPlus } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { extractErrorMessage } from '../../../shared/api/axiosClient';
import { ErrorBanner, SuccessBanner } from '../../../shared/components/StateFeedback';
import { StatusBadge } from '../../../shared/components/StatusBadge';
import type { UserRole } from '../../../shared/types/api';
import { useAuth } from '../AuthContext';

export function LoginPage() {
  const { user, isAuthenticated, login, register, logout } = useAuth();
  const navigate = useNavigate();

  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [usernameOrEmail, setUsernameOrEmail] = useState('');
  const [password, setPassword] = useState('');
  const [email, setEmail] = useState('');
  const [fullName, setFullName] = useState('');
  const [role, setRole] = useState<UserRole>('OPERATOR');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    setSuccess(null);
    try {
      if (mode === 'login') {
        await login(usernameOrEmail, password);
        navigate('/');
      } else {
        await register({
          username: usernameOrEmail,
          email,
          password,
          fullName,
          role,
        });
        setSuccess('Operator account registered and authenticated.');
        navigate('/');
      }
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-navy-950 flex flex-col items-center justify-center p-4">
      <div className="w-full max-w-md space-y-6">
        <div className="text-center">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-xl border border-sky-400/40 bg-sky-500/15 text-sky-400">
            <ShieldCheck className="h-6 w-6" />
          </div>
          <h1 className="mt-4 text-2xl font-semibold tracking-tight text-white">FlowGuard</h1>
          <p className="mt-1 text-sm text-slate-400">
            Financial Transaction Reliability &amp; Monitoring Console
          </p>
        </div>

        {isAuthenticated && user ? (
          <div className="fg-card p-6 space-y-4">
            <div className="flex items-center justify-between">
              <div>
                <p className="text-sm font-semibold text-white">{user.fullName}</p>
                <p className="text-xs font-mono text-slate-400">
                  @{user.username} · {user.email}
                </p>
              </div>
              <StatusBadge value={user.role} size="md" />
            </div>
            <div className="flex gap-2.5 pt-2">
              <Link to="/" className="fg-btn-primary flex-1">
                Go to Dashboard <ArrowRight className="h-4 w-4" />
              </Link>
              <button type="button" onClick={logout} className="fg-btn-secondary">
                Sign Out
              </button>
            </div>
          </div>
        ) : (
          <div className="fg-card p-6 space-y-5">
            <div className="grid grid-cols-2 rounded-lg border border-slate-800 bg-navy-950 p-1">
              <button
                type="button"
                onClick={() => {
                  setMode('login');
                  setError(null);
                }}
                className={`rounded-md py-2 text-xs font-medium transition-colors ${
                  mode === 'login' ? 'bg-sky-600 text-white' : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                Sign In
              </button>
              <button
                type="button"
                onClick={() => {
                  setMode('register');
                  setError(null);
                }}
                className={`rounded-md py-2 text-xs font-medium transition-colors ${
                  mode === 'register'
                    ? 'bg-sky-600 text-white'
                    : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                Register Operator
              </button>
            </div>

            {error && <ErrorBanner message={error} />}
            {success && <SuccessBanner message={success} />}

            <form onSubmit={handleSubmit} className="space-y-4">
              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">
                  {mode === 'login' ? 'Username or Email' : 'Username'}
                </label>
                <input
                  type="text"
                  required
                  value={usernameOrEmail}
                  onChange={(e) => setUsernameOrEmail(e.target.value)}
                  placeholder={mode === 'login' ? 'operator@flowguard.local' : 'ops.alice'}
                  className="fg-input"
                />
              </div>

              {mode === 'register' && (
                <>
                  <div>
                    <label className="block text-xs font-medium text-slate-300 mb-1">Email</label>
                    <input
                      type="email"
                      required
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                      placeholder="alice@flowguard.local"
                      className="fg-input"
                    />
                  </div>
                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block text-xs font-medium text-slate-300 mb-1">
                        Full Name
                      </label>
                      <input
                        type="text"
                        required
                        value={fullName}
                        onChange={(e) => setFullName(e.target.value)}
                        placeholder="Alice Operator"
                        className="fg-input"
                      />
                    </div>
                    <div>
                      <label className="block text-xs font-medium text-slate-300 mb-1">Role</label>
                      <select
                        value={role}
                        onChange={(e) => setRole(e.target.value as UserRole)}
                        className="fg-select w-full"
                      >
                        <option value="OPERATOR">OPERATOR</option>
                        <option value="ADMIN">ADMIN</option>
                      </select>
                    </div>
                  </div>
                </>
              )}

              <div>
                <label className="block text-xs font-medium text-slate-300 mb-1">Password</label>
                <input
                  type="password"
                  required
                  minLength={mode === 'register' ? 8 : 1}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••"
                  className="fg-input"
                />
              </div>

              <button type="submit" disabled={submitting} className="fg-btn-primary w-full">
                {mode === 'login' ? (
                  <>
                    <LogIn className="h-4 w-4" /> {submitting ? 'Signing In...' : 'Sign In'}
                  </>
                ) : (
                  <>
                    <UserPlus className="h-4 w-4" />{' '}
                    {submitting ? 'Creating Account...' : 'Create Operator Account'}
                  </>
                )}
              </button>
            </form>

            <div className="border-t border-slate-800 pt-4 text-center">
              <Link to="/" className="text-xs text-slate-400 hover:text-sky-300">
                Continue to Operations Console →
              </Link>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
