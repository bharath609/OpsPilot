import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiGet, apiPost, can } from '../lib/api';
import { useAuth } from '../lib/auth';
import type { CatalogItem } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader,
} from '../components/ui';

export function CatalogPage() {
  const { user } = useAuth();
  const [items, setItems] = useState<CatalogItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({ code: '', name: '', description: '', category: 'Hardware' });
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const manage = can(user, 'catalog:manage');

  useEffect(() => {
    let cancelled = false;
    apiGet<CatalogItem[]>('/request-catalog')
      .then(({ data }) => {
        if (!cancelled) {
          setItems(data);
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load the catalogue');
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
      const { data } = await apiPost<CatalogItem>('/request-catalog', form);
      setItems((current) => current ? [...current, data] : [data]);
      setOpen(false);
      setForm({ code: '', name: '', description: '', category: 'Hardware' });
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to create catalogue item');
    } finally {
      setSubmitting(false);
    }
  }

  const grouped = (items ?? []).reduce<Record<string, CatalogItem[]>>((groups, item) => {
    groups[item.category] = [...(groups[item.category] ?? []), item];
    return groups;
  }, {});

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Employee services"
        title="Service catalogue"
        description="Standard, reusable services with clear ownership. Requests raise a ticket and start the SLA clock."
        actions={manage ? (
          <button className="primary-button" type="button" onClick={() => setOpen(true)}>
            Add catalogue item
          </button>
        ) : (
          <Link to="/tickets?new=1" className="primary-button">Raise a request</Link>
        )}
      />

      {error && <ErrorBanner message={error} />}
      {!items ? <LoadingBlock label="Loading catalogue…" /> : items.length === 0 ? (
        <EmptyState title="No catalogue items yet"
          body="Create the first standard service offering."
          action={manage ? <button className="secondary-button" type="button"
            onClick={() => setOpen(true)}>Add item</button> : undefined} />
      ) : (
        Object.entries(grouped).map(([category, group]) => (
          <section key={category} className="stack">
            <div className="section-heading">
              <h2>{category}</h2>
              <span className="count-pill">{group.length}</span>
            </div>
            <div className="catalog-grid">
              {group.map((item) => (
                <Card key={item.id} className="catalog-card">
                  <div className="catalog-top">
                    <span className="catalog-glyph">{item.category.charAt(0)}</span>
                    <span className="mono muted">{item.code}</span>
                  </div>
                  <h3>{item.name}</h3>
                  <p className="muted">{item.description || 'No description.'}</p>
                  <div className="catalog-footer">
                    <span className={`badge ${item.active ? 'badge-success' : 'badge-muted'}`}>
                      {item.active ? 'Available' : 'Withdrawn'}
                    </span>
                    <Link className="text-link" to={`/tickets?new=1&catalog=${item.id}`}>
                      Request →
                    </Link>
                  </div>
                </Card>
              ))}
            </div>
          </section>
        ))
      )}

      {open && (
        <Modal title="Add catalogue item" onClose={() => setOpen(false)}>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={create} className="form-stack">
            <Field label="Code" hint="Short unique code, for example LAPTOP or ACCESS.">
              <input required value={form.code}
                onChange={(event) => setForm({ ...form, code: event.target.value })} />
            </Field>
            <Field label="Name">
              <input required value={form.name}
                onChange={(event) => setForm({ ...form, name: event.target.value })} />
            </Field>
            <Field label="Category">
              <select value={form.category}
                onChange={(event) => setForm({ ...form, category: event.target.value })}>
                <option>Hardware</option>
                <option>Software</option>
                <option>Access</option>
                <option>Workplace</option>
                <option>Other</option>
              </select>
            </Field>
            <Field label="Description">
              <textarea rows={4} value={form.description}
                onChange={(event) => setForm({ ...form, description: event.target.value })} />
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={submitting}>
                {submitting ? 'Saving…' : 'Create item'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
