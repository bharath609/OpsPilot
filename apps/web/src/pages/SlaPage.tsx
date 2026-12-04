import { useEffect, useState } from 'react';
import { apiGet, apiPost, can, getAccessToken } from '../lib/api';
import { useAuth } from '../lib/auth';
import { duration, formatDate, titleize } from '../lib/format';
import type { SlaCalendar, SlaClock, SlaPolicy, SlaStats } from '../lib/types';
import {
  Card, ErrorBanner, Field, LoadingBlock, Modal, PageHeader, StatCard, StatusBadge,
} from '../components/ui';

export function SlaPage() {
  const { user } = useAuth();
  const [stats, setStats] = useState<SlaStats | null>(null);
  const [policies, setPolicies] = useState<SlaPolicy[]>([]);
  const [calendars, setCalendars] = useState<SlaCalendar[]>([]);
  const [clocks, setClocks] = useState<SlaClock[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({
    name: '', kind: 'ANY', priority: 'P3', responseMinutes: 60, resolutionMinutes: 480,
    calendarId: '',
  });
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const manage = can(user, 'sla:manage');

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      apiGet<SlaStats>('/sla/stats'),
      apiGet<SlaPolicy[]>('/sla-policies'),
      apiGet<SlaCalendar[]>('/sla-calendars'),
      apiGet<SlaClock[]>('/sla/clocks?limit=100'),
    ]).then(([statsResult, policyResult, calendarResult, clockResult]) => {
      if (!cancelled) {
        setStats(statsResult.data);
        setPolicies(policyResult.data);
        setCalendars(calendarResult.data);
        setClocks(clockResult.data);
        setForm((current) => ({
          ...current,
          calendarId: current.calendarId || calendarResult.data[0]?.id || '',
        }));
      }
    }).catch((ex) => {
      if (!cancelled) {
        setError(ex instanceof Error ? ex.message : 'Unable to load SLA configuration');
      }
    });
    return () => {
      cancelled = true;
    };
  }, []);

  async function createPolicy(event: React.FormEvent) {
    event.preventDefault();
    setFormError(null);
    setSubmitting(true);
    try {
      const { data } = await apiPost<SlaPolicy>('/sla-policies', {
        ...form,
        responseMinutes: Number(form.responseMinutes),
        resolutionMinutes: Number(form.resolutionMinutes),
      });
      setPolicies((current) => [...current, data]);
      setOpen(false);
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to create policy');
    } finally {
      setSubmitting(false);
    }
  }

  async function exportCsv() {
    const response = await fetch('/api/v1/reports/sla/export', {
      headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` },
      credentials: 'include',
    });
    if (!response.ok) {
      setError('Unable to export the SLA report');
      return;
    }
    const blob = await response.blob();
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'opspilot-sla.csv';
    anchor.click();
    URL.revokeObjectURL(url);
  }

  if (error) {
    return <ErrorBanner message={error} />;
  }
  if (!stats) {
    return <LoadingBlock label="Loading SLA governance…" />;
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Service level management"
        title="SLA governance"
        description="Business-calendar clocks pause outside working hours and while a ticket waits on a requester or vendor."
        actions={(
          <>
            <button type="button" className="secondary-button" onClick={exportCsv}>
              Export CSV
            </button>
            {manage && (
              <button type="button" className="primary-button" onClick={() => setOpen(true)}>
                New policy
              </button>
            )}
          </>
        )}
      />

      <div className="stat-grid">
        <StatCard label="Running clocks" value={stats.running} tone="accent" />
        <StatCard label="At risk" value={stats.atRisk} tone={stats.atRisk > 0 ? 'warning' : 'default'} />
        <StatCard label="Breached" value={stats.breached} tone={stats.breached > 0 ? 'danger' : 'success'} />
        <StatCard label="Compliance" value={`${stats.compliancePercent}%`}
          hint={`${stats.met} met of ${stats.met + stats.breached} finished`} tone="success" />
      </div>

      <div className="two-column">
        <Card>
          <div className="card-heading">
            <div>
              <p className="eyebrow">Targets</p>
              <h2>Policies</h2>
            </div>
          </div>
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr><th>Policy</th><th>Priority</th><th>Response</th><th>Resolution</th><th>State</th></tr>
              </thead>
              <tbody>
                {policies.map((policy) => (
                  <tr key={policy.id}>
                    <td>
                      <strong>{policy.name}</strong>
                      <span className="row-sub">{policy.kind === 'ANY' ? 'All ticket kinds' : titleize(policy.kind)}</span>
                    </td>
                    <td className="mono">{policy.priority}</td>
                    <td>{duration(policy.responseMinutes)}</td>
                    <td>{duration(policy.resolutionMinutes)}</td>
                    <td><StatusBadge value={policy.active ? 'PUBLISHED' : 'CANCELLED'}
                      label={policy.active ? 'Active' : 'Inactive'} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>

        <Card>
          <div className="card-heading">
            <div>
              <p className="eyebrow">Working time</p>
              <h2>Business calendars</h2>
            </div>
          </div>
          {calendars.map((calendar) => (
            <div key={calendar.id} className="calendar-row">
              <div>
                <strong>{calendar.name}</strong>
                <p className="muted small">{calendar.timezone} · {calendar.workdays.replaceAll(',', ' · ')}</p>
              </div>
              <span className="mono">{calendar.workdayStart}–{calendar.workdayEnd}</span>
            </div>
          ))}
        </Card>
      </div>

      <Card className="flush-card">
        <div className="card-heading padded">
          <div>
            <p className="eyebrow">Live clocks</p>
            <h2>Ticket SLA exposure</h2>
          </div>
          <span className="count-pill">{clocks.length}</span>
        </div>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Ticket</th><th>Policy</th><th>Response</th><th>Resolution</th><th>Due</th><th>Status</th>
              </tr>
            </thead>
            <tbody>
              {clocks.map((clock) => (
                <tr key={clock.id}>
                  <td className="mono">#{clock.ticketId.slice(0, 8)}</td>
                  <td>{clock.policyName}</td>
                  <td><StatusBadge value={clock.responseState} /></td>
                  <td><StatusBadge value={clock.resolutionState} /></td>
                  <td className="muted nowrap">{formatDate(clock.resolutionDueAt)}</td>
                  <td><StatusBadge value={clock.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      {open && (
        <Modal title="Create SLA policy" onClose={() => setOpen(false)}>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={createPolicy} className="form-stack">
            <Field label="Name">
              <input required value={form.name}
                onChange={(event) => setForm({ ...form, name: event.target.value })}
                placeholder="P2 - High priority" />
            </Field>
            <div className="form-grid">
              <Field label="Applies to">
                <select value={form.kind}
                  onChange={(event) => setForm({ ...form, kind: event.target.value })}>
                  <option value="ANY">All ticket kinds</option>
                  <option value="INCIDENT">Incidents</option>
                  <option value="SERVICE_REQUEST">Service requests</option>
                </select>
              </Field>
              <Field label="Priority">
                <select value={form.priority}
                  onChange={(event) => setForm({ ...form, priority: event.target.value })}>
                  {['P1', 'P2', 'P3', 'P4'].map((value) => <option key={value}>{value}</option>)}
                </select>
              </Field>
              <Field label="Response target (minutes)">
                <input type="number" min={1} required value={form.responseMinutes}
                  onChange={(event) => setForm({ ...form, responseMinutes: Number(event.target.value) })} />
              </Field>
              <Field label="Resolution target (minutes)">
                <input type="number" min={1} required value={form.resolutionMinutes}
                  onChange={(event) => setForm({ ...form, resolutionMinutes: Number(event.target.value) })} />
              </Field>
            </div>
            <Field label="Business calendar">
              <select value={form.calendarId} required
                onChange={(event) => setForm({ ...form, calendarId: event.target.value })}>
                {calendars.map((calendar) => (
                  <option key={calendar.id} value={calendar.id}>{calendar.name}</option>
                ))}
              </select>
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={submitting}>
                {submitting ? 'Creating…' : 'Create policy'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
