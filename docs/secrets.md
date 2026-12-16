# Secret handling

This document covers where OpsPilot reads secrets, what must never enter Git, how to rotate the
signing key, and the encryption path the project has chosen but not installed.

It describes a local, environment-variable implementation. There is no managed secret store, no
automatic rotation, and no audit trail of secret access.

## Sources

| Environment | Source | Notes |
| --- | --- | --- |
| Local JVM (`java -jar`) | Process environment or `application.yml` defaults | Defaults are development-only |
| Local compose (`platform/docker/compose.yaml`) | `.env` next to the compose file | Copy `platform/docker/.env.example`; `.env` is gitignored |
| Kubernetes | `Secret` named `opspilot-secrets` | Created with `kubectl create secret`; see `docs/runbook.md` |
| Production target | External Secrets Operator or the provider's secret manager | Template only: `platform/k8s/external-secrets.example.yaml` |

The full variable inventory and defaults are in the README's
[Configuration](../README.md#configuration) table. The production-sensitive values are
`OPSPILOT_DB_PASSWORD`, `OPSPILOT_JWT_SECRET`, `OPSPILOT_REDIS_PASSWORD`, `OPSPILOT_OIDC_CLIENT_SECRET`,
and any mail or webhook credential added for a deployment.

## Rules

1. **Nothing secret is committed.** `.gitignore` excludes `.env` at every level and the whole `data/`
   directory. Checked-in examples contain only placeholders. The seeded demo credential is a
   documented public fixture, not a deployment secret, and `prod` refuses seed data.
2. **Production fails closed.** `ProductionConfigGuard` aborts startup under the `prod` profile when
   `OPSPILOT_JWT_SECRET` is shorter than 32 bytes or still contains a development marker
   (`change-me`, `change_me`, `local-development`, `localhost`), when cookies are insecure, when seed
   data is enabled, when the origin allowlist is missing or local, or when the database is H2.
3. **Keep credentials out of images and build arguments.** Pass them at runtime. The release jar has
   no baked-in secrets.
4. **Use one secret per purpose.** Do not reuse the JWT key as a database password or an OIDC secret.
5. **Rotate through the environment or secret store**, then restart or roll the deployment. Do not
   edit a running container.

## Rotation

Current behaviour has no dual-key overlap, so plan for a short forced logout.

`OPSPILOT_JWT_SECRET`:

1. Generate a new value: `openssl rand -base64 48` (or 32+ random bytes from another CSPRNG).
2. Update the secret in the environment or secret store.
3. Roll the API deployment and confirm health/readiness.
4. Expect every access token to be rejected and users to sign in again. Refresh tokens are opaque
   database rows and are not signed by this key; revoke them separately if the key may have leaked.
5. Record the rotation time and reason in the incident or change log.

Database password:

1. Change the role's password in PostgreSQL.
2. Update `OPSPILOT_DB_PASSWORD` in the same change window.
3. Roll the API and verify a request that touches the database.
4. Keep the old password only until every replica has restarted.

A dual-key JWT overlap (accept the previous key for a bounded window) is not implemented. It is
tracked in `docs/production-readiness.md` WS4.

## SOPS and age (not installed)

Encrypting secrets in Git is the intended next step for teams that want reviewable, versioned secret
files. The chosen path is [SOPS](https://github.com/getsops/sops) with
[age](https://github.com/FiloSottile/age):

1. Create an age key pair outside the repository; store the private key in the operator's secret
   store, never in Git.
2. Add a `.sops.yaml` creation rule for an explicit path such as `secrets/*.enc.yaml`, with the age
   recipient in the rule.
3. Encrypt with `sops -e`, commit only the `*.enc.yaml` ciphertext, and decrypt at deploy time into
   the environment or a Kubernetes `Secret`.
4. Add CI checks that reject plaintext secret files and that decrypt only on a protected environment
   with an audited key.

Status: **not implemented**. `age`, `sops`, and package managers such as `winget`/`choco` are not
installed on the development workstation, so no encrypted artifact or CI decryption step exists. The
current compose and Kubernetes paths read environment variables directly.

## Gaps

- No managed secret store, access audit, or automatic rotation.
- GitHub secret scanning and push protection are not confirmed enabled (repository settings access
  is required).
- The local compose stack falls back to `opspilot` / a development signing key when `.env` is absent.
  That is intentional for the demo and is rejected by the `prod` profile.
- The public demo uses the documented seed credentials and is not a production environment.
