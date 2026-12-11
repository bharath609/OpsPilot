import { useEffect, useRef, useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../lib/auth';
import { getOidcConfig, startRequiredEnrollment, startOidcLogin } from '../lib/api';
import type { MfaEnrollment, OidcConfig } from '../lib/types';
import { ErrorBanner } from '../components/ui';

const ssoErrorMessages: Record<string, string> = {
  link_required:
    'Your account is not linked to single sign-on yet. Ask an administrator to link it.',
  tenant_mismatch: 'That identity provider account belongs to a different tenant.',
  unverified_email: 'The identity provider has not verified your email address.',
  provider_unavailable: 'The identity provider is unavailable. Try again shortly.',
  provider_rejected: 'The identity provider declined the sign-in.',
  invalid_state: 'This sign-in link expired or was already used. Start again.',
  identity_conflict: 'This account is already linked to a different provider identity.',
  account_disabled: 'This account is not active. Contact your administrator.',
  sign_in_failed: 'Single sign-on could not be completed. Start again or use your password.',
};

function ssoErrorMessage(code: string): string {
  return ssoErrorMessages[code] ?? ssoErrorMessages.sign_in_failed;
}

const demoAccounts = [
  { label: 'Administrator', email: 'admin@acme.test' },
  { label: 'Team lead', email: 'lead@acme.test' },
  { label: 'Agent', email: 'agent@acme.test' },
  { label: 'Employee', email: 'employee@acme.test' },
  { label: 'CAB approver', email: 'approver@acme.test' },
  { label: 'Globex admin', email: 'admin@globex.test', tenant: 'globex' },
];

export function LoginPage() {
  const { user, login, completeMfa, completeEnrollment, completeSso } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [tenant, setTenant] = useState('acme');
  const [email, setEmail] = useState('admin@acme.test');
  const [password, setPassword] = useState('Passw0rd!');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [mfaMode, setMfaMode] = useState<'verify' | 'enroll' | null>(null);
  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const [enrollment, setEnrollment] = useState<MfaEnrollment | null>(null);
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [code, setCode] = useState('');
  const [verifying, setVerifying] = useState(false);
  const [preparing, setPreparing] = useState(false);
  const [finishingEnrollment, setFinishingEnrollment] = useState(false);
  const [sso, setSso] = useState<OidcConfig | null>(null);
  const [ssoBusy, setSsoBusy] = useState(false);
  const ssoStarted = useRef(false);

  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const ssoError = params.get('sso_error');
    const ssoCode = params.get('sso_code');
    if (ssoError) {
      setError(ssoErrorMessage(ssoError));
      params.delete('sso_error');
      const query = params.toString();
      window.history.replaceState({}, '',
        window.location.pathname + (query ? `?${query}` : ''));
    }
    if (ssoCode) {
      window.history.replaceState({}, '', window.location.pathname);
      if (ssoStarted.current) {
        return;
      }
      ssoStarted.current = true;
      setSsoBusy(true);
      completeSso(ssoCode)
        .then(() => navigate('/', { replace: true }))
        .catch((ex) => setError(ex instanceof Error
          ? ex.message : 'Unable to complete single sign-on'))
        .finally(() => setSsoBusy(false));
      return;
    }
    getOidcConfig()
      .then(({ data }) => setSso(data))
      .catch(() => setSso(null));
  }, [completeSso, navigate]);

  if (user && !recoveryCodes && !finishingEnrollment) {
    const from = (location.state as { from?: string } | null)?.from ?? '/';
    return <Navigate to={from} replace />;
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const outcome = await login(tenant.trim(), email.trim(), password);
      if ('mfaRequired' in outcome) {
        setMfaMode('verify');
        setMfaToken(outcome.mfaToken);
        setCode('');
        return;
      }
      if ('mfaEnrollmentRequired' in outcome) {
        setMfaMode('enroll');
        setMfaToken(outcome.mfaToken);
        setEnrollment(null);
        setCode('');
        return;
      }
      const from = (location.state as { from?: string } | null)?.from ?? '/';
      navigate(from, { replace: true });
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to sign in');
    } finally {
      setSubmitting(false);
    }
  }

  async function beginEnrollment() {
    if (!mfaToken) {
      return;
    }
    setError(null);
    setPreparing(true);
    try {
      const { data } = await startRequiredEnrollment(mfaToken);
      setEnrollment(data);
      setCode('');
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to start authenticator setup');
    } finally {
      setPreparing(false);
    }
  }

  async function submitMfa(event: React.FormEvent) {
    event.preventDefault();
    if (!mfaToken) {
      return;
    }
    setError(null);
    setVerifying(true);
    try {
      await completeMfa(mfaToken, code.trim());
      const from = (location.state as { from?: string } | null)?.from ?? '/';
      navigate(from, { replace: true });
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to verify the code');
    } finally {
      setVerifying(false);
    }
  }

  async function submitEnrollment(event: React.FormEvent) {
    event.preventDefault();
    if (!mfaToken) {
      return;
    }
    setError(null);
    setVerifying(true);
    setFinishingEnrollment(true);
    try {
      const codes = await completeEnrollment(mfaToken, code.trim());
      setRecoveryCodes(codes);
      setEnrollment(null);
      setMfaMode(null);
      setMfaToken(null);
      setCode('');
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to complete authenticator setup');
    } finally {
      setVerifying(false);
      setFinishingEnrollment(false);
    }
  }

  function resetChallenge() {
    setMfaMode(null);
    setMfaToken(null);
    setEnrollment(null);
    setCode('');
    setError(null);
  }

  function finishEnrollment() {
    const from = (location.state as { from?: string } | null)?.from ?? '/';
    navigate(from, { replace: true });
  }

  return (
    <div className="login-shell">
      <section className="login-marketing">
        <div className="brand brand-large">
          <span className="brand-mark">OP</span>
          <div>
            <strong>OpsPilot</strong>
            <span>Enterprise service management</span>
          </div>
        </div>
        <h1>Resolve incidents.<br />Deliver services.<br />Prove every change.</h1>
        <p>
          A tenant-aware ITSM workspace for incidents, requests, SLA governance, assets,
          changes, and an audit trail you can verify.
        </p>
        <ul className="feature-list">
          <li>Impact × urgency priority matrix</li>
          <li>Business-calendar SLA clocks</li>
          <li>Hash-chained audit evidence</li>
          <li>Transactional outbox events</li>
        </ul>
        <div className="tenant-pill">
          <span className="dot dot-green" /> Local demo environment
        </div>
      </section>

      <section className="login-panel">
        <div className="login-card">
          <p className="eyebrow">Sign in</p>
          <h2>Welcome back</h2>
          <p className="muted">Use a demo account to explore the workspace.</p>
          {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}
          {recoveryCodes ? (
            <div className="form-stack">
              <p className="muted">
                Your organisation requires two-factor authentication. Setup is complete —
                store these single-use recovery codes somewhere safe. They will not be shown again.
              </p>
              <div className="recovery-grid">
                {recoveryCodes.map((recoveryCode) => (
                  <code key={recoveryCode}>{recoveryCode}</code>
                ))}
              </div>
              <button type="button" className="primary-button full" onClick={finishEnrollment}>
                Continue to workspace
              </button>
            </div>
          ) : mfaMode === 'verify' ? (
            <form onSubmit={submitMfa} className="form-stack">
              <p className="muted">
                Enter the six-digit code from your authenticator app, or a recovery code.
              </p>
              <label className="field">
                <span className="field-label">Verification code</span>
                <input value={code} onChange={(event) => setCode(event.target.value)}
                  inputMode="numeric" autoComplete="one-time-code" autoFocus required />
              </label>
              <button type="submit" className="primary-button full" disabled={verifying}>
                {verifying ? 'Verifying…' : 'Verify and sign in'}
              </button>
              <button type="button" className="ghost-button full" onClick={resetChallenge}>
                Back
              </button>
            </form>
          ) : mfaMode === 'enroll' ? (
            enrollment ? (
              <form onSubmit={submitEnrollment} className="form-stack">
                <p className="muted">
                  Add this account to an authenticator app, then confirm with the six-digit code
                  it produces.
                </p>
                <label className="field">
                  <span className="field-label">Secret</span>
                  <code className="secret-block">{enrollment.secret}</code>
                </label>
                <label className="field">
                  <span className="field-label">Authenticator URI</span>
                  <code className="secret-block">{enrollment.otpauthUri}</code>
                </label>
                <label className="field">
                  <span className="field-label">Six-digit code</span>
                  <input value={code} onChange={(event) => setCode(event.target.value)}
                    inputMode="numeric" autoComplete="one-time-code" autoFocus required />
                </label>
                <button type="submit" className="primary-button full" disabled={verifying}>
                  {verifying ? 'Activating…' : 'Activate and sign in'}
                </button>
                <button type="button" className="ghost-button full" onClick={resetChallenge}>
                  Back
                </button>
              </form>
            ) : (
              <div className="form-stack">
                <p className="muted">
                  Your organisation requires two-factor authentication for every account.
                  Set up an authenticator app to continue.
                </p>
                <button type="button" className="primary-button full"
                  onClick={beginEnrollment} disabled={preparing}>
                  {preparing ? 'Preparing…' : 'Set up authenticator'}
                </button>
                <button type="button" className="ghost-button full" onClick={resetChallenge}>
                  Back
                </button>
              </div>
            )
          ) : (
            <form onSubmit={submit} className="form-stack">
              <label className="field">
                <span className="field-label">Tenant</span>
                <input value={tenant} onChange={(event) => setTenant(event.target.value)}
                  autoComplete="organization" placeholder="acme" required />
              </label>
              <label className="field">
                <span className="field-label">Email</span>
                <input type="email" value={email} onChange={(event) => setEmail(event.target.value)}
                  autoComplete="username" required />
              </label>
              <label className="field">
                <span className="field-label">Password</span>
                <input type="password" value={password} onChange={(event) => setPassword(event.target.value)}
                  autoComplete="current-password" required />
              </label>
              <button type="submit" className="primary-button full" disabled={submitting}>
                {submitting ? 'Signing in…' : 'Sign in'}
              </button>
              {sso?.enabled && (
                <>
                  <div className="login-divider"><span>or</span></div>
                  <button type="button" className="secondary-button full" disabled={ssoBusy}
                    onClick={() => startOidcLogin(tenant.trim())}>
                    {ssoBusy ? 'Completing sign-in…'
                      : `Continue with ${sso.providerName ?? 'single sign-on'}`}
                  </button>
                </>
              )}
            </form>
          )}

          {!mfaMode && !recoveryCodes && (
            <div className="demo-accounts">
              <p className="eyebrow">Demo accounts · password Passw0rd!</p>
              <div className="demo-grid">
                {demoAccounts.map((account) => (
                  <button key={account.email} type="button" className="demo-chip"
                    onClick={() => {
                      setTenant(account.tenant ?? 'acme');
                      setEmail(account.email);
                      setPassword('Passw0rd!');
                      resetChallenge();
                    }}>
                    <strong>{account.label}</strong>
                    <span>{account.email}</span>
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
