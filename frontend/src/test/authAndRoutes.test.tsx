import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../modules/auth/AuthContext';
import { ProtectedRoute } from '../modules/auth/ProtectedRoute';
import { LoginPage } from '../modules/auth/pages/LoginPage';
import { getStoredToken, setStoredToken, UNAUTHORIZED_EVENT } from '../shared/api/axiosClient';
import { authApi } from '../shared/api/flowguardApi';

vi.mock('../shared/api/flowguardApi', () => ({
  authApi: {
    me: vi.fn(),
    login: vi.fn(),
    register: vi.fn(),
  },
}));

describe('FlowGuard Frontend Protected Routes & 401 Auth Handling', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    setStoredToken(null);
  });

  it('redirects unauthenticated visitors from protected routes to /login', async () => {
    render(
      <MemoryRouter initialEntries={['/transactions']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route
              path="/transactions"
              element={
                <ProtectedRoute>
                  <div>Protected Transactions View</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByPlaceholderText('operator@flowguard.local')).toBeInTheDocument();
    });
    expect(screen.queryByText('Protected Transactions View')).not.toBeInTheDocument();
  });

  it('renders protected content for authenticated users and clears state on 401 event', async () => {
    setStoredToken('valid-test-jwt');
    vi.mocked(authApi.me).mockResolvedValueOnce({
      id: '11111111-1111-1111-1111-111111111111',
      username: 'ops.alice',
      email: 'alice@flowguard.local',
      fullName: 'Alice Operator',
      role: 'OPERATOR',
      active: true,
    });

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route
              path="/dashboard"
              element={
                <ProtectedRoute>
                  <div>Live Overview Content</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('Live Overview Content')).toBeInTheDocument();
    });

    // Simulate Axios 401 UNAUTHORIZED response clearing session cleanly
    act(() => {
      window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
    });

    await waitFor(() => {
      expect(screen.getByPlaceholderText('operator@flowguard.local')).toBeInTheDocument();
    });
    expect(getStoredToken()).toBeNull();
  });

  it('public registration form does not offer ADMIN role self-selection', async () => {
    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>,
    );

    fireEvent.click(screen.getByRole('button', { name: /Register Operator/i }));

    expect(screen.getByText(/assigns the/i)).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'ADMIN' })).not.toBeInTheDocument();
  });
});
