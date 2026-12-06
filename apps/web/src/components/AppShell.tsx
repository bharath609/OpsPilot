import { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../lib/auth';
import { apiGet, can } from '../lib/api';
import type { User } from '../lib/types';
import { Avatar } from './ui';

interface NavItem {
  to: string;
  label: string;
  glyph: string;
  permission?: string;
  end?: boolean;
}

const navItems: NavItem[] = [
  { to: '/', label: 'Dashboard', glyph: '◫', end: true },
  { to: '/tickets', label: 'Tickets', glyph: '◈', permission: 'ticket:read' },
  { to: '/catalog', label: 'Service catalogue', glyph: '▤', permission: 'catalog:read' },
  { to: '/sla', label: 'SLA governance', glyph: '◷', permission: 'report:read' },
  { to: '/assets', label: 'Assets', glyph: '▣', permission: 'asset:read' },
  { to: '/changes', label: 'Changes', glyph: '⇄', permission: 'change:read' },
  { to: '/knowledge', label: 'Knowledge', glyph: '▥', permission: 'knowledge:read' },
  { to: '/audit', label: 'Audit trail', glyph: '⛓', permission: 'audit:read' },
  { to: '/admin', label: 'Administration', glyph: '⚙', permission: 'user:read' },
  { to: '/security', label: 'Security', glyph: '⚿' },
  { to: '/notifications', label: 'Notifications', glyph: '○' },
];

const titles: Record<string, string> = {
  '/': 'Operations dashboard',
  '/tickets': 'Tickets',
  '/catalog': 'Service catalogue',
  '/sla': 'SLA governance',
  '/assets': 'Assets',
  '/changes': 'Change management',
  '/knowledge': 'Knowledge base',
  '/audit': 'Audit trail',
  '/admin': 'Administration',
  '/security': 'Security',
  '/notifications': 'Notifications',
};

function visible(user: User, item: NavItem): boolean {
  return !item.permission || can(user, item.permission)
    || (item.permission === 'report:read' && can(user, 'sla:manage'));
}

export function AppShell() {
  const { user, logout } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const [unread, setUnread] = useState(0);
  const [menuOpen, setMenuOpen] = useState(false);

  useEffect(() => {
    setMenuOpen(false);
  }, [location.pathname]);

  useEffect(() => {
    let cancelled = false;
    async function loadUnread() {
      try {
        const { data } = await apiGet<{ count: number }>('/notifications/unread-count');
        if (!cancelled) {
          setUnread(data.count);
        }
      } catch {
        // Notifications are non-critical for shell rendering.
      }
    }
    loadUnread();
    const interval = window.setInterval(loadUnread, 60_000);
    return () => {
      cancelled = true;
      window.clearInterval(interval);
    };
  }, [location.pathname]);

  if (!user) {
    return null;
  }

  const currentTitle = titles[location.pathname]
    ?? (location.pathname.startsWith('/tickets/') ? 'Ticket detail' : 'OpsPilot');

  return (
    <div className="app-shell">
      <aside className={`sidebar ${menuOpen ? 'sidebar-open' : ''}`}>
        <Link to="/" className="brand">
          <span className="brand-mark">OP</span>
          <div>
            <strong>OpsPilot</strong>
            <span>{user.tenantName}</span>
          </div>
        </Link>

        <nav className="nav">
          {navItems.filter((item) => visible(user, item)).map((item) => (
            <NavLink key={item.to} to={item.to} end={item.end}
              className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}>
              <span className="nav-glyph">{item.glyph}</span>
              <span>{item.label}</span>
              {item.to === '/notifications' && unread > 0 && (
                <span className="nav-count">{unread > 99 ? '99+' : unread}</span>
              )}
            </NavLink>
          ))}
        </nav>

        <div className="sidebar-footer">
          <div className="user-card">
            <Avatar name={user.displayName} />
            <div className="user-meta">
              <strong>{user.displayName}</strong>
              <span>{user.roles.join(' · ')}</span>
            </div>
          </div>
          <button type="button" className="ghost-button full" onClick={async () => {
            await logout();
            navigate('/login', { replace: true });
          }}>
            Sign out
          </button>
        </div>
      </aside>

      <div className="main-area">
        <header className="topbar">
          <button type="button" className="icon-button mobile-menu" aria-label="Toggle navigation"
            onClick={() => setMenuOpen((open) => !open)}>
            ☰
          </button>
          <div>
            <p className="topbar-tenant">{user.tenantName} · {user.tenantSlug}</p>
            <h2>{currentTitle}</h2>
          </div>
          <div className="topbar-actions">
            <Link to="/notifications" className="icon-button notification-button" aria-label="Notifications">
              ○
              {unread > 0 && <span className="notification-dot" />}
            </Link>
            <Link to="/tickets?new=1" className="primary-button">New ticket</Link>
          </div>
        </header>
        <main className="content">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
