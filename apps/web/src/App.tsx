import type { ReactNode } from 'react';
import { Link, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AppShell } from './components/AppShell';
import { useAuth } from './lib/auth';
import { LoginPage } from './pages/LoginPage';
import { DashboardPage } from './pages/DashboardPage';
import { TicketsPage } from './pages/TicketsPage';
import { TicketDetailPage } from './pages/TicketDetailPage';
import { CatalogPage } from './pages/CatalogPage';
import { SlaPage } from './pages/SlaPage';
import { AssetsPage } from './pages/AssetsPage';
import { ChangesPage } from './pages/ChangesPage';
import { KnowledgePage } from './pages/KnowledgePage';
import { AuditPage } from './pages/AuditPage';
import { AdminPage } from './pages/AdminPage';
import { NotificationsPage } from './pages/NotificationsPage';
import { SecurityPage } from './pages/SecurityPage';

function RequireAuth({ children }: { children: ReactNode }) {
  const { user, loading } = useAuth();
  const location = useLocation();
  if (loading) {
    return (
      <div className="boot-screen">
        <span className="brand-mark">OP</span>
        <p>Restoring your session…</p>
      </div>
    );
  }
  if (!user) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  }
  return children;
}

function NotFoundPage() {
  return (
    <div className="empty-state">
      <div className="empty-icon">404</div>
      <h3>Page not found</h3>
      <p>The page you asked for does not exist.</p>
      <Link className="primary-button" to="/">Back to dashboard</Link>
    </div>
  );
}

export function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth><AppShell /></RequireAuth>}>
        <Route index element={<DashboardPage />} />
        <Route path="/tickets" element={<TicketsPage />} />
        <Route path="/tickets/:id" element={<TicketDetailPage />} />
        <Route path="/catalog" element={<CatalogPage />} />
        <Route path="/sla" element={<SlaPage />} />
        <Route path="/assets" element={<AssetsPage />} />
        <Route path="/changes" element={<ChangesPage />} />
        <Route path="/knowledge" element={<KnowledgePage />} />
        <Route path="/audit" element={<AuditPage />} />
        <Route path="/admin" element={<AdminPage />} />
        <Route path="/notifications" element={<NotificationsPage />} />
        <Route path="/security" element={<SecurityPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
