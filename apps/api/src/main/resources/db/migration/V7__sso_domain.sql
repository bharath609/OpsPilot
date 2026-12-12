-- Optional email-domain fallback for identity providers that cannot emit an
-- OpsPilot tenant claim (for example Google Workspace's `hd` claim). A tenant
-- may claim at most one domain, and two tenants may not claim the same one.
ALTER TABLE tenant ADD COLUMN sso_email_domain VARCHAR(255);
CREATE UNIQUE INDEX ux_tenant_sso_email_domain ON tenant (sso_email_domain);
