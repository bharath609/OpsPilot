import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiGet, apiPost } from '../lib/api';
import { relativeTime } from '../lib/format';
import type { NotificationView } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, LoadingBlock, PageHeader, StatCard,
} from '../components/ui';

const kindGlyph: Record<string, string> = {
  TICKET_ASSIGNED: '◈',
  TICKET_COMMENT: '✎',
  SLA_AT_RISK: '◷',
  SLA_BREACHED: '⚠',
  CHANGE_DECISION: '⇄',
  APPROVAL_REQUESTED: '✓',
};

export function NotificationsPage() {
  const [notifications, setNotifications] = useState<NotificationView[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [filter, setFilter] = useState<'all' | 'unread'>('all');
  const [busyId, setBusyId] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    apiGet<NotificationView[]>('/notifications?limit=100')
      .then(({ data }) => {
        if (!cancelled) {
          setNotifications(data);
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load notifications');
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const unreadCount = useMemo(
    () => (notifications ?? []).filter((item) => !item.read).length,
    [notifications],
  );

  const visible = useMemo(() => {
    const items = notifications ?? [];
    return filter === 'unread' ? items.filter((item) => !item.read) : items;
  }, [notifications, filter]);

  async function markRead(notification: NotificationView) {
    if (notification.read) {
      return;
    }
    setBusyId(notification.id);
    try {
      await apiPost(`/notifications/${notification.id}/read`);
      setNotifications((current) => current?.map((item) => (
        item.id === notification.id ? { ...item, read: true } : item
      )) ?? null);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to mark notification as read');
    } finally {
      setBusyId(null);
    }
  }

  if (error) {
    return <ErrorBanner message={error} onDismiss={() => setError(null)} />;
  }
  if (!notifications) {
    return <LoadingBlock label="Loading notifications…" />;
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Your inbox"
        title="Notifications"
        description="Assignments, comments, SLA warnings, and approval decisions routed to you."
        actions={(
          <div className="segmented">
            <button type="button" className={filter === 'all' ? 'active' : ''}
              onClick={() => setFilter('all')}>All</button>
            <button type="button" className={filter === 'unread' ? 'active' : ''}
              onClick={() => setFilter('unread')}>Unread</button>
          </div>
        )}
      />

      <div className="stat-grid">
        <StatCard label="Unread" value={unreadCount} tone={unreadCount > 0 ? 'warning' : 'success'} />
        <StatCard label="Total" value={notifications.length} />
        <StatCard label="Read" value={notifications.length - unreadCount} tone="success" />
      </div>

      <Card className="flush-card">
        {visible.length === 0 ? (
          <EmptyState title={filter === 'unread' ? 'Nothing unread' : 'No notifications yet'}
            body={filter === 'unread'
              ? 'You have read everything in your inbox.'
              : 'Activity on your tickets and approvals will appear here.'} />
        ) : (
          <ul className="notification-feed">
            {visible.map((notification) => (
              <li key={notification.id} className={notification.read ? '' : 'unread'}>
                <span className="notification-glyph">
                  {kindGlyph[notification.kind] ?? '○'}
                </span>
                <div className="notification-main">
                  <div className="notification-title-line">
                    <strong>{notification.title}</strong>
                    {!notification.read && <span className="unread-dot" />}
                    <span className="muted small">{relativeTime(notification.createdAt)}</span>
                  </div>
                  <p>{notification.body}</p>
                  <div className="notification-actions">
                    {notification.linkUrl && (
                      <Link to={notification.linkUrl} className="text-link"
                        onClick={() => markRead(notification)}>
                        Open →
                      </Link>
                    )}
                    {!notification.read && (
                      <button type="button" className="ghost-button compact"
                        disabled={busyId === notification.id}
                        onClick={() => markRead(notification)}>
                        {busyId === notification.id ? 'Saving…' : 'Mark read'}
                      </button>
                    )}
                  </div>
                </div>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}
