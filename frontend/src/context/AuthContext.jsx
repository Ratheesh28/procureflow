import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import * as authApi from '../api/auth.js';
import { clearCsrf, setSessionExpiredHandler } from '../api/client.js';

const AuthContext = createContext(null);

// status: 'loading' (asking the backend), 'anonymous', 'authenticated', 'unreachable'
export function AuthProvider({ children }) {
  const [state, setState] = useState({ status: 'loading', user: null, notice: null });

  const [attempt, setAttempt] = useState(0);

  // Browser refresh: the session cookie is still there, so ask the backend who we are.
  useEffect(() => {
    const controller = new AbortController();
    authApi.currentUser(controller.signal).then(
      (user) => setState({ status: user ? 'authenticated' : 'anonymous', user, notice: null }),
      (error) => {
        if (error?.name !== 'AbortError') setState({ status: 'unreachable', user: null, notice: error.message });
      },
    );
    return () => controller.abort();
  }, [attempt]);

  // Any authenticated call that gets 401 ends the local state and returns to the login page.
  useEffect(() => {
    setSessionExpiredHandler(() => {
      clearCsrf();
      setState((old) =>
        old.status === 'authenticated'
          ? { status: 'anonymous', user: null, notice: 'Your session has ended. Please sign in again.' }
          : old);
    });
    return () => setSessionExpiredHandler(null);
  }, []);

  const login = useCallback(async (email, password) => {
    const user = await authApi.login(email, password);
    setState({ status: 'authenticated', user, notice: null });
    return user;
  }, []);

  const logout = useCallback(async () => {
    try {
      await authApi.logout();
    } finally {
      setState({ status: 'anonymous', user: null, notice: null });
    }
  }, []);

  const retry = useCallback(() => {
    setState({ status: 'loading', user: null, notice: null });
    setAttempt((n) => n + 1);
  }, []);

  const value = useMemo(() => ({ ...state, login, logout, retry }), [state, login, logout, retry]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

// eslint-disable-next-line react-refresh/only-export-components
export function useAuth() {
  const value = useContext(AuthContext);
  if (!value) throw new Error('useAuth must be used inside AuthProvider');
  return value;
}
