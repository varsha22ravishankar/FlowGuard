import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './app/layout/AppShell';
import { AuthProvider } from './modules/auth/AuthContext';
import { ProtectedRoute } from './modules/auth/ProtectedRoute';
import { LoginPage } from './modules/auth/pages/LoginPage';
import { AlertsAndAnomaliesPage } from './modules/monitoring/pages/AlertsAndAnomaliesPage';
import { AuditLogsPage } from './modules/monitoring/pages/AuditLogsPage';
import { OverviewDashboardPage } from './modules/monitoring/pages/OverviewDashboardPage';
import { PaymentProvidersPage } from './modules/providers/pages/PaymentProvidersPage';
import { ReconciliationPage } from './modules/reconciliation/pages/ReconciliationPage';
import { RecoveryCenterPage } from './modules/recovery/pages/RecoveryCenterPage';
import { TransactionDetailsPage } from './modules/transactions/pages/TransactionDetailsPage';
import { TransactionsPage } from './modules/transactions/pages/TransactionsPage';

export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route
            path="/*"
            element={
              <ProtectedRoute>
                <AppShell>
                  <Routes>
                    <Route path="/" element={<OverviewDashboardPage />} />
                    <Route path="/transactions" element={<TransactionsPage />} />
                    <Route path="/transactions/:id" element={<TransactionDetailsPage />} />
                    <Route path="/providers" element={<PaymentProvidersPage />} />
                    <Route path="/recovery" element={<RecoveryCenterPage />} />
                    <Route path="/reconciliation" element={<ReconciliationPage />} />
                    <Route path="/alerts" element={<AlertsAndAnomaliesPage />} />
                    <Route path="/audit-logs" element={<AuditLogsPage />} />
                    <Route path="*" element={<Navigate to="/" replace />} />
                  </Routes>
                </AppShell>
              </ProtectedRoute>
            }
          />
        </Routes>
      </AuthProvider>
    </BrowserRouter>
  );
}
