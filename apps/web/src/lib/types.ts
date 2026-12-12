export interface User {
  id: string;
  tenantId: string;
  tenantSlug: string;
  tenantName: string;
  email: string;
  displayName: string;
  roles: string[];
  permissions: string[];
}

export interface LoginResponse {
  accessToken?: string;
  expiresIn?: number;
  user?: User;
  mfaRequired?: boolean;
  mfaEnrollmentRequired?: boolean;
  mfaToken?: string;
  recoveryCodes?: string[];
}

export interface MfaStatus {
  enabled: boolean;
  pending: boolean;
  enrolledAt?: string;
}

export interface MfaEnrollment {
  secret: string;
  otpauthUri: string;
}

export interface CursorPage<T> {
  items: T[];
  nextCursor: string | null;
}

export interface SlaClock {
  id: string;
  ticketId: string;
  policyId: string;
  policyName: string;
  responseDueAt: string;
  resolutionDueAt: string;
  firstResponseAt?: string;
  responseBreachedAt?: string;
  resolutionBreachedAt?: string;
  responseRemainingMinutes: number;
  resolutionRemainingMinutes: number;
  responseState: string;
  resolutionState: string;
  status: string;
  pausedAt?: string;
  createdAt: string;
}

export interface CommentView {
  id: string;
  authorId: string;
  authorName: string;
  body: string;
  visibility: string;
  createdAt: string;
}

export interface TicketSummary {
  id: string;
  number: number;
  kind: string;
  status: string;
  priority: string;
  impact: string;
  urgency: string;
  requesterId: string;
  requesterName: string;
  assigneeId?: string;
  assigneeName?: string;
  teamId?: string;
  teamName?: string;
  summary: string;
  majorIncident: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
  slaState?: string;
  responseDueAt?: string;
  resolutionDueAt?: string;
  responseRemainingMinutes?: number;
  resolutionRemainingMinutes?: number;
}

export interface TicketDetail extends TicketSummary {
  description: string;
  catalogItemId?: string;
  firstResponseAt?: string;
  resolvedAt?: string;
  closedAt?: string;
  comments: CommentView[];
  nextStates: string[];
  sla: SlaClock | null;
}

export interface CatalogItem {
  id: string;
  code: string;
  name: string;
  description: string;
  category: string;
  active: boolean;
}

export interface SlaPolicy {
  id: string;
  name: string;
  kind: string;
  priority: string;
  responseMinutes: number;
  resolutionMinutes: number;
  calendarId: string;
  active: boolean;
}

export interface SlaCalendar {
  id: string;
  name: string;
  timezone: string;
  workdayStart: string;
  workdayEnd: string;
  workdays: string;
}

export interface SlaStats {
  running: number;
  atRisk: number;
  breached: number;
  met: number;
  compliancePercent: number;
}

export interface TicketStats {
  total: number;
  open: number;
  unassigned: number;
  majorIncidents: number;
  byStatus: Record<string, number>;
  byPriority: Record<string, number>;
  averageResolutionHours: number;
}

export interface RecentTicket {
  id: string;
  number: number;
  summary: string;
  kind: string;
  status: string;
  priority: string;
  updatedAt: string;
}

export interface Dashboard {
  tickets: TicketStats | null;
  sla: SlaStats | null;
  recent: RecentTicket[];
  unreadNotifications: number;
  myTickets: TicketSummary[];
}

export interface Asset {
  id: string;
  tag: string;
  name: string;
  modelId?: string;
  modelName?: string;
  status: string;
  ownerId?: string;
  ownerName?: string;
  location?: string;
  purchasedAt?: string;
  updatedAt: string;
  version: number;
}

export interface AssetModel {
  id: string;
  name: string;
  vendor: string;
  category: string;
}

export interface Approval {
  id: string;
  approverId: string;
  approverName: string;
  decision: string;
  comment?: string;
  decidedAt?: string;
}

export interface ChangeRequest {
  id: string;
  number: number;
  title: string;
  description: string;
  risk: string;
  status: string;
  scheduledStart?: string;
  scheduledEnd?: string;
  implementationPlan: string;
  rollbackPlan: string;
  requesterId: string;
  requesterName: string;
  createdAt: string;
  updatedAt: string;
  version: number;
  approvals: Approval[];
}

export interface ArticleSummary {
  id: string;
  slug: string;
  title: string;
  status: string;
  authorId: string;
  authorName: string;
  publishedAt?: string;
  updatedAt: string;
  version: number;
}

export interface ArticleDetail extends ArticleSummary {
  body: string;
  reviewerId?: string;
  createdAt: string;
}

export interface AuditEvent {
  id: string;
  actorId?: string;
  action: string;
  entityType: string;
  entityId?: string;
  summary: string;
  beforeHash?: string;
  afterHash?: string;
  prevHash?: string;
  hash: string;
  correlationId?: string;
  occurredAt: string;
}

export interface NotificationView {
  id: string;
  kind: string;
  title: string;
  body: string;
  linkUrl?: string;
  read: boolean;
  createdAt: string;
}

export interface AdminUser {
  id: string;
  email: string;
  displayName: string;
  status: string;
  roles: string[];
  mfaEnabled: boolean;
}

export interface TeamView {
  id: string;
  tenantId: string;
  name: string;
  leadId?: string;
  memberCount: number;
}

export interface TenantView {
  id: string;
  slug: string;
  name: string;
  status: string;
  plan: string;
  requireMfa: boolean;
  ssoMode: 'DISABLED' | 'LINK_ONLY' | 'AUTO_PROVISION';
  ssoDefaultRole: string;
  passwordLoginEnabled: boolean;
  ssoEmailDomain: string | null;
}

export interface OidcConfig {
  enabled: boolean;
  providerName?: string | null;
}

export interface LinkedIdentity {
  id: string;
  issuer: string;
  email?: string | null;
  linkedAt: string;
  lastLoginAt?: string | null;
}
