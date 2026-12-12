import { useEffect, useMemo, useState } from 'react';
import { apiGet, apiPost, apiPostWithStepUp, apiPut, can, getMfaStatus, stepUp } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDay } from '../lib/format';
import type { AdminUser, MfaStatus, TeamView, TenantView } from '../lib/types';
import {
  Avatar, Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader,
  StatCard, StatusBadge,
} from '../components/ui';

type Tab = 'users' | 'teams' | 'tenant';

const availableRoles = ['EMPLOYEE', 'AGENT', 'LEAD', 'APPROVER', 'ADMIN'];

export function AdminPage() {
  const { user } = useAuth();
  const [tab, setTab] = useState<Tab>('users');
  const [users, setUsers] = useState<AdminUser[] | null>(null);
  const [teams, setTeams] = useState<TeamView[]>([]);
  const [tenant, setTenant] = useState<TenantView | null>(null);
  const [mfaStatus, setMfaStatus] = useState<MfaStatus | null>(null);
  const [savingPolicy, setSavingPolicy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [userOpen, setUserOpen] = useState(false);
  const [userForm, setUserForm] = useState({
    email: '', displayName: '', password: '', roles: ['EMPLOYEE'] as string[],
  });
  const [userFormError, setUserFormError] = useState<string | null>(null);
  const [savingUser, setSavingUser] = useState(false);

  const [teamOpen, setTeamOpen] = useState(false);
  const [teamForm, setTeamForm] = useState({ name: '', leadId: '' });
  const [teamFormError, setTeamFormError] = useState<string | null>(null);
  const [savingTeam, setSavingTeam] = useState(false);

  const [memberTeam, setMemberTeam] = useState<TeamView | null>(null);
  const [members, setMembers] = useState<AdminUser[]>([]);
  const [memberId, setMemberId] = useState('');
  const [memberError, setMemberError] = useState<string | null>(null);
  const [resettingMfa, setResettingMfa] = useState<string | null>(null);
  const [ssoMode, setSsoMode] = useState<TenantView['ssoMode']>('DISABLED');
  const [ssoRole, setSsoRole] = useState('EMPLOYEE');
  const [ssoEmailDomain, setSsoEmailDomain] = useState('');
  const [ssoPasswordLogin, setSsoPasswordLogin] = useState(true);
  const [savingSso, setSavingSso] = useState(false);
  const [stepUpSecret, setStepUpSecret] = useState('');

  const isAdmin = user?.roles.includes('ADMIN') ?? false;
  const manageTeams = can(user, 'team:manage');

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      apiGet<AdminUser[]>('/users').then((result) => result.data),
      apiGet<TeamView[]>('/teams').then((result) => result.data),
      apiGet<TenantView>('/tenant').then((result) => result.data),
      getMfaStatus().then((result) => result.data),
    ]).then(([userList, teamList, tenantView, status]) => {
      if (!cancelled) {
        setUsers(userList);
        setTeams(teamList);
        setTenant(tenantView);
        setMfaStatus(status);
      }
    }).catch((ex) => {
      if (!cancelled) {
        setError(ex instanceof Error ? ex.message : 'Unable to load administration data');
      }
    });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    if (tenant) {
      setSsoMode(tenant.ssoMode);
      setSsoRole(tenant.ssoDefaultRole);
      setSsoEmailDomain(tenant.ssoEmailDomain ?? '');
      setSsoPasswordLogin(tenant.passwordLoginEnabled);
    }
  }, [tenant]);

  const roleCounts = useMemo(() => {
    const counts: Record<string, number> = {};
    for (const candidate of users ?? []) {
      for (const role of candidate.roles) {
        counts[role] = (counts[role] ?? 0) + 1;
      }
    }
    return counts;
  }, [users]);

  function toggleRole(role: string) {
    setUserForm((current) => ({
      ...current,
      roles: current.roles.includes(role)
        ? current.roles.filter((value) => value !== role)
        : [...current.roles, role],
    }));
  }

  async function createUser(event: React.FormEvent) {
    event.preventDefault();
    setUserFormError(null);
    if (userForm.roles.length === 0) {
      setUserFormError('Select at least one role.');
      return;
    }
    setSavingUser(true);
    try {
      const { data } = await apiPost<AdminUser>('/users', userForm);
      setUsers((current) => current ? [...current, data] : [data]);
      setUserOpen(false);
      setUserForm({ email: '', displayName: '', password: '', roles: ['EMPLOYEE'] });
    } catch (ex) {
      setUserFormError(ex instanceof Error ? ex.message : 'Unable to create user');
    } finally {
      setSavingUser(false);
    }
  }

  async function createTeam(event: React.FormEvent) {
    event.preventDefault();
    setTeamFormError(null);
    setSavingTeam(true);
    try {
      const { data } = await apiPost<TeamView>('/teams', {
        name: teamForm.name,
        leadId: teamForm.leadId || null,
      });
      setTeams((current) => [...current, data]);
      setTeamOpen(false);
      setTeamForm({ name: '', leadId: '' });
    } catch (ex) {
      setTeamFormError(ex instanceof Error ? ex.message : 'Unable to create team');
    } finally {
      setSavingTeam(false);
    }
  }

  async function openMembers(team: TeamView) {
    setMemberTeam(team);
    setMemberError(null);
    setMemberId('');
    try {
      const { data } = await apiGet<AdminUser[]>(`/teams/${team.id}/members`);
      setMembers(data);
    } catch (ex) {
      setMemberError(ex instanceof Error ? ex.message : 'Unable to load team members');
    }
  }

  async function addMember(event: React.FormEvent) {
    event.preventDefault();
    if (!memberTeam || !memberId) {
      return;
    }
    setMemberError(null);
    try {
      const { data } = await apiPost<AdminUser[]>(`/teams/${memberTeam.id}/members`,
        { userId: memberId });
      setMembers(data);
      setMemberId('');
      setTeams((current) => current.map((team) => (
        team.id === memberTeam.id ? { ...team, memberCount: data.length } : team
      )));
    } catch (ex) {
      setMemberError(ex instanceof Error ? ex.message : 'Unable to add team member');
    }
  }

  async function resetMfa(candidate: AdminUser) {
    const confirmed = window.confirm(
      `Reset two-factor authentication for ${candidate.displayName}? `
      + 'Their authenticator and unused recovery codes will stop working.',
    );
    if (!confirmed) {
      return;
    }
    const token = await confirmSensitiveAction();
    if (!token) {
      return;
    }
    setResettingMfa(candidate.id);
    setError(null);
    try {
      await apiPostWithStepUp<void>(`/users/${candidate.id}/mfa/reset`, null, token);
      setUsers((current) => current?.map((row) => (
        row.id === candidate.id ? { ...row, mfaEnabled: false } : row
      )) ?? current);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to reset two-factor authentication');
    } finally {
      setResettingMfa(null);
    }
  }

  async function updateMfaPolicy(requireMfa: boolean) {
    if (!tenant) {
      return;
    }
    const confirmed = window.confirm(requireMfa
      ? 'Require every account in this tenant to use an authenticator app? Users without MFA will set it up at their next sign-in.'
      : 'Stop requiring two-factor authentication for this tenant? User-level MFA settings stay unchanged.');
    if (!confirmed) {
      return;
    }
    const token = await confirmSensitiveAction();
    if (!token) {
      return;
    }
    setSavingPolicy(true);
    setError(null);
    try {
      const { data } = await apiPut<TenantView>('/tenant/mfa-policy', { requireMfa }, token);
      setTenant(data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to update the MFA policy');
    } finally {
      setSavingPolicy(false);
    }
  }

  async function saveSsoPolicy(event: React.FormEvent) {
    event.preventDefault();
    const token = await confirmSensitiveAction();
    if (!token) {
      return;
    }
    setSavingSso(true);
    setError(null);
    try {
      const { data } = await apiPut<TenantView>('/tenant/sso-policy', {
        mode: ssoMode,
        defaultRole: ssoRole,
        passwordLoginEnabled: ssoPasswordLogin,
        emailDomain: ssoEmailDomain.trim() ? ssoEmailDomain.trim() : null,
      }, token);
      setTenant(data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to update the SSO policy');
    } finally {
      setSavingSso(false);
    }
  }

  async function confirmSensitiveAction(): Promise<string | null> {
    if (!stepUpSecret.trim()) {
      setError('Confirm your password or authenticator code before changing security settings.');
      return null;
    }
    try {
      const { data } = await stepUp(stepUpSecret.trim());
      setStepUpSecret('');
      return data.stepUpToken;
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to confirm your identity');
      return null;
    }
  }

  if (!users) {
    return error
      ? <ErrorBanner message={error} onDismiss={() => setError(null)} />
      : <LoadingBlock label="Loading administration…" />;
  }

  return (
    <div className="stack">
      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}
      <PageHeader
        eyebrow="Tenant configuration"
        title="Administration"
        description="Users, role assignments, and service teams for this tenant. Tenant identity always comes from your access token."
        actions={(
          <div className="segmented">
            <button type="button" className={tab === 'users' ? 'active' : ''}
              onClick={() => setTab('users')}>Users</button>
            <button type="button" className={tab === 'teams' ? 'active' : ''}
              onClick={() => setTab('teams')}>Teams</button>
            <button type="button" className={tab === 'tenant' ? 'active' : ''}
              onClick={() => setTab('tenant')}>Tenant</button>
          </div>
        )}
      />

      <div className="stat-grid">
        <StatCard label="Users" value={users.length} tone="accent" />
        <StatCard label="Teams" value={teams.length} />
        <StatCard label="Agents" value={roleCounts.AGENT ?? 0} />
        <StatCard label="Administrators" value={roleCounts.ADMIN ?? 0}
          tone={(roleCounts.ADMIN ?? 0) > 0 ? 'success' : 'warning'} />
      </div>

      {tab === 'users' && (
        <Card className="flush-card">
          <div className="card-heading padded">
            <div>
              <p className="eyebrow">Directory</p>
              <h2>Tenant users</h2>
            </div>
            {isAdmin && (
              <button type="button" className="primary-button" onClick={() => setUserOpen(true)}>
                Invite user
              </button>
            )}
          </div>
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr><th>User</th><th>Email</th><th>Roles</th><th>MFA</th><th>Status</th></tr>
              </thead>
              <tbody>
                {users.map((candidate) => (
                  <tr key={candidate.id}>
                    <td>
                      <div className="person-cell">
                        <Avatar name={candidate.displayName} size="sm" />
                        <strong>{candidate.displayName}</strong>
                      </div>
                    </td>
                    <td className="muted">{candidate.email}</td>
                    <td>
                      <div className="badge-row">
                        {candidate.roles.map((role) => (
                          <span key={role} className="badge badge-neutral">{role}</span>
                        ))}
                      </div>
                    </td>
                    <td>
                      <div className="badge-row">
                        <span className={`badge ${candidate.mfaEnabled ? 'badge-success' : 'badge-neutral'}`}>
                          {candidate.mfaEnabled ? 'Enabled' : 'Off'}
                        </span>
                        {isAdmin && candidate.mfaEnabled && (
                          <button type="button" className="ghost-button compact"
                            disabled={resettingMfa === candidate.id}
                            onClick={() => resetMfa(candidate)}>
                            {resettingMfa === candidate.id ? 'Resetting…' : 'Reset'}
                          </button>
                        )}
                      </div>
                    </td>
                    <td><StatusBadge value={candidate.status} label={candidate.status === 'ACTIVE' ? 'Active' : candidate.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      {tab === 'teams' && (
        <Card className="flush-card">
          <div className="card-heading padded">
            <div>
              <p className="eyebrow">Service organisation</p>
              <h2>Teams</h2>
            </div>
            {manageTeams && (
              <button type="button" className="primary-button" onClick={() => setTeamOpen(true)}>
                Create team
              </button>
            )}
          </div>
          {teams.length === 0 ? (
            <EmptyState title="No teams yet" body="Create a team to route assignments." />
          ) : (
            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr><th>Team</th><th>Lead</th><th>Members</th><th></th></tr>
                </thead>
                <tbody>
                  {teams.map((team) => (
                    <tr key={team.id}>
                      <td><strong>{team.name}</strong></td>
                      <td className="muted">
                        {users.find((candidate) => candidate.id === team.leadId)?.displayName ?? '—'}
                      </td>
                      <td>{team.memberCount}</td>
                      <td className="right">
                        <button type="button" className="secondary-button compact"
                          onClick={() => openMembers(team)}>Manage members</button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      )}

      {tab === 'tenant' && tenant && (
        <Card>
          <div className="card-heading">
            <div>
              <p className="eyebrow">Isolation boundary</p>
              <h2>{tenant.name}</h2>
            </div>
            <StatusBadge value={tenant.status} label={tenant.status} />
          </div>
          <div className="meta-grid">
            <div><span>Tenant slug</span><strong className="mono">{tenant.slug}</strong></div>
            <div><span>Plan</span><strong>{tenant.plan}</strong></div>
            <div><span>Tenant id</span><strong className="mono small">{tenant.id}</strong></div>
            <div><span>Users</span><strong>{users.length}</strong></div>
            <div><span>Teams</span><strong>{teams.length}</strong></div>
            <div><span>Today</span><strong>{formatDay(new Date().toISOString())}</strong></div>
          </div>
          {isAdmin && (
            <div className="form-stack">
              <Field label="Confirm sensitive changes">
                <input type="password" value={stepUpSecret}
                  onChange={(event) => setStepUpSecret(event.target.value)}
                  placeholder="Password or authenticator code"
                  autoComplete="current-password" />
              </Field>
              <p className="muted small">
                Required before changing tenant security policies or resetting another account's
                MFA. With MFA enabled, enter an authenticator or recovery code instead of the
                password. Accounts created by single sign-on have no local password; enable
                two-factor authentication on the Security page to confirm sensitive changes.
                The confirmation is used once and expires after five minutes.
              </p>
            </div>
          )}
          <div className="policy-row">
            <div>
              <p className="eyebrow">Second factor</p>
              <h3>Require two-factor authentication</h3>
              <p className="muted small">
                Every account must use an authenticator app. Users without one enroll at their
                next sign-in; existing sessions end at token refresh.
              </p>
            </div>
            <div className="policy-actions">
              <span className={`badge ${tenant.requireMfa ? 'badge-success' : 'badge-neutral'}`}>
                {tenant.requireMfa ? 'Required' : 'Not required'}
              </span>
              {isAdmin && (
                <button type="button"
                  className={tenant.requireMfa ? 'ghost-button compact' : 'secondary-button compact'}
                  disabled={savingPolicy || (!tenant.requireMfa && !mfaStatus?.enabled)}
                  title={!tenant.requireMfa && !mfaStatus?.enabled
                    ? 'Enable MFA on your own account first' : undefined}
                  onClick={() => updateMfaPolicy(!tenant.requireMfa)}>
                  {savingPolicy ? 'Saving…' : tenant.requireMfa ? 'Stop requiring' : 'Require MFA'}
                </button>
              )}
            </div>
          </div>
          {isAdmin && !tenant.requireMfa && !mfaStatus?.enabled && (
            <p className="muted small">
              Enable MFA on your own account before requiring it for the tenant, so you do not
              lock yourself out.
            </p>
          )}
          <div className="policy-row">
            <div>
              <p className="eyebrow">Identity federation</p>
              <h3>Single sign-on</h3>
              <p className="muted small">
                Link accounts to an OpenID Connect provider. Auto-provisioning creates users with
                the default role; link-only requires an existing federated identity.
              </p>
            </div>
            <div className="policy-actions">
              <span className="badge badge-neutral">{tenant.ssoMode}</span>
              <span className={`badge ${tenant.passwordLoginEnabled ? 'badge-neutral' : 'badge-success'}`}>
                {tenant.passwordLoginEnabled ? 'Passwords on' : 'Passwords off'}
              </span>
            </div>
          </div>
          {isAdmin && (
            <form onSubmit={saveSsoPolicy} className="form-stack">
              <Field label="SSO mode">
                <select value={ssoMode}
                  onChange={(event) => setSsoMode(event.target.value as TenantView['ssoMode'])}>
                  <option value="DISABLED">Disabled</option>
                  <option value="LINK_ONLY">Link only</option>
                  <option value="AUTO_PROVISION">Auto-provision</option>
                </select>
              </Field>
              <Field label="Default role for provisioned users">
                <select value={ssoRole} onChange={(event) => setSsoRole(event.target.value)}>
                  {availableRoles.map((role) => (
                    <option key={role} value={role}>{role}</option>
                  ))}
                </select>
              </Field>
              <Field label="Email domain fallback (optional)">
                <input value={ssoEmailDomain}
                  onChange={(event) => setSsoEmailDomain(event.target.value)}
                  placeholder="example.com"
                  autoComplete="off" />
              </Field>
              <p className="muted small">
                Use only when the provider cannot emit a <code>tenant</code> claim. A verified email
                in this domain maps the sign-in to this tenant; the account is still keyed by the
                provider issuer and subject, never by email.
              </p>
              <label className="checkbox-field">
                <input type="checkbox" checked={ssoPasswordLogin}
                  onChange={(event) => setSsoPasswordLogin(event.target.checked)} />
                <span>Allow password sign-in</span>
              </label>
              <div className="form-actions">
                <button type="submit" className="primary-button" disabled={savingSso}>
                  {savingSso ? 'Saving…' : 'Save SSO policy'}
                </button>
              </div>
            </form>
          )}
          <p className="muted small">
            Every query is constrained by the tenant id embedded in your signed access token.
            Cross-tenant identifiers return 404 rather than leaking existence.
          </p>
        </Card>
      )}

      {userOpen && (
        <Modal title="Invite user" onClose={() => setUserOpen(false)}>
          {userFormError && <ErrorBanner message={userFormError} onDismiss={() => setUserFormError(null)} />}
          <form onSubmit={createUser} className="form-stack">
            <Field label="Display name">
              <input required value={userForm.displayName}
                onChange={(event) => setUserForm({ ...userForm, displayName: event.target.value })} />
            </Field>
            <Field label="Email">
              <input type="email" required value={userForm.email}
                onChange={(event) => setUserForm({ ...userForm, email: event.target.value })} />
            </Field>
            <Field label="Temporary password" hint="At least 12 characters in this demo.">
              <input type="text" required minLength={12} value={userForm.password}
                onChange={(event) => setUserForm({ ...userForm, password: event.target.value })} />
            </Field>
            <Field label="Roles">
              <div className="checkbox-grid">
                {availableRoles.map((role) => (
                  <label key={role} className="checkbox-field">
                    <input type="checkbox" checked={userForm.roles.includes(role)}
                      onChange={() => toggleRole(role)} />
                    <span>{role}</span>
                  </label>
                ))}
              </div>
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setUserOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={savingUser}>
                {savingUser ? 'Creating…' : 'Create user'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {teamOpen && (
        <Modal title="Create team" onClose={() => setTeamOpen(false)}>
          {teamFormError && <ErrorBanner message={teamFormError} onDismiss={() => setTeamFormError(null)} />}
          <form onSubmit={createTeam} className="form-stack">
            <Field label="Team name">
              <input required value={teamForm.name}
                onChange={(event) => setTeamForm({ ...teamForm, name: event.target.value })}
                placeholder="Service Desk · EMEA" />
            </Field>
            <Field label="Team lead">
              <select value={teamForm.leadId}
                onChange={(event) => setTeamForm({ ...teamForm, leadId: event.target.value })}>
                <option value="">No lead</option>
                {users.map((candidate) => (
                  <option key={candidate.id} value={candidate.id}>{candidate.displayName}</option>
                ))}
              </select>
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setTeamOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={savingTeam}>
                {savingTeam ? 'Creating…' : 'Create team'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {memberTeam && (
        <Modal title={`Members · ${memberTeam.name}`} onClose={() => setMemberTeam(null)}>
          {memberError && <ErrorBanner message={memberError} onDismiss={() => setMemberError(null)} />}
          <ul className="member-list">
            {members.length === 0 && <li className="muted">No members yet.</li>}
            {members.map((member) => (
              <li key={member.id}>
                <Avatar name={member.displayName} size="sm" />
                <div>
                  <strong>{member.displayName}</strong>
                  <span className="muted small">{member.email}</span>
                </div>
              </li>
            ))}
          </ul>
          {manageTeams && (
            <form onSubmit={addMember} className="form-stack member-form">
              <Field label="Add member">
                <select value={memberId} onChange={(event) => setMemberId(event.target.value)}>
                  <option value="">Select a user…</option>
                  {users.filter((candidate) => !members.some((member) => member.id === candidate.id))
                    .map((candidate) => (
                      <option key={candidate.id} value={candidate.id}>{candidate.displayName}</option>
                    ))}
                </select>
              </Field>
              <div className="form-actions">
                <button type="submit" className="primary-button" disabled={!memberId}>Add to team</button>
              </div>
            </form>
          )}
        </Modal>
      )}
    </div>
  );
}
