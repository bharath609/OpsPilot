import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiGet, can } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDate, relativeTime, titleize } from '../lib/format';
import type { Dashboard, NotificationView } from '../lib/types';
import {
  Card, ErrorBanner, LoadingBlock, PageHeader, PriorityBadge, StatCard, StatusBadge,
} from '../components/ui';

export function DashboardPage() {
  const { user } = useAuth();
  const [dashboard, setDashboard] = useState<Dashboard | null>(null);
  const [notifications, setNotifications] = useState<NotificationView[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const [dashboardResult, notificationResult] = await Promise.all([
          apiGet<Dashboard>('/reports/dashboard'),
          apiGet<NotificationView[]>('/notifications?limit=4'),
        ]);
        if (!cancelled) {
          setDashboard(dashboardResult.data);
          setNotifications(notificationResult.data);
        }
      } catch (ex) {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load the dashboard');
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  if (error) {
    return <ErrorBanner message={error} />;
  }
  if (!dashboard) {
    return <LoadingBlock label="Loading operations dashboard…" />;
  }

  const internal = can(user, 'report:read');
  const stats = dashboard.tickets;
  const sla = dashboard.sla;
  const openItems = internal ? dashboard.recent : dashboard.myTickets;

  return (
    <div className="stack">
      <PageHeader
        eyebrow={`${titleize(user?.roles[0] ?? '')} workspace`}
        title={`Good to see you, ${user?.displayName.split(' ')[0] ?? 'there'}.`}
        description={internal
          ? 'Live service-health view across the tenant, with SLA exposure and recent movement.'
          : 'Your open requests and the latest updates from the service desk.'}
        actions={(
          <>
            <Link to="/tickets?new=1" className="primary-button">Raise a ticket</Link>
            <Link to="/knowledge" className="secondary-button">Browse knowledge</Link>
          </>
        )}
      />

      {internal && stats && (
        <div className="stat-grid">
          <StatCard label="Open tickets" value={stats.open} hint={`${stats.total} total`} tone="accent" />
          <StatCard label="Major incidents" value={stats.majorIncidents}
            hint={stats.majorIncidents > 0 ? 'Needs command attention' : 'None active'}
            tone={stats.majorIncidents > 0 ? 'danger' : 'success'} />
          <StatCard label="Unassigned" value={stats.unassigned} hint="Awaiting an owner"
            tone={stats.unassigned > 0 ? 'warning' : 'success'} />
          <StatCard label="SLA compliance" value={`${sla?.compliancePercent ?? 100}%`}
            hint={`${sla?.breached ?? 0} breached · ${sla?.atRisk ?? 0} at risk`}
            tone={(sla?.breached ?? 0) > 0 ? 'danger' : 'success'} />
        </div>
      )}

      <div className="dashboard-grid">
        <Card className="dashboard-main">
          <div className="card-heading">
            <div>
              <p className="eyebrow">{internal ? 'Recent movement' : 'Your tickets'}</p>
              <h2>{internal ? 'Latest ticket activity' : 'Requests you have raised'}</h2>
            </div>
            <Link to="/tickets" className="text-link">View all →</Link>
          </div>
          {openItems.length === 0 ? (
            <div className="inline-empty">
              <p>No tickets yet. Raise one and the SLA clock starts immediately.</p>
              <Link to="/tickets?new=1" className="secondary-button">Create a ticket</Link>
            </div>
          ) : (
            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Ticket</th>
                    <th>Priority</th>
                    <th>Status</th>
                    <th>Updated</th>
                  </tr>
                </thead>
                <tbody>
                  {openItems.map((ticket) => (
                    <tr key={ticket.id}>
                      <td>
                        <Link className="ticket-link" to={`/tickets/${ticket.id}`}>
                          <span className="mono">#{ticket.number}</span>
                          <span>{ticket.summary}</span>
                        </Link>
                        <span className="row-sub">{titleize(ticket.kind)}</span>
                      </td>
                      <td><PriorityBadge value={ticket.priority} /></td>
                      <td><StatusBadge value={ticket.status} /></td>
                      <td className="muted">{relativeTime(ticket.updatedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>

        <div className="stack">
          {internal && sla && stats && (
            <Card>
              <div className="card-heading">
                <div>
                  <p className="eyebrow">SLA health</p>
                  <h2>Compliance</h2>
                </div>
                <Link to="/sla" className="text-link">Details →</Link>
              </div>
              <div className="compliance-row">
                <div className="compliance-ring" style={{
                  background: `conic-gradient(var(--accent) ${sla.compliancePercent}%, var(--surface-3) 0)`,
                }}>
                  <span>{sla.compliancePercent}%</span>
                </div>
                <div className="compliance-legend">
                  <div><span className="dot dot-green" /> {sla.met} met</div>
                  <div><span className="dot dot-red" /> {sla.breached} breached</div>
                  <div><span className="dot dot-amber" /> {sla.atRisk} at risk</div>
                  <div><span className="dot dot-blue" /> {sla.running} running</div>
                </div>
              </div>
              <div className="priority-bars">
                {Object.entries(stats.byPriority).map(([priority, count]) => {
                  const max = Math.max(1, ...Object.values(stats.byPriority));
                  return (
                    <div key={priority} className="priority-bar-row">
                      <span className="mono">{priority}</span>
                      <span className="priority-bar-track">
                        <span className={`priority-bar-fill ${priority.toLowerCase()}`}
                          style={{ width: `${Math.round((count / max) * 100)}%` }} />
                      </span>
                      <span className="muted">{count}</span>
                    </div>
                  );
                })}
              </div>
            </Card>
          )}

          <Card>
            <div className="card-heading">
              <div>
                <p className="eyebrow">Inbox</p>
                <h2>Notifications</h2>
              </div>
              <Link to="/notifications" className="text-link">All →</Link>
            </div>
            {notifications.length === 0 ? (
              <p className="muted">You are all caught up.</p>
            ) : (
              <ul className="notification-list compact-list">
                {notifications.map((notification) => (
                  <li key={notification.id} className={notification.read ? '' : 'unread'}>
                    <div>
                      <strong>{notification.title}</strong>
                      <p>{notification.body}</p>
                    </div>
                    <span className="muted small">{relativeTime(notification.createdAt)}</span>
                  </li>
                ))}
              </ul>
            )}
          </Card>

          <Card>
            <p className="eyebrow">Service window</p>
            <h2>Today</h2>
            <p className="muted">{formatDate(new Date().toISOString())}</p>
            <div className="mini-kpis">
              <div><span>Business hours</span><strong>09:00 – 17:00</strong></div>
              <div><span>Working calendar</span><strong>Mon – Fri · UTC</strong></div>
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
}
