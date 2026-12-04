import { useEffect, useMemo, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { apiGet, apiPost, can } from '../lib/api';
import { useAuth } from '../lib/auth';
import { duration, formatDate, relativeTime, titleize } from '../lib/format';
import type { AdminUser, CommentView, TeamView, TicketDetail } from '../lib/types';
import {
  Avatar, Card, ErrorBanner, Field, LoadingBlock, PageHeader, PriorityBadge, StatusBadge,
} from '../components/ui';

export function TicketDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { user } = useAuth();
  const [ticket, setTicket] = useState<TicketDetail | null>(null);
  const [etag, setEtag] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [teams, setTeams] = useState<TeamView[]>([]);
  const [commentBody, setCommentBody] = useState('');
  const [commentVisibility, setCommentVisibility] = useState('REQUESTER');
  const [commentError, setCommentError] = useState<string | null>(null);
  const [assigneeId, setAssigneeId] = useState('');
  const [teamId, setTeamId] = useState('');

  const canAssign = can(user, 'ticket:assign') || can(user, 'ticket:reassign');
  const canReassign = can(user, 'ticket:reassign');
  const agentView = can(user, 'ticket:transition');

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const { data, etag: versionTag } = await apiGet<TicketDetail>(`/tickets/${id}`);
        if (!cancelled) {
          setTicket(data);
          setEtag(versionTag);
          setAssigneeId(data.assigneeId ?? '');
          setTeamId(data.teamId ?? '');
        }
      } catch (ex) {
        if (!cancelled) {
          setError(ex instanceof Error ? ex.message : 'Unable to load ticket');
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [id]);

  useEffect(() => {
    if (!canReassign) {
      return;
    }
    let cancelled = false;
    Promise.all([apiGet<AdminUser[]>('/users'), apiGet<TeamView[]>('/teams')])
      .then(([userResult, teamResult]) => {
        if (!cancelled) {
          setUsers(userResult.data);
          setTeams(teamResult.data);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [canReassign]);

  const assigneeOptions = useMemo(() => {
    if (canReassign) {
      return users;
    }
    return user ? [{
      id: user.id, email: user.email, displayName: user.displayName,
      status: 'ACTIVE', roles: user.roles,
    }] : [];
  }, [canReassign, users, user]);

  if (error) {
    return (
      <div className="stack">
        <Link to="/tickets" className="text-link">← Back to tickets</Link>
        <ErrorBanner message={error} />
      </div>
    );
  }
  if (!ticket) {
    return <LoadingBlock label="Loading ticket…" />;
  }

  async function transition(target: string) {
    setBusy(true);
    setError(null);
    try {
      const { data, etag: versionTag } = await apiPost<TicketDetail>(
        `/tickets/${ticket!.id}/transitions`, { status: target }, etag);
      setTicket(data);
      setEtag(versionTag);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to update ticket');
    } finally {
      setBusy(false);
    }
  }

  async function assign() {
    setBusy(true);
    setError(null);
    try {
      const { data, etag: versionTag } = await apiPost<TicketDetail>(
        `/tickets/${ticket!.id}/assignments`,
        { assigneeId: assigneeId || null, teamId: teamId || null },
        etag);
      setTicket(data);
      setEtag(versionTag);
    } catch (ex) {
      setError(ex instanceof Error ? ex.message : 'Unable to assign ticket');
    } finally {
      setBusy(false);
    }
  }

  async function addComment(event: React.FormEvent) {
    event.preventDefault();
    if (!commentBody.trim()) {
      return;
    }
    setCommentError(null);
    try {
      const { data } = await apiPost<CommentView>(`/tickets/${ticket!.id}/comments`,
        { body: commentBody, visibility: commentVisibility });
      setTicket({ ...ticket!, comments: [...ticket!.comments, data] });
      setCommentBody('');
      if (agentView) {
        const refreshed = await apiGet<TicketDetail>(`/tickets/${ticket!.id}`);
        setTicket(refreshed.data);
        setEtag(refreshed.etag);
      }
    } catch (ex) {
      setCommentError(ex instanceof Error ? ex.message : 'Unable to add comment');
    }
  }

  return (
    <div className="stack">
      <div className="breadcrumb">
        <Link to="/tickets" className="text-link">Tickets</Link>
        <span>/</span>
        <span className="mono">#{ticket.number}</span>
      </div>

      <PageHeader
        eyebrow={`${titleize(ticket.kind)} · raised ${relativeTime(ticket.createdAt)}`}
        title={ticket.summary}
        description={`Requester ${ticket.requesterName}${ticket.teamName ? ` · ${ticket.teamName}` : ''}`}
        actions={(
          <div className="badge-row">
            <PriorityBadge value={ticket.priority} />
            <StatusBadge value={ticket.status} />
            {ticket.majorIncident && <span className="badge badge-danger">Major incident</span>}
          </div>
        )}
      />

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

      <div className="ticket-layout">
        <div className="stack">
          <Card>
            <p className="eyebrow">Description</p>
            <p className="prose">{ticket.description || 'No description was provided.'}</p>
            <div className="meta-grid">
              <div><span>Impact</span><strong>{titleize(ticket.impact)}</strong></div>
              <div><span>Urgency</span><strong>{titleize(ticket.urgency)}</strong></div>
              <div><span>Assignee</span><strong>{ticket.assigneeName ?? 'Unassigned'}</strong></div>
              <div><span>Team</span><strong>{ticket.teamName ?? 'Unassigned'}</strong></div>
              <div><span>First response</span><strong>{formatDate(ticket.firstResponseAt)}</strong></div>
              <div><span>Resolved</span><strong>{formatDate(ticket.resolvedAt)}</strong></div>
            </div>
          </Card>

          <Card>
            <div className="card-heading">
              <div>
                <p className="eyebrow">Conversation</p>
                <h2>{ticket.comments.length} updates</h2>
              </div>
            </div>
            {ticket.comments.length === 0 ? (
              <p className="muted">No comments yet.</p>
            ) : (
              <ul className="comment-list">
                {ticket.comments.map((comment) => (
                  <li key={comment.id} className="comment">
                    <Avatar name={comment.authorName} size="sm" />
                    <div className="comment-body">
                      <div className="comment-meta">
                        <strong>{comment.authorName}</strong>
                        <span className="muted">{formatDate(comment.createdAt)}</span>
                        {comment.visibility === 'INTERNAL' && (
                          <span className="badge badge-warning">Internal</span>
                        )}
                      </div>
                      <p>{comment.body}</p>
                    </div>
                  </li>
                ))}
              </ul>
            )}

            <form onSubmit={addComment} className="form-stack comment-form">
              {commentError && <ErrorBanner message={commentError} />}
              <Field label="Add an update">
                <textarea rows={3} value={commentBody}
                  onChange={(event) => setCommentBody(event.target.value)}
                  placeholder={agentView
                    ? 'Share progress, a workaround, or the resolution…'
                    : 'Add more detail for the service desk…'} />
              </Field>
              <div className="form-actions spread">
                {agentView ? (
                  <select value={commentVisibility}
                    onChange={(event) => setCommentVisibility(event.target.value)}>
                    <option value="REQUESTER">Visible to requester</option>
                    <option value="INTERNAL">Internal note</option>
                  </select>
                ) : <span />}
                <button type="submit" className="primary-button" disabled={!commentBody.trim()}>
                  Post update
                </button>
              </div>
            </form>
          </Card>
        </div>

        <div className="stack">
          <Card className="sla-card">
            <div className="card-heading">
              <div>
                <p className="eyebrow">SLA clock</p>
                <h2>{ticket.sla?.policyName ?? 'No policy'}</h2>
              </div>
              <StatusBadge value={ticket.sla?.status} />
            </div>
            {ticket.sla ? (
              <>
                <div className="sla-track">
                  <div>
                    <span>Response</span>
                    <StatusBadge value={ticket.sla.responseState} />
                    <p className="muted small">Due {formatDate(ticket.sla.responseDueAt)}</p>
                    <strong>{duration(ticket.sla.responseRemainingMinutes)}</strong>
                  </div>
                  <div>
                    <span>Resolution</span>
                    <StatusBadge value={ticket.sla.resolutionState} />
                    <p className="muted small">Due {formatDate(ticket.sla.resolutionDueAt)}</p>
                    <strong>{duration(ticket.sla.resolutionRemainingMinutes)}</strong>
                  </div>
                </div>
                {ticket.sla.pausedAt && (
                  <p className="muted small">Clock paused {relativeTime(ticket.sla.pausedAt)}.</p>
                )}
              </>
            ) : (
              <p className="muted">No SLA clock has been created for this ticket.</p>
            )}
          </Card>

          {agentView && (
            <Card>
              <p className="eyebrow">Next action</p>
              <h2>Move the ticket</h2>
              <div className="action-list">
                {ticket.nextStates.length === 0 && (
                  <p className="muted">
                    {!ticket.assigneeId && (ticket.status === 'NEW' || ticket.status === 'TRIAGED')
                      ? 'Assign the ticket to unlock the next actions.'
                      : 'No further transitions.'}
                  </p>
                )}
                {ticket.nextStates.map((target) => (
                  <button key={target} type="button" className="secondary-button full"
                    disabled={busy} onClick={() => transition(target)}>
                    {titleize(target)}
                  </button>
                ))}
              </div>
              {canAssign && (
                <div className="assign-panel">
                  <Field label="Assignee">
                    <select value={assigneeId}
                      onChange={(event) => setAssigneeId(event.target.value)}>
                      <option value="">Unassigned</option>
                      {assigneeOptions.map((option) => (
                        <option key={option.id} value={option.id}>{option.displayName}</option>
                      ))}
                    </select>
                  </Field>
                  {canReassign && (
                    <Field label="Team">
                      <select value={teamId} onChange={(event) => setTeamId(event.target.value)}>
                        <option value="">No team</option>
                        {teams.map((team) => (
                          <option key={team.id} value={team.id}>{team.name}</option>
                        ))}
                      </select>
                    </Field>
                  )}
                  <button type="button" className="primary-button full" disabled={busy}
                    onClick={assign}>
                    {busy ? 'Saving…' : 'Save assignment'}
                  </button>
                </div>
              )}
            </Card>
          )}

          <Card>
            <p className="eyebrow">Audit metadata</p>
            <div className="meta-grid single">
              <div><span>Ticket</span><strong className="mono">#{ticket.number}</strong></div>
              <div><span>Version</span><strong>{ticket.version}</strong></div>
              <div><span>Created</span><strong>{formatDate(ticket.createdAt)}</strong></div>
              <div><span>Updated</span><strong>{formatDate(ticket.updatedAt)}</strong></div>
              <div><span>Requester</span><strong>{ticket.requesterName}</strong></div>
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
}
