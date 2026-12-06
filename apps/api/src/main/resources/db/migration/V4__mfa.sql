-- Optional TOTP second factor for local accounts. The secret is stored on the
-- user row and is only activated after an authenticator code is verified.
ALTER TABLE app_user ADD COLUMN mfa_secret VARCHAR(120);
ALTER TABLE app_user ADD COLUMN mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE app_user ADD COLUMN mfa_enrolled_at TIMESTAMP WITH TIME ZONE;

-- One-time recovery codes are stored as SHA-256 hashes, never plaintext.
CREATE TABLE mfa_recovery_code (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    code_hash VARCHAR(64) NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_mfa_recovery_code UNIQUE (user_id, code_hash)
);
CREATE INDEX idx_mfa_recovery_user ON mfa_recovery_code (tenant_id, user_id);

-- Short-lived, single-use challenges issued after a correct password when MFA
-- is enabled. The raw token is returned to the client; only its hash is stored.
CREATE TABLE mfa_challenge (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    attempts INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_mfa_challenge_token UNIQUE (token_hash)
);
CREATE INDEX idx_mfa_challenge_user ON mfa_challenge (tenant_id, user_id);
CREATE INDEX idx_mfa_challenge_expiry ON mfa_challenge (expires_at);
