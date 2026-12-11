import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import {
  apiGet, completeRequiredEnrollment, exchangeOidcCode, getAccessToken, hasSessionHint,
  loginRequest, logoutRequest, refreshSession, verifyMfa,
} from './api';
import type { LoginOutcome } from './api';
import type { User } from './types';

interface AuthState {
  user: User | null;
  loading: boolean;
  login: (tenantSlug: string, email: string, password: string) => Promise<LoginOutcome>;
  completeMfa: (mfaToken: string, code: string) => Promise<void>;
  completeEnrollment: (mfaToken: string, code: string) => Promise<string[]>;
  completeSso: (code: string) => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthState | undefined>(undefined);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        if (getAccessToken()) {
          try {
            const { data } = await apiGet<User>('/auth/me');
            if (!cancelled) {
              setUser(data);
            }
            return;
          } catch {
            // Access token expired; fall through to cookie refresh.
          }
        }
        if (!hasSessionHint()) {
          return;
        }
        const refreshed = await refreshSession();
        if (!cancelled) {
          setUser(refreshed);
        }
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(async (tenantSlug: string, email: string, password: string) => {
    const outcome = await loginRequest(tenantSlug, email, password);
    if ('user' in outcome) {
      setUser(outcome.user);
    }
    return outcome;
  }, []);

  const completeMfa = useCallback(async (mfaToken: string, code: string) => {
    const authenticated = await verifyMfa(mfaToken, code);
    setUser(authenticated);
  }, []);

  const completeEnrollment = useCallback(async (mfaToken: string, code: string) => {
    const completed = await completeRequiredEnrollment(mfaToken, code);
    setUser(completed.user);
    return completed.recoveryCodes;
  }, []);

  const completeSso = useCallback(async (code: string) => {
    const authenticated = await exchangeOidcCode(code);
    setUser(authenticated);
  }, []);

  const logout = useCallback(async () => {
    await logoutRequest();
    setUser(null);
  }, []);

  const value = useMemo(
    () => ({ user, loading, login, completeMfa, completeEnrollment, completeSso, logout }),
    [user, loading, login, completeMfa, completeEnrollment, completeSso, logout],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return context;
}
