import type { ReactNode } from 'react';
import { titleize } from '../lib/format';

export function PageHeader({ eyebrow, title, actions, description }: {
  eyebrow?: string;
  title: string;
  description?: string;
  actions?: ReactNode;
}) {
  return (
    <header className="page-header">
      <div>
        {eyebrow && <p className="eyebrow">{eyebrow}</p>}
        <h1>{title}</h1>
        {description && <p className="page-description">{description}</p>}
      </div>
      {actions && <div className="page-actions">{actions}</div>}
    </header>
  );
}

const statusClass: Record<string, string> = {
  NEW: 'badge-neutral',
  TRIAGED: 'badge-info',
  ASSIGNED: 'badge-info',
  IN_PROGRESS: 'badge-accent',
  PENDING_REQUESTER: 'badge-warning',
  PENDING_VENDOR: 'badge-warning',
  RESOLVED: 'badge-success',
  CLOSED: 'badge-muted',
  RUNNING: 'badge-accent',
  AT_RISK: 'badge-warning',
  BREACHED: 'badge-danger',
  MET: 'badge-success',
  PAUSED: 'badge-warning',
  CANCELLED: 'badge-muted',
  DRAFT: 'badge-neutral',
  PUBLISHED: 'badge-success',
  ARCHIVED: 'badge-muted',
  SUBMITTED: 'badge-info',
  APPROVED: 'badge-success',
  REJECTED: 'badge-danger',
  IMPLEMENTED: 'badge-accent',
  IN_STOCK: 'badge-info',
  IN_USE: 'badge-success',
  IN_REPAIR: 'badge-warning',
  RETIRED: 'badge-muted',
  PENDING: 'badge-warning',
};

export function StatusBadge({ value, label }: { value?: string | null; label?: string }) {
  if (!value) {
    return <span className="badge badge-muted">—</span>;
  }
  return <span className={`badge ${statusClass[value] ?? 'badge-neutral'}`}>{label ?? titleize(value)}</span>;
}

export function PriorityBadge({ value }: { value: string }) {
  return <span className={`priority priority-${value.toLowerCase()}`}>{value}</span>;
}

export function Card({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <section className={`card ${className}`}>{children}</section>;
}

export function StatCard({ label, value, hint, tone = 'default' }: {
  label: string;
  value: ReactNode;
  hint?: string;
  tone?: 'default' | 'accent' | 'warning' | 'danger' | 'success';
}) {
  return (
    <div className={`stat-card stat-${tone}`}>
      <p className="stat-label">{label}</p>
      <p className="stat-value">{value}</p>
      {hint && <p className="stat-hint">{hint}</p>}
    </div>
  );
}

export function EmptyState({ title, body, action }: { title: string; body?: string; action?: ReactNode }) {
  return (
    <div className="empty-state">
      <div className="empty-icon">◇</div>
      <h3>{title}</h3>
      {body && <p>{body}</p>}
      {action}
    </div>
  );
}

export function LoadingBlock({ label = 'Loading…' }: { label?: string }) {
  return (
    <div className="loading-block">
      <span className="spinner" />
      <span>{label}</span>
    </div>
  );
}

export function ErrorBanner({ message, onDismiss }: { message: string; onDismiss?: () => void }) {
  return (
    <div className="error-banner" role="alert">
      <span>{message}</span>
      {onDismiss && (
        <button type="button" className="ghost-button compact" onClick={onDismiss}>
          Dismiss
        </button>
      )}
    </div>
  );
}

export function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
    </label>
  );
}

export function Avatar({ name, size = 'md' }: { name: string; size?: 'sm' | 'md' }) {
  const letters = name.split(/\s+/).slice(0, 2).map((part) => part.charAt(0).toUpperCase()).join('');
  return <span className={`avatar avatar-${size}`}>{letters || '?'}</span>;
}

export function Modal({ title, children, onClose, wide = false }: {
  title: string;
  children: ReactNode;
  onClose: () => void;
  wide?: boolean;
}) {
  return (
    <div className="modal-backdrop" role="presentation" onMouseDown={onClose}>
      <div className={`modal ${wide ? 'modal-wide' : ''}`} role="dialog" aria-modal="true"
        aria-label={title} onMouseDown={(event) => event.stopPropagation()}>
        <div className="modal-header">
          <h2>{title}</h2>
          <button type="button" className="icon-button" onClick={onClose} aria-label="Close">×</button>
        </div>
        <div className="modal-body">{children}</div>
      </div>
    </div>
  );
}
