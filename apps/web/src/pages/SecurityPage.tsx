import { useEffect, useState } from 'react';
import {
  activateMfa, disableMfa, enrollMfa, getMfaStatus,
} from '../lib/api';
import type { MfaEnrollment, MfaStatus } from '../lib/types';
import { Card, ErrorBanner, Field, LoadingBlock, PageHeader, StatusBadge } from '../components/ui';

export function SecurityPage() {
  const [status, setStatus] = useState<MfaStatus | null>(null);
  const [enrollment, setEnrollment] = useState<MfaEnrollment | null>(null);
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [disableCode, setDisableCode] = useState('');
  const [showDisable, setShowDisable] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function load() {
    try {
      const { data } = await getMfaStatus();
      setStatus(data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to load security settings');
    }
  }

  useEffect(() => {
    load();
  }, []);

  async function startEnrollment() {
    setError(null);
    setBusy(true);
    try {
      const { data } = await enrollMfa();
      setEnrollment(data);
      setCode('');
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to start enrollment');
    } finally {
      setBusy(false);
    }
  }

  async function activate(event: React.FormEvent) {
    event.preventDefault();
    setError(null);
    setBusy(true);
    try {
      const { data } = await activateMfa(code.trim());
      setRecoveryCodes(data.recoveryCodes);
      setEnrollment(null);
      setCode('');
      await load();
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to activate two-factor authentication');
    } finally {
      setBusy(false);
    }
  }

  async function disable(event: React.FormEvent) {
    event.preventDefault();
    setError(null);
    setBusy(true);
    try {
      await disableMfa(password, disableCode.trim());
      setPassword('');
      setDisableCode('');
      setShowDisable(false);
      setRecoveryCodes(null);
      await load();
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to disable two-factor authentication');
    } finally {
      setBusy(false);
    }
  }

  if (!status) {
    return <LoadingBlock label="Loading security settings…" />;
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Account protection"
        title="Security"
        description="Protect your account with a time-based one-time password from any standard authenticator app."
      />

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

      <Card>
        <div className="card-heading">
          <div>
            <p className="eyebrow">Second factor</p>
            <h2>Two-factor authentication</h2>
          </div>
          <StatusBadge value={status.enabled ? 'ACTIVE' : 'PENDING'}
            label={status.enabled ? 'Enabled' : 'Not enabled'} />
        </div>

        {status.enabled ? (
          <div className="stack">
            <p className="muted">
              A verification code is required after your password. Recovery codes are single-use;
              keep them somewhere safe.
            </p>
            {!showDisable ? (
              <div className="form-actions">
                <button type="button" className="secondary-button" onClick={() => setShowDisable(true)}>
                  Disable two-factor authentication
                </button>
              </div>
            ) : (
              <form onSubmit={disable} className="form-stack">
                <Field label="Account password">
                  <input type="password" value={password} autoComplete="current-password" required
                    onChange={(event) => setPassword(event.target.value)} />
                </Field>
                <Field label="Authenticator or recovery code">
                  <input value={disableCode} autoComplete="one-time-code" required
                    onChange={(event) => setDisableCode(event.target.value)} />
                </Field>
                <div className="form-actions">
                  <button type="button" className="ghost-button"
                    onClick={() => { setShowDisable(false); setPassword(''); setDisableCode(''); }}>
                    Cancel
                  </button>
                  <button type="submit" className="primary-button" disabled={busy}>
                    {busy ? 'Disabling…' : 'Disable'}
                  </button>
                </div>
              </form>
            )}
          </div>
        ) : (
          <div className="stack">
            <p className="muted">
              Add this account to an authenticator app. Scan the URI or enter the secret manually,
              then confirm with the six-digit code it produces.
            </p>
            {!enrollment ? (
              <div className="form-actions">
                <button type="button" className="primary-button" onClick={startEnrollment} disabled={busy}>
                  {busy ? 'Preparing…' : 'Start enrollment'}
                </button>
              </div>
            ) : (
              <form onSubmit={activate} className="form-stack">
                <Field label="Secret" hint="Treat this value like a password until enrollment completes.">
                  <code className="secret-block">{enrollment.secret}</code>
                </Field>
                <Field label="Authenticator URI" hint="Paste into your authenticator if it supports URI import.">
                  <code className="secret-block">{enrollment.otpauthUri}</code>
                </Field>
                <Field label="Six-digit code">
                  <input value={code} inputMode="numeric" autoComplete="one-time-code" required
                    onChange={(event) => setCode(event.target.value)} />
                </Field>
                <div className="form-actions">
                  <button type="button" className="ghost-button" onClick={() => { setEnrollment(null); setCode(''); }}>
                    Cancel
                  </button>
                  <button type="submit" className="primary-button" disabled={busy}>
                    {busy ? 'Activating…' : 'Activate'}
                  </button>
                </div>
              </form>
            )}
          </div>
        )}
      </Card>

      {recoveryCodes && (
        <Card>
          <div className="card-heading">
            <div>
              <p className="eyebrow">One-time use</p>
              <h2>Recovery codes</h2>
            </div>
          </div>
          <p className="muted">
            Store these now. Each code can be used once if you lose your authenticator. They will
            not be shown again.
          </p>
          <div className="recovery-grid">
            {recoveryCodes.map((recoveryCode) => (
              <code key={recoveryCode}>{recoveryCode}</code>
            ))}
          </div>
        </Card>
      )}
    </div>
  );
}
