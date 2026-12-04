-- OpsPilot baseline schema.
-- Portable across PostgreSQL 16 and H2 (PostgreSQL compatibility mode).
-- Flyway owns the schema; Hibernate never auto-updates it.

CREATE TABLE tenant (
    id UUID PRIMARY KEY,
    slug VARCHAR(80) NOT NULL,
    name VARCHAR(200) NOT NULL,
    status VARCHAR(40) NOT NULL,
    plan VARCHAR(40) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_tenant_slug UNIQUE (slug)
);

CREATE TABLE department (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    name VARCHAR(160) NOT NULL
);

CREATE TABLE team (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    department_id UUID,
    name VARCHAR(160) NOT NULL,
    lead_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_team_tenant ON team (tenant_id);

CREATE TABLE team_member (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    team_id UUID NOT NULL,
    user_id UUID NOT NULL,
    CONSTRAINT uk_team_member UNIQUE (team_id, user_id)
);
CREATE INDEX idx_team_member_user ON team_member (tenant_id, user_id);

CREATE TABLE app_user (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    external_subject VARCHAR(200),
    email VARCHAR(240) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    password_hash VARCHAR(240) NOT NULL,
    status VARCHAR(40) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_user_tenant_email UNIQUE (tenant_id, email)
);
CREATE INDEX idx_user_tenant ON app_user (tenant_id);

CREATE TABLE role (
    id UUID PRIMARY KEY,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(120) NOT NULL,
    CONSTRAINT uk_role_code UNIQUE (code)
);

CREATE TABLE user_role (
    user_id UUID NOT NULL,
    role_id UUID NOT NULL,
    CONSTRAINT pk_user_role PRIMARY KEY (user_id, role_id)
);

CREATE TABLE refresh_token (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    token_hash VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_refresh_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_user ON refresh_token (user_id);

CREATE TABLE audit_event (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    actor_id UUID,
    action VARCHAR(120) NOT NULL,
    entity_type VARCHAR(80) NOT NULL,
    entity_id UUID,
    summary VARCHAR(500),
    before_hash VARCHAR(64),
    after_hash VARCHAR(64),
    prev_hash VARCHAR(64) NOT NULL,
    hash VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(80),
    client_ip VARCHAR(60),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_audit_tenant_time ON audit_event (tenant_id, occurred_at);

CREATE TABLE notification (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    kind VARCHAR(60) NOT NULL,
    title VARCHAR(240) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    link_url VARCHAR(300),
    read_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_notification_user ON notification (tenant_id, user_id, created_at);

CREATE TABLE outbox_event (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    schema_version INTEGER NOT NULL,
    aggregate_type VARCHAR(80) NOT NULL,
    aggregate_id UUID NOT NULL,
    payload TEXT NOT NULL,
    correlation_id VARCHAR(80),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    attempts INTEGER NOT NULL DEFAULT 0,
    last_error VARCHAR(1000)
);
CREATE INDEX idx_outbox_unpublished ON outbox_event (published_at, occurred_at);

CREATE TABLE idempotency_record (
    id UUID PRIMARY KEY,
    tenant_id UUID,
    idempotency_key VARCHAR(120) NOT NULL,
    endpoint VARCHAR(200) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status INTEGER,
    response_body TEXT,
    content_type VARCHAR(120),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_idempotency_key UNIQUE (tenant_id, endpoint, idempotency_key)
);

CREATE TABLE business_calendar (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    name VARCHAR(160) NOT NULL,
    timezone VARCHAR(60) NOT NULL,
    workday_start TIME NOT NULL,
    workday_end TIME NOT NULL,
    workdays VARCHAR(120) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_calendar_tenant ON business_calendar (tenant_id);

CREATE TABLE holiday (
    id UUID PRIMARY KEY,
    calendar_id UUID NOT NULL,
    tenant_id UUID NOT NULL,
    holiday_date DATE NOT NULL,
    name VARCHAR(160) NOT NULL,
    CONSTRAINT uk_holiday_calendar_date UNIQUE (calendar_id, holiday_date)
);

CREATE TABLE sla_policy (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    name VARCHAR(160) NOT NULL,
    kind VARCHAR(40) NOT NULL,
    priority VARCHAR(8) NOT NULL,
    response_minutes BIGINT NOT NULL,
    resolution_minutes BIGINT NOT NULL,
    calendar_id UUID NOT NULL,
    active BOOLEAN NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_sla_policy_tenant ON sla_policy (tenant_id, priority);

CREATE TABLE sla_clock (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    ticket_id UUID NOT NULL,
    policy_id UUID NOT NULL,
    response_due_at TIMESTAMP WITH TIME ZONE NOT NULL,
    resolution_due_at TIMESTAMP WITH TIME ZONE NOT NULL,
    first_response_at TIMESTAMP WITH TIME ZONE,
    response_breached_at TIMESTAMP WITH TIME ZONE,
    resolution_breached_at TIMESTAMP WITH TIME ZONE,
    response_warning_at TIMESTAMP WITH TIME ZONE,
    resolution_warning_at TIMESTAMP WITH TIME ZONE,
    status VARCHAR(20) NOT NULL,
    paused_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_sla_clock_ticket UNIQUE (ticket_id)
);
CREATE INDEX idx_sla_clock_tenant ON sla_clock (tenant_id, status);

CREATE TABLE ticket_sequence (
    tenant_id UUID PRIMARY KEY,
    next_number BIGINT NOT NULL
);

CREATE TABLE ticket (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    number BIGINT NOT NULL,
    kind VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    priority VARCHAR(8) NOT NULL,
    impact VARCHAR(12) NOT NULL,
    urgency VARCHAR(12) NOT NULL,
    requester_id UUID NOT NULL,
    assignee_id UUID,
    team_id UUID,
    summary VARCHAR(240) NOT NULL,
    description TEXT NOT NULL,
    major_incident BOOLEAN NOT NULL,
    catalog_item_id UUID,
    first_response_at TIMESTAMP WITH TIME ZONE,
    resolved_at TIMESTAMP WITH TIME ZONE,
    closed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_ticket_number UNIQUE (tenant_id, number)
);
CREATE INDEX idx_ticket_tenant_status_updated ON ticket (tenant_id, status, updated_at);
CREATE INDEX idx_ticket_tenant_assignee_status ON ticket (tenant_id, assignee_id, status);
CREATE INDEX idx_ticket_tenant_team ON ticket (tenant_id, team_id);

CREATE TABLE ticket_comment (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    ticket_id UUID NOT NULL,
    author_id UUID NOT NULL,
    body TEXT NOT NULL,
    visibility VARCHAR(20) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_comment_ticket ON ticket_comment (ticket_id, created_at);

CREATE TABLE service_catalog_item (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    code VARCHAR(80) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(80) NOT NULL,
    active BOOLEAN NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_catalog_code UNIQUE (tenant_id, code)
);

CREATE TABLE knowledge_article (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    slug VARCHAR(120) NOT NULL,
    title VARCHAR(240) NOT NULL,
    body TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    author_id UUID NOT NULL,
    reviewer_id UUID,
    published_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_article_slug UNIQUE (tenant_id, slug)
);

CREATE TABLE article_revision (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    article_id UUID NOT NULL,
    revision_number INTEGER NOT NULL,
    title VARCHAR(240) NOT NULL,
    body TEXT NOT NULL,
    author_id UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE asset_model (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    name VARCHAR(160) NOT NULL,
    vendor VARCHAR(120) NOT NULL,
    category VARCHAR(80) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_asset_model_name UNIQUE (tenant_id, name)
);

CREATE TABLE asset (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    tag VARCHAR(80) NOT NULL,
    name VARCHAR(200) NOT NULL,
    model_id UUID,
    status VARCHAR(20) NOT NULL,
    owner_id UUID,
    location VARCHAR(160),
    purchased_at DATE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_asset_tag UNIQUE (tenant_id, tag)
);
CREATE INDEX idx_asset_tenant ON asset (tenant_id);

CREATE TABLE change_sequence (
    tenant_id UUID PRIMARY KEY,
    next_number BIGINT NOT NULL
);

CREATE TABLE change_request (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    number BIGINT NOT NULL,
    title VARCHAR(240) NOT NULL,
    description TEXT NOT NULL,
    risk VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    scheduled_start TIMESTAMP WITH TIME ZONE,
    scheduled_end TIMESTAMP WITH TIME ZONE,
    implementation_plan TEXT,
    rollback_plan TEXT,
    requester_id UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_change_number UNIQUE (tenant_id, number)
);
CREATE INDEX idx_change_tenant ON change_request (tenant_id, status);

CREATE TABLE change_approval (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    change_id UUID NOT NULL,
    approver_id UUID NOT NULL,
    decision VARCHAR(20) NOT NULL,
    comment VARCHAR(1000),
    decided_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_change_approver UNIQUE (change_id, approver_id)
);
CREATE INDEX idx_change_approval_approver ON change_approval (tenant_id, approver_id, decision);
