import { useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../lib/auth';
import { ErrorBanner } from '../components/ui';

const demoAccounts = [
  { label: 'Administrator', email: 'admin@acme.test' },
  { label: 'Team lead', email: 'lead@acme.test' },
  { label: 'Agent', email: 'agent@acme.test' },
  { label: 'Employee', email: 'employee@acme.test' },
  { label: 'CAB approver', email: 'approver@acme.test' },
  { label: 'Globex admin', email: 'admin@globex.test', tenant: 'globex' },
];

export function LoginPage() {
  const { user, login, completeMfa } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [tenant, setTenant] = useState('acme');
  const [email, setEmail] = useState('admin@acme.test');
  const [password, setPassword] = useState('Passw0rd!');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const [code, setCode] = useState('');
  const [verifying, setVerifying] = useState(false);

  if (user) {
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
        setMfaToken(outcome.mfaToken);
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
          {mfaToken ? (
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
              <button type="button" className="ghost-button full"
                onClick={() => { setMfaToken(null); setCode(''); setError(null); }}>
                Back
              </button>
            </form>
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
            </form>
          )}

          <div className="demo-accounts">
            <p className="eyebrow">Demo accounts · password Passw0rd!</p>
            <div className="demo-grid">
              {demoAccounts.map((account) => (
                <button key={account.email} type="button" className="demo-chip"
                  onClick={() => {
                    setTenant(account.tenant ?? 'acme');
                    setEmail(account.email);
                    setPassword('Passw0rd!');
                    setMfaToken(null);
                    setCode('');
                    setError(null);
                  }}>
                  <strong>{account.label}</strong>
                  <span>{account.email}</span>
                </button>
              ))}
            </div>
          </div>
        </div>
      </section>
    </div>
  );
}
