import { useEffect, useMemo, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { apiGet, apiPost } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDate, titleize } from '../lib/format';
import type { CatalogItem, CursorPage, TicketSummary } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader, PriorityBadge,
  StatusBadge,
} from '../components/ui';

const statuses = ['NEW', 'TRIAGED', 'ASSIGNED', 'IN_PROGRESS', 'PENDING_REQUESTER',
  'PENDING_VENDOR', 'RESOLVED', 'CLOSED'];
const priorities = ['P1', 'P2', 'P3', 'P4'];

interface TicketForm {
  kind: 'INCIDENT' | 'SERVICE_REQUEST';
  summary: string;
  description: string;
  impact: string;
  urgency: string;
  catalogItemId: string;
}

const emptyForm: TicketForm = {
  kind: 'INCIDENT',
  summary: '',
  description: '',
  impact: 'MEDIUM',
  urgency: 'MEDIUM',
  catalogItemId: '',
};

export function TicketsPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const { user } = useAuth();
  const [tickets, setTickets] = useState<TicketSummary[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [status, setStatus] = useState('');
  const [priority, setPriority] = useState('');
  const [search, setSearch] = useState('');
  const [mine, setMine] = useState(false);
  const [formOpen, setFormOpen] = useState(false);
  const [catalog, setCatalog] = useState<CatalogItem[]>([]);
  const [form, setForm] = useState<TicketForm>(emptyForm);
  const [submitting, setSubmitting] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const wantsNew = new URLSearchParams(location.search).get('new') === '1';

  useEffect(() => {
    if (wantsNew) {
      setFormOpen(true);
      navigate('/tickets', { replace: true });
    }
  }, [wantsNew, navigate]);

  useEffect(() => {
    setLoading(true);
    setError(null);
    setTickets([]);
    const query = new URLSearchParams();
    if (status) query.set('status', status);
    if (priority) query.set('priority', priority);
    if (search.trim()) query.set('search', search.trim());
    if (mine) query.set('mine', 'true');
    query.set('limit', '25');
    let cancelled = false;
    const handle = window.setTimeout(async () => {
      try {
        const { data } = await apiGet<CursorPage<TicketSummary>>(`/tickets?${query.toString()}`);
        if (!cancelled) {
          setTickets(data.items);
          setNextCursor(data.nextCursor);
        }
      } catch (ex) {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load tickets');
        }
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }, 200);
    return () => {
      cancelled = true;
      window.clearTimeout(handle);
    };
  }, [status, priority, search, mine]);

  useEffect(() => {
    if (formOpen) {
      apiGet<CatalogItem[]>('/request-catalog')
        .then(({ data }) => setCatalog(data))
        .catch(() => setCatalog([]));
    }
  }, [formOpen]);

  const selectedCatalogItem = useMemo(
    () => catalog.find((item) => item.id === form.catalogItemId),
    [catalog, form.catalogItemId],
  );

  async function loadMore() {
    if (!nextCursor) {
      return;
    }
    setLoadingMore(true);
    const query = new URLSearchParams();
    if (status) query.set('status', status);
    if (priority) query.set('priority', priority);
    if (search.trim()) query.set('search', search.trim());
    if (mine) query.set('mine', 'true');
    query.set('limit', '25');
    query.set('cursor', nextCursor);
    try {
      const { data } = await apiGet<CursorPage<TicketSummary>>(`/tickets?${query.toString()}`);
      setTickets((current) => [...current, ...data.items]);
      setNextCursor(data.nextCursor);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to load more tickets');
    } finally {
      setLoadingMore(false);
    }
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setFormError(null);
    setSubmitting(true);
    try {
      const path = form.kind === 'INCIDENT' ? '/incidents' : '/service-requests';
      const { data } = await apiPost<{ id: string }>(path, {
        kind: form.kind,
        summary: form.summary,
        description: form.description,
        impact: form.impact,
        urgency: form.urgency,
        catalogItemId: form.kind === 'SERVICE_REQUEST' ? form.catalogItemId : null,
      });
      setFormOpen(false);
      setForm(emptyForm);
      navigate(`/tickets/${data.id}`);
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to create ticket');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow={mine ? 'My queue' : 'Service operations'}
        title="Tickets"
        description="Incidents and service requests with derived priority, ownership, and SLA state."
        actions={<button type="button" className="primary-button" onClick={() => setFormOpen(true)}>
          New ticket
        </button>}
      />

      <Card className="filter-card">
        <div className="filter-row">
          <label className="inline-field grow">
            <span>Search</span>
            <input value={search} onChange={(event) => setSearch(event.target.value)}
              placeholder="Search summaries…" />
          </label>
          <label className="inline-field">
            <span>Status</span>
            <select value={status} onChange={(event) => setStatus(event.target.value)}>
              <option value="">All statuses</option>
              {statuses.map((value) => <option key={value} value={value}>{titleize(value)}</option>)}
            </select>
          </label>
          <label className="inline-field">
            <span>Priority</span>
            <select value={priority} onChange={(event) => setPriority(event.target.value)}>
              <option value="">All priorities</option>
              {priorities.map((value) => <option key={value} value={value}>{value}</option>)}
            </select>
          </label>
          <label className="checkbox-field">
            <input type="checkbox" checked={mine} onChange={(event) => setMine(event.target.checked)} />
            <span>Mine only</span>
          </label>
        </div>
      </Card>

      {error && <ErrorBanner message={error} />}

      <Card className="flush-card">
        {loading ? (
          <LoadingBlock label="Loading tickets…" />
        ) : tickets.length === 0 ? (
          <EmptyState title="No tickets match these filters"
            body="Try clearing the filters or raise a new incident."
            action={<button className="secondary-button" type="button" onClick={() => {
              setStatus('');
              setPriority('');
              setSearch('');
              setMine(false);
            }}>Clear filters</button>} />
        ) : (
          <div className="table-wrap">
            <table className="data-table tickets-table">
              <thead>
                <tr>
                  <th>Ticket</th>
                  <th>Kind</th>
                  <th>Priority</th>
                  <th>Status</th>
                  <th>SLA</th>
                  <th>Owner</th>
                  <th>Updated</th>
                </tr>
              </thead>
              <tbody>
                {tickets.map((ticket) => (
                  <tr key={ticket.id}>
                    <td>
                      <Link className="ticket-link" to={`/tickets/${ticket.id}`}>
                        <span className="mono">#{ticket.number}</span>
                        <span>{ticket.summary}</span>
                        {ticket.majorIncident && <span className="badge badge-danger">Major</span>}
                      </Link>
                      <span className="row-sub">{ticket.requesterName} · {titleize(ticket.kind)}</span>
                    </td>
                    <td className="muted">{titleize(ticket.kind)}</td>
                    <td><PriorityBadge value={ticket.priority} /></td>
                    <td><StatusBadge value={ticket.status} /></td>
                    <td><StatusBadge value={ticket.slaState} /></td>
                    <td className="muted">{ticket.assigneeName ?? 'Unassigned'}</td>
                    <td className="muted nowrap">{formatDate(ticket.updatedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {nextCursor && !loading && (
          <div className="load-more">
            <button type="button" className="secondary-button" disabled={loadingMore}
              onClick={loadMore}>
              {loadingMore ? 'Loading…' : 'Load more tickets'}
            </button>
          </div>
        )}
      </Card>

      <p className="muted small">
        Signed in as {user?.displayName}. Priorities are derived from impact × urgency, never typed
        in by hand.
      </p>

      {formOpen && (
        <Modal title="Raise a ticket" onClose={() => setFormOpen(false)} wide>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={submit} className="form-stack">
            <div className="segmented">
              <button type="button" className={form.kind === 'INCIDENT' ? 'active' : ''}
                onClick={() => setForm({ ...form, kind: 'INCIDENT' })}>Incident</button>
              <button type="button" className={form.kind === 'SERVICE_REQUEST' ? 'active' : ''}
                onClick={() => setForm({ ...form, kind: 'SERVICE_REQUEST' })}>Service request</button>
            </div>

            <Field label="Summary">
              <input value={form.summary} minLength={5} maxLength={240} required
                onChange={(event) => setForm({ ...form, summary: event.target.value })}
                placeholder="Short, specific description of the issue" />
            </Field>
            <Field label="Description">
              <textarea rows={5} value={form.description}
                onChange={(event) => setForm({ ...form, description: event.target.value })}
                placeholder="What is happening, who is affected, and what has been tried?" />
            </Field>

            <div className="form-grid">
              <Field label="Impact">
                <select value={form.impact}
                  onChange={(event) => setForm({ ...form, impact: event.target.value })}>
                  <option value="HIGH">High — widespread or business critical</option>
                  <option value="MEDIUM">Medium — team or important function</option>
                  <option value="LOW">Low — individual or cosmetic</option>
                </select>
              </Field>
              <Field label="Urgency">
                <select value={form.urgency}
                  onChange={(event) => setForm({ ...form, urgency: event.target.value })}>
                  <option value="HIGH">High — work stopped</option>
                  <option value="MEDIUM">Medium — degraded</option>
                  <option value="LOW">Low — can wait</option>
                </select>
              </Field>
            </div>

            {form.kind === 'SERVICE_REQUEST' && (
              <Field label="Catalogue item"
                hint={selectedCatalogItem ? selectedCatalogItem.description : 'Choose the service you need.'}>
                <select required value={form.catalogItemId}
                  onChange={(event) => setForm({ ...form, catalogItemId: event.target.value })}>
                  <option value="">Select a catalogue item…</option>
                  {catalog.map((item) => (
                    <option key={item.id} value={item.id}>
                      {item.name} · {item.category}
                    </option>
                  ))}
                </select>
              </Field>
            )}

            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setFormOpen(false)}>
                Cancel
              </button>
              <button type="submit" className="primary-button" disabled={submitting}>
                {submitting ? 'Creating…' : 'Create ticket'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
