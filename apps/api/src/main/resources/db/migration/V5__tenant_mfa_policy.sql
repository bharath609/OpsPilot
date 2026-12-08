-- Tenant-wide requirement that every account present a second factor. When the
-- flag is on, a user without MFA is issued a short-lived enrollment challenge
-- instead of an access token.
ALTER TABLE tenant ADD COLUMN require_mfa BOOLEAN NOT NULL DEFAULT FALSE;

-- Challenges serve two purposes: verifying an existing factor and bootstrapping
-- enrollment when a tenant requires MFA but the user has none.
ALTER TABLE mfa_challenge ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'VERIFY';
