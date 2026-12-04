import { useEffect, useMemo, useState } from 'react';
import { apiGet, apiPost, can } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDate, titleize } from '../lib/format';
import type { AdminUser, ChangeRequest } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader, StatCard, StatusBadge,
} from '../components/ui';

const risks = ['LOW', 'MEDIUM', 'HIGH'];

export function ChangesPage() {
  const { user } = useAuth();
  const [changes, setChanges] = useState<ChangeRequest[] | null>(null);
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({
    title: '', description: '', risk: 'MEDIUM',
    scheduledStart: '', scheduledEnd: '', implementationPlan: '', rollbackPlan: '',
    approverId: '',
  });
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const createAllowed = can(user, 'change:create');
  const approveAllowed = can(user, 'change:approve');

  const approvers = useMemo(
    () => users.filter((candidate) => candidate.roles.includes('APPROVER') || candidate.roles.includes('ADMIN')),
    [users],
  );

  useEffect(() => {
    let cancelled = false;
    Promise.all([apiGet<ChangeRequest[]>('/changes'), apiGet<AdminUser[]>('/users').catch(() => ({ data: [] as AdminUser[] }))])
      .then(([changeResult, userResult]) => {
        if (!cancelled) {
          setChanges(changeResult.data);
          setUsers(userResult.data);
          setForm((current) => ({
            ...current,
            approverId: current.approverId || userResult.data.find((candidate) =>
              candidate.roles.includes('APPROVER'))?.id || '',
          }));
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load changes');
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function create(event: React.FormEvent) {
    event.preventDefault();
    setFormError(null);
    setSubmitting(true);
    try {
      const { data } = await apiPost<ChangeRequest>('/changes', {
        title: form.title,
        description: form.description,
        risk: form.risk,
        scheduledStart: form.scheduledStart ? new Date(form.scheduledStart).toISOString() : null,
        scheduledEnd: form.scheduledEnd ? new Date(form.scheduledEnd).toISOString() : null,
        implementationPlan: form.implementationPlan,
        rollbackPlan: form.rollbackPlan,
        approverIds: form.approverId ? [form.approverId] : [],
      });
      setChanges((current) => current ? [data, ...current] : [data]);
      setOpen(false);
      setForm({ ...form, title: '', description: '', implementationPlan: '', rollbackPlan: '' });
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to create change');
    } finally {
      setSubmitting(false);
    }
  }

  async function decide(change: ChangeRequest, decision: 'APPROVED' | 'REJECTED') {
    try {
      const { data } = await apiPost<ChangeRequest>(`/changes/${change.id}/approvals`, {
        decision,
        comment: decision === 'APPROVED' ? 'Approved from the OpsPilot CAB view' : 'Rejected from the OpsPilot CAB view',
      });
      setChanges((current) => current?.map((item) => item.id === data.id ? data : item) ?? [data]);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to record the decision');
    }
  }

  async function implement(change: ChangeRequest) {
    try {
      const { data } = await apiPost<ChangeRequest>(`/changes/${change.id}/implement`);
      setChanges((current) => current?.map((item) => item.id === data.id ? data : item) ?? [data]);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to implement the change');
    }
  }

  function pendingForMe(change: ChangeRequest): boolean {
    return approveAllowed && change.status === 'SUBMITTED' && change.approvals.some((approval) =>
      approval.approverId === user?.id && approval.decision === 'PENDING');
  }

  if (error) {
    return <ErrorBanner message={error} onDismiss={() => setError(null)} />;
  }
  if (!changes) {
    return <LoadingBlock label="Loading change calendar…" />;
  }

  const submitted = changes.filter((change) => change.status === 'SUBMITTED').length;
  const approved = changes.filter((change) => change.status === 'APPROVED').length;
  const highRisk = changes.filter((change) => change.risk === 'HIGH').length;

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Change enablement"
        title="Change management"
        description="Risk-assessed changes with a CAB approval record, implementation plan, and rollback path."
        actions={createAllowed ? (
          <button type="button" className="primary-button" onClick={() => setOpen(true)}>
            Raise change
          </button>
        ) : undefined}
      />

      <div className="stat-grid">
        <StatCard label="Total changes" value={changes.length} tone="accent" />
        <StatCard label="Awaiting CAB" value={submitted} tone={submitted > 0 ? 'warning' : 'default'} />
        <StatCard label="Approved" value={approved} tone="success" />
        <StatCard label="High risk" value={highRisk} tone={highRisk > 0 ? 'danger' : 'default'} />
      </div>

      {changes.length === 0 ? (
        <EmptyState title="No changes recorded" body="Raise a change to start the CAB workflow." />
      ) : (
        <div className="change-list">
          {changes.map((change) => (
            <Card key={change.id} className="change-card">
              <div className="change-head">
                <div>
                  <p className="eyebrow mono">CHG-{change.number} · {titleize(change.risk)} risk</p>
                  <h2>{change.title}</h2>
                  <p className="muted">{change.description}</p>
                </div>
                <div className="badge-row">
                  <StatusBadge value={change.status} />
                </div>
              </div>

              <div className="meta-grid">
                <div><span>Requester</span><strong>{change.requesterName}</strong></div>
                <div><span>Window start</span><strong>{formatDate(change.scheduledStart)}</strong></div>
                <div><span>Window end</span><strong>{formatDate(change.scheduledEnd)}</strong></div>
                <div><span>Approvals</span><strong>{change.approvals.filter((item) => item.decision === 'APPROVED').length}/{change.approvals.length}</strong></div>
              </div>

              <div className="change-plans">
                <div><span>Implementation</span><p>{change.implementationPlan || '—'}</p></div>
                <div><span>Rollback</span><p>{change.rollbackPlan || '—'}</p></div>
              </div>

              <div className="approval-row">
                {change.approvals.map((approval) => (
                  <div key={approval.id} className="approval-chip">
                    <span>{approval.approverName}</span>
                    <StatusBadge value={approval.decision} />
                  </div>
                ))}
                <div className="approval-actions">
                  {pendingForMe(change) && (
                    <>
                      <button type="button" className="danger-button"
                        onClick={() => decide(change, 'REJECTED')}>Reject</button>
                      <button type="button" className="primary-button"
                        onClick={() => decide(change, 'APPROVED')}>Approve</button>
                    </>
                  )}
                  {change.status === 'APPROVED' && can(user, 'change:create') && (
                    <button type="button" className="secondary-button"
                      onClick={() => implement(change)}>Mark implemented</button>
                  )}
                </div>
              </div>
            </Card>
          ))}
        </div>
      )}

      {open && (
        <Modal title="Raise a change" onClose={() => setOpen(false)} wide>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={create} className="form-stack">
            <Field label="Title">
              <input required value={form.title}
                onChange={(event) => setForm({ ...form, title: event.target.value })}
                placeholder="Upgrade VPN gateway firmware" />
            </Field>
            <Field label="Description">
              <textarea rows={3} required value={form.description}
                onChange={(event) => setForm({ ...form, description: event.target.value })} />
            </Field>
            <div className="form-grid">
              <Field label="Risk">
                <select value={form.risk}
                  onChange={(event) => setForm({ ...form, risk: event.target.value })}>
                  {risks.map((risk) => <option key={risk}>{risk}</option>)}
                </select>
              </Field>
              <Field label="CAB approver">
                <select required value={form.approverId}
                  onChange={(event) => setForm({ ...form, approverId: event.target.value })}>
                  <option value="">Select an approver…</option>
                  {approvers.map((approver) => (
                    <option key={approver.id} value={approver.id}>{approver.displayName}</option>
                  ))}
                </select>
              </Field>
              <Field label="Window start">
                <input type="datetime-local" value={form.scheduledStart}
                  onChange={(event) => setForm({ ...form, scheduledStart: event.target.value })} />
              </Field>
              <Field label="Window end">
                <input type="datetime-local" value={form.scheduledEnd}
                  onChange={(event) => setForm({ ...form, scheduledEnd: event.target.value })} />
              </Field>
            </div>
            {form.risk === 'HIGH' && (
              <p className="form-note">High-risk changes require both an implementation and rollback plan.</p>
            )}
            <Field label="Implementation plan">
              <textarea rows={3} value={form.implementationPlan}
                onChange={(event) => setForm({ ...form, implementationPlan: event.target.value })} />
            </Field>
            <Field label="Rollback plan">
              <textarea rows={3} value={form.rollbackPlan}
                onChange={(event) => setForm({ ...form, rollbackPlan: event.target.value })} />
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button"
                disabled={submitting || (form.risk === 'HIGH' && (!form.implementationPlan || !form.rollbackPlan))}>
                {submitting ? 'Submitting…' : 'Submit to CAB'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
