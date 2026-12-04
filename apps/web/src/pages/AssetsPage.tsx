import { useEffect, useState } from 'react';
import { apiGet, apiPost, can } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDay, titleize } from '../lib/format';
import type { Asset, AssetModel } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader, StatCard, StatusBadge,
} from '../components/ui';

export function AssetsPage() {
  const { user } = useAuth();
  const [assets, setAssets] = useState<Asset[] | null>(null);
  const [models, setModels] = useState<AssetModel[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({
    tag: '', name: '', modelId: '', status: 'IN_STOCK', location: '',
    purchasedAt: new Date().toISOString().slice(0, 10),
  });
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const write = can(user, 'asset:write');

  useEffect(() => {
    let cancelled = false;
    Promise.all([apiGet<Asset[]>('/assets'), apiGet<AssetModel[]>('/asset-models')])
      .then(([assetResult, modelResult]) => {
        if (!cancelled) {
          setAssets(assetResult.data);
          setModels(modelResult.data);
          setForm((current) => ({
            ...current,
            modelId: current.modelId || modelResult.data[0]?.id || '',
          }));
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load assets');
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
      const { data } = await apiPost<Asset>('/assets', {
        ...form,
        modelId: form.modelId || null,
        purchasedAt: form.purchasedAt || null,
      });
      setAssets((current) => current ? [...current, data] : [data]);
      setOpen(false);
      setForm({ ...form, tag: '', name: '', location: '' });
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to register asset');
    } finally {
      setSubmitting(false);
    }
  }

  if (error) {
    return <ErrorBanner message={error} />;
  }
  if (!assets) {
    return <LoadingBlock label="Loading asset register…" />;
  }

  const inUse = assets.filter((asset) => asset.status === 'IN_USE').length;
  const inStock = assets.filter((asset) => asset.status === 'IN_STOCK').length;
  const repair = assets.filter((asset) => asset.status === 'IN_REPAIR').length;

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Configuration management"
        title="Asset register"
        description="Hardware, network equipment, and SaaS subscriptions with ownership and lifecycle state."
        actions={write ? (
          <button type="button" className="primary-button" onClick={() => setOpen(true)}>
            Register asset
          </button>
        ) : undefined}
      />

      <div className="stat-grid">
        <StatCard label="Total assets" value={assets.length} tone="accent" />
        <StatCard label="In use" value={inUse} tone="success" />
        <StatCard label="In stock" value={inStock} />
        <StatCard label="In repair" value={repair} tone={repair > 0 ? 'warning' : 'default'} />
      </div>

      <Card className="flush-card">
        <div className="card-heading padded">
          <div>
            <p className="eyebrow">Inventory</p>
            <h2>Registered assets</h2>
          </div>
        </div>
        {assets.length === 0 ? (
          <EmptyState title="No assets registered" />
        ) : (
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Tag</th><th>Name</th><th>Model</th><th>Status</th><th>Owner</th>
                  <th>Location</th><th>Purchased</th>
                </tr>
              </thead>
              <tbody>
                {assets.map((asset) => (
                  <tr key={asset.id}>
                    <td className="mono">{asset.tag}</td>
                    <td><strong>{asset.name}</strong></td>
                    <td className="muted">{asset.modelName ?? '—'}</td>
                    <td><StatusBadge value={asset.status} /></td>
                    <td className="muted">{asset.ownerName ?? 'Unassigned'}</td>
                    <td className="muted">{asset.location ?? '—'}</td>
                    <td className="muted nowrap">{formatDay(asset.purchasedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <section className="stack">
        <div className="section-heading">
          <h2>Asset models</h2>
          <span className="count-pill">{models.length}</span>
        </div>
        <div className="catalog-grid">
          {models.map((model) => (
            <Card key={model.id} className="catalog-card">
              <p className="eyebrow">{model.category}</p>
              <h3>{model.name}</h3>
              <p className="muted">{model.vendor}</p>
            </Card>
          ))}
        </div>
      </section>

      {open && (
        <Modal title="Register asset" onClose={() => setOpen(false)}>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={create} className="form-stack">
            <div className="form-grid">
              <Field label="Asset tag">
                <input required value={form.tag}
                  onChange={(event) => setForm({ ...form, tag: event.target.value })}
                  placeholder="ACME-LT-006" />
              </Field>
              <Field label="Status">
                <select value={form.status}
                  onChange={(event) => setForm({ ...form, status: event.target.value })}>
                  {['IN_STOCK', 'IN_USE', 'IN_REPAIR', 'RETIRED'].map((status) => (
                    <option key={status} value={status}>{titleize(status)}</option>
                  ))}
                </select>
              </Field>
            </div>
            <Field label="Name">
              <input required value={form.name}
                onChange={(event) => setForm({ ...form, name: event.target.value })}
                placeholder="Dell Latitude - new starter" />
            </Field>
            <Field label="Model">
              <select value={form.modelId}
                onChange={(event) => setForm({ ...form, modelId: event.target.value })}>
                <option value="">No model</option>
                {models.map((model) => (
                  <option key={model.id} value={model.id}>{model.vendor} {model.name}</option>
                ))}
              </select>
            </Field>
            <div className="form-grid">
              <Field label="Location">
                <input value={form.location}
                  onChange={(event) => setForm({ ...form, location: event.target.value })}
                  placeholder="London Office / 2F" />
              </Field>
              <Field label="Purchased">
                <input type="date" value={form.purchasedAt}
                  onChange={(event) => setForm({ ...form, purchasedAt: event.target.value })} />
              </Field>
            </div>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={submitting}>
                {submitting ? 'Registering…' : 'Register asset'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
