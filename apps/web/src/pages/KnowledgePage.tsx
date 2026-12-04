import { useEffect, useState } from 'react';
import { apiGet, apiPost, apiPut, can, isInternal } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDate, titleize } from '../lib/format';
import type { ArticleDetail, ArticleSummary } from '../lib/types';
import {
  Card, EmptyState, ErrorBanner, Field, LoadingBlock, Modal, PageHeader, StatusBadge,
} from '../components/ui';

interface ArticleForm {
  title: string;
  body: string;
}

export function KnowledgePage() {
  const { user } = useAuth();
  const [articles, setArticles] = useState<ArticleSummary[] | null>(null);
  const [selected, setSelected] = useState<ArticleDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [form, setForm] = useState<ArticleForm>({ title: '', body: '' });
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [showDrafts, setShowDrafts] = useState(isInternal(user));

  const write = can(user, 'knowledge:write');
  const publish = can(user, 'knowledge:publish');

  useEffect(() => {
    let cancelled = false;
    apiGet<ArticleSummary[]>(`/knowledge/articles?includeDrafts=${showDrafts}`)
      .then(({ data }) => {
        if (!cancelled) {
          setArticles(data);
        }
      })
      .catch((ex) => {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load the knowledge base');
        }
      });
    return () => {
      cancelled = true;
    };
  }, [showDrafts]);

  async function openArticle(article: ArticleSummary) {
    try {
      const { data } = await apiGet<ArticleDetail>(`/knowledge/articles/${article.id}`);
      setSelected(data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to load article');
    }
  }

  function startCreate() {
    setEditingId(null);
    setForm({ title: '', body: '' });
    setFormError(null);
    setEditorOpen(true);
  }

  function startEdit(article: ArticleDetail) {
    setEditingId(article.id);
    setForm({ title: article.title, body: article.body });
    setFormError(null);
    setEditorOpen(true);
  }

  async function save(event: React.FormEvent) {
    event.preventDefault();
    setFormError(null);
    setSubmitting(true);
    try {
      const result = editingId
        ? await apiPut<ArticleDetail>(`/knowledge/articles/${editingId}`, form)
        : await apiPost<ArticleDetail>('/knowledge/articles', form);
      setSelected(result.data);
      setEditorOpen(false);
      const list = await apiGet<ArticleSummary[]>(`/knowledge/articles?includeDrafts=${showDrafts}`);
      setArticles(list.data);
    } catch (ex) {
      setFormError(ex instanceof Error ? ex.message : 'Unable to save article');
    } finally {
      setSubmitting(false);
    }
  }

  async function publishArticle(article: ArticleDetail) {
    try {
      const { data } = await apiPost<ArticleDetail>(`/knowledge/articles/${article.id}/publish`);
      setSelected(data);
      const list = await apiGet<ArticleSummary[]>(`/knowledge/articles?includeDrafts=${showDrafts}`);
      setArticles(list.data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to publish article');
    }
  }

  async function archiveArticle(article: ArticleDetail) {
    try {
      const { data } = await apiPost<ArticleDetail>(`/knowledge/articles/${article.id}/archive`);
      setSelected(data);
      const list = await apiGet<ArticleSummary[]>(`/knowledge/articles?includeDrafts=${showDrafts}`);
      setArticles(list.data);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to archive article');
    }
  }

  return (
    <div className="stack">
      <PageHeader
        eyebrow="Operational knowledge"
        title="Knowledge base"
        description="Reusable resolutions and runbooks. Publishing captures an immutable revision for the audit trail."
        actions={write ? (
          <button type="button" className="primary-button" onClick={startCreate}>New article</button>
        ) : undefined}
      />

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

      {isInternal(user) && (
        <div className="filter-row compact">
          <label className="checkbox-field">
            <input type="checkbox" checked={showDrafts}
              onChange={(event) => setShowDrafts(event.target.checked)} />
            <span>Include drafts and archived articles</span>
          </label>
        </div>
      )}

      <div className="knowledge-layout">
        <div className="stack">
          {!articles ? <LoadingBlock label="Loading articles…" /> : articles.length === 0 ? (
            <EmptyState title="No knowledge articles" body="Capture the first resolution playbook." />
          ) : (
            articles.map((article) => (
              <button key={article.id} type="button"
                className={`article-row ${selected?.id === article.id ? 'selected' : ''}`}
                onClick={() => openArticle(article)}>
                <div>
                  <div className="article-title-line">
                    <strong>{article.title}</strong>
                    <StatusBadge value={article.status} />
                  </div>
                  <p className="muted small">
                    {article.authorName} · updated {formatDate(article.updatedAt)}
                    {article.publishedAt ? ` · published ${formatDate(article.publishedAt)}` : ''}
                  </p>
                </div>
                <span className="mono muted">v{article.version}</span>
              </button>
            ))
          )}
        </div>

        <Card className="article-view">
          {!selected ? (
            <EmptyState title="Select an article"
              body="Choose an article to read its resolution guidance." />
          ) : (
            <>
              <div className="card-heading">
                <div>
                  <p className="eyebrow">Article · {titleize(selected.status)}</p>
                  <h2>{selected.title}</h2>
                  <p className="muted small">
                    {selected.authorName} · version {selected.version}
                    {selected.publishedAt ? ` · published ${formatDate(selected.publishedAt)}` : ''}
                  </p>
                </div>
                <div className="badge-row">
                  {write && (
                    <button type="button" className="secondary-button compact"
                      onClick={() => startEdit(selected)}>Edit</button>
                  )}
                  {publish && selected.status !== 'PUBLISHED' && (
                    <button type="button" className="primary-button compact"
                      onClick={() => publishArticle(selected)}>Publish</button>
                  )}
                  {publish && selected.status === 'PUBLISHED' && (
                    <button type="button" className="ghost-button compact"
                      onClick={() => archiveArticle(selected)}>Archive</button>
                  )}
                </div>
              </div>
              <pre className="article-body">{selected.body}</pre>
            </>
          )}
        </Card>
      </div>

      {editorOpen && (
        <Modal title={editingId ? 'Edit article' : 'New article'} onClose={() => setEditorOpen(false)} wide>
          {formError && <ErrorBanner message={formError} onDismiss={() => setFormError(null)} />}
          <form onSubmit={save} className="form-stack">
            <Field label="Title">
              <input required value={form.title}
                onChange={(event) => setForm({ ...form, title: event.target.value })} />
            </Field>
            <Field label="Body" hint="Markdown is stored verbatim and rendered as plain text in this demo.">
              <textarea rows={14} required value={form.body}
                onChange={(event) => setForm({ ...form, body: event.target.value })} />
            </Field>
            <div className="form-actions">
              <button type="button" className="ghost-button" onClick={() => setEditorOpen(false)}>Cancel</button>
              <button type="submit" className="primary-button" disabled={submitting}>
                {submitting ? 'Saving…' : 'Save article'}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
