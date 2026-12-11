-- OIDC identity federation (production-readiness WS1).
--
-- external_identity links an (issuer, subject) pair asserted by an identity
-- provider to a tenant user. Email is never used as an identifier.
CREATE TABLE external_identity (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    issuer VARCHAR(255) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    email VARCHAR(240),
    linked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_login_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_external_identity_subject UNIQUE (issuer, subject),
    CONSTRAINT uk_external_identity_user UNIQUE (tenant_id, user_id, issuer)
);
CREATE INDEX idx_external_identity_user ON external_identity (tenant_id, user_id);

-- Short-lived authorization-code flow state. Only hashes of the state and
-- nonce are stored; the PKCE verifier is kept only until the callback and is
-- deleted when the state is consumed or expires. link_user_id is set only when
-- an already authenticated user is attaching a provider identity to their own
-- account, so an existing account is never claimed by email.
CREATE TABLE oidc_login_state (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    tenant_slug VARCHAR(80) NOT NULL,
    link_user_id UUID,
    state_hash VARCHAR(64) NOT NULL,
    nonce_hash VARCHAR(64) NOT NULL,
    browser_hash VARCHAR(64) NOT NULL,
    code_verifier VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_oidc_login_state UNIQUE (state_hash)
);
CREATE INDEX idx_oidc_login_state_expiry ON oidc_login_state (expires_at);

-- Single-use code handed to the SPA after a successful callback. The SPA
-- exchanges it for OpsPilot tokens so no token ever appears in a URL.
CREATE TABLE oidc_exchange_code (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    code_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_oidc_exchange_code UNIQUE (code_hash)
);
CREATE INDEX idx_oidc_exchange_code_expiry ON oidc_exchange_code (expires_at);

-- Per-tenant federation policy. Existing tenants keep password login and have
-- SSO disabled until an administrator turns it on.
ALTER TABLE tenant ADD COLUMN sso_mode VARCHAR(20) NOT NULL DEFAULT 'DISABLED';
ALTER TABLE tenant ADD COLUMN sso_default_role VARCHAR(60) NOT NULL DEFAULT 'EMPLOYEE';
ALTER TABLE tenant ADD COLUMN password_login_enabled BOOLEAN NOT NULL DEFAULT TRUE;
