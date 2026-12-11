import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  activateMfa, disableMfa, enrollMfa, getMfaStatus, getOidcConfig, getOidcLinks,
  startOidcLink, unlinkOidc,
} from '../lib/api';
import type { LinkedIdentity, MfaEnrollment, MfaStatus, OidcConfig } from '../lib/types';
import { Card, ErrorBanner, Field, LoadingBlock, PageHeader, StatusBadge } from '../components/ui';

const linkErrorMessages: Record<string, string> = {
  link_required:
    'Your account is not linked to single sign-on yet. Ask an administrator to link it.',
  identity_conflict: 'That provider identity is already linked to a different account.',
  tenant_mismatch: 'That identity provider account belongs to a different tenant.',
  unverified_email: 'The identity provider has not verified your email address.',
  provider_unavailable: 'The identity provider is unavailable. Try again shortly.',
  provider_rejected: 'The identity provider declined the sign-in.',
  invalid_state: 'This sign-in link expired or was already used. Start again.',
  account_disabled: 'This account is not active. Contact your administrator.',
  sign_in_failed: 'Linking failed. Try again or contact your administrator.',
};

export function SecurityPage() {
  const [status, setStatus] = useState<MfaStatus | null>(null);
  const [oidc, setOidc] = useState<OidcConfig | null>(null);
  const [links, setLinks] = useState<LinkedIdentity[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [params, setParams] = useSearchParams();
  const [enrollment, setEnrollment] = useState<MfaEnrollment | null>(null);
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [disableCode, setDisableCode] = useState('');
  const [showDisable, setShowDisable] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [unlinking, setUnlinking] = useState(false);

  async function load() {
    try {
      const [mfa, sso, linked] = await Promise.all([
        getMfaStatus(), getOidcConfig(), getOidcLinks(),
      ]);
      setStatus(mfa.data);
      setOidc(sso.data);
      setLinks(linked.data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to load security settings');
    }
  }

  useEffect(() => {
    load();
  }, []);

  useEffect(() => {
    const linked = params.get('sso_linked');
    const failure = params.get('sso_error');
    if (linked === '1') {
      setNotice('Your account is now linked to single sign-on.');
    } else if (failure) {
      setError(linkErrorMessages[failure] ?? 'Linking single sign-on failed.');
    }
    if (linked || failure) {
      params.delete('sso_linked');
      params.delete('sso_error');
      setParams(params, { replace: true });
    }
  }, [params, setParams]);

  async function linkSso() {
    setError(null);
    setBusy(true);
    try {
      await startOidcLink();
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to start single sign-on linking');
      setBusy(false);
    }
  }

  async function unlinkSso() {
    setError(null);
    setUnlinking(true);
    try {
      await unlinkOidc();
      setLinks([]);
      setNotice('Single sign-on was removed from this account.');
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to unlink single sign-on');
    } finally {
      setUnlinking(false);
    }
  }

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
      {notice && (
        <div className="notice-banner" role="status">
          <span>{notice}</span>
          <button type="button" className="ghost-button" onClick={() => setNotice(null)}>
            Dismiss
          </button>
        </div>
      )}

      {(oidc?.enabled || links.length > 0) && (
        <Card>
          <div className="card-heading">
            <div>
              <p className="eyebrow">Federated sign-in</p>
              <h2>Single sign-on</h2>
            </div>
            <StatusBadge value={links.length > 0 ? 'ACTIVE' : 'PENDING'}
              label={links.length > 0 ? 'Linked' : 'Not linked'} />
          </div>

          {links.length > 0 ? (
            <div className="stack">
              {links.map((link) => (
                <p className="muted" key={link.id}>
                  Linked to <strong>{link.issuer}</strong>
                  {link.email ? ` as ${link.email}` : ''}.
                </p>
              ))}
              <p className="muted small">
                Removing the link keeps this session open and leaves your password in place.
                If an administrator has disabled password sign-in, keep another linked
                administrator first.
              </p>
              <div className="form-actions">
                <button type="button" className="secondary-button" onClick={unlinkSso}
                  disabled={unlinking || busy}>
                  {unlinking ? 'Unlinking…' : 'Unlink single sign-on'}
                </button>
              </div>
            </div>
          ) : (
            <>
              <p className="muted">
                Link this account to {oidc?.providerName ?? 'your identity provider'}. You will be
                asked to sign in there once; after that you can use single sign-on. Your password
                keeps working until an administrator disables it for the tenant.
              </p>
              <div className="form-actions">
                <button type="button" className="secondary-button" onClick={linkSso} disabled={busy}>
                  {busy ? 'Redirecting…' : `Link with ${oidc?.providerName ?? 'single sign-on'}`}
                </button>
              </div>
            </>
          )}
        </Card>
      )}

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
