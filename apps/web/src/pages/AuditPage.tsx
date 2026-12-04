import { useEffect, useState } from 'react';
import { apiGet } from '../lib/api';
import { formatDate } from '../lib/format';
import type { AuditEvent, CursorPage } from '../lib/types';
import { Card, EmptyState, ErrorBanner, LoadingBlock, PageHeader } from '../components/ui';

export function AuditPage() {
  const [events, setEvents] = useState<AuditEvent[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    apiGet<CursorPage<AuditEvent>>('/audit-events?limit=50')
      .then(({ data }) => {
        if (!cancelled) {
          setEvents(data.items);
          setNextCursor(data.nextCursor);
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load the audit trail');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function loadMore() {
    if (!nextCursor) {
      return;
    }
    setLoadingMore(true);
    try {
      const { data } = await apiGet<CursorPage<AuditEvent>>(
        `/audit-events?limit=50&cursor=${encodeURIComponent(nextCursor)}`);
      setEvents((current) => [...current, ...data.items]);
      setNextCursor(data.nextCursor);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to load more events');
    } finally {
      setLoadingMore(false);
    }
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Evidence"
        title="Audit trail"
        description="Append-only events chained with SHA-256. Each row links to the previous hash, so tampering is detectable."
      />

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

      <Card className="flush-card">
        {loading ? <LoadingBlock label="Loading audit events…" /> : events.length === 0 ? (
          <EmptyState title="No audit events yet" />
        ) : (
          <div className="table-wrap">
            <table className="data-table audit-table">
              <thead>
                <tr>
                  <th>Occurred</th><th>Action</th><th>Entity</th><th>Summary</th>
                  <th>Chain hash</th><th>Correlation</th>
                </tr>
              </thead>
              <tbody>
                {events.map((event) => (
                  <tr key={event.id}>
                    <td className="muted nowrap">{formatDate(event.occurredAt)}</td>
                    <td><span className="badge badge-neutral">{event.action}</span></td>
                    <td>
                      <span className="mono small">{event.entityType}</span>
                      {event.entityId && (
                        <span className="row-sub mono">{event.entityId.slice(0, 8)}</span>
                      )}
                    </td>
                    <td>{event.summary}</td>
                    <td>
                      <code className="hash" title={event.hash}>{event.hash.slice(0, 16)}…</code>
                      <span className="row-sub mono">prev {event.prevHash?.slice(0, 10)}…</span>
                    </td>
                    <td className="mono small muted">{event.correlationId ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {nextCursor && (
          <div className="load-more">
            <button type="button" className="secondary-button" disabled={loadingMore}
              onClick={loadMore}>
              {loadingMore ? 'Loading…' : 'Load older events'}
            </button>
          </div>
        )}
      </Card>
    </div>
  );
}
