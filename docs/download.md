# Download and run OpsPilot

The public download is published on GitHub Releases:

**https://github.com/bharath609/OpsPilot/releases/latest**

Each release provides:

| Asset | What it is |
| --- | --- |
| `opspilot-<version>.zip` | Recommended. Runnable jar, licence, README, this guide, and the project report |
| `opspilot-<version>.jar` | The same runnable jar on its own |
| `SHA256SUMS` | Checksums for both files |

OpsPilot is MIT licensed. The download is a self-contained application: the React UI is embedded
in the jar, and the default profile uses an embedded H2 database, so there is nothing else to
install apart from Java.

## Requirements

- **Java 21 or newer** (`java -version`).
- About 250 MB of free disk space for the jar and its local database.
- Optional: Docker if you want PostgreSQL instead of H2, or Kubernetes for the production-shaped
  manifests.

## 1. Verify the download (recommended)

Windows PowerShell:

```powershell
Get-FileHash .\opspilot-0.1.0.zip -Algorithm SHA256
Get-Content .\SHA256SUMS
```

macOS / Linux:

```bash
sha256sum -c SHA256SUMS
```

The hash printed for the zip must match the line in `SHA256SUMS`.

## 2. Run it

```bash
unzip opspilot-0.1.0.zip -d opspilot-0.1.0
cd opspilot-0.1.0
java -jar opspilot.jar
```

On Windows:

```powershell
Expand-Archive .\opspilot-0.1.0.zip -DestinationPath .\opspilot-0.1.0
cd .\opspilot-0.1.0
java -jar .\opspilot.jar
```

Open **http://localhost:8080**.

The first start creates `./data/opspilot.mv.db` and seeds demo data for two tenants. Nothing is
written outside that directory and the jar's working directory.

## 3. Sign in

| Tenant | Email | Password | Role |
| --- | --- | --- | --- |
| `acme` | `admin@acme.test` | `Passw0rd!` | Administrator |
| `acme` | `lead@acme.test` | `Passw0rd!` | Team lead |
| `acme` | `agent@acme.test` | `Passw0rd!` | Agent |
| `acme` | `employee@acme.test` | `Passw0rd!` | Employee |
| `acme` | `approver@acme.test` | `Passw0rd!` | CAB approver |
| `globex` | `admin@globex.test` | `Passw0rd!` | Administrator |

All seeded accounts share the same password. The login screen also has one-click demo chips.

## 4. Configuration

Everything has a working default. The most useful environment variables:

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP port |
| `OPSPILOT_DB_URL` | embedded H2 file | JDBC URL, e.g. PostgreSQL |
| `OPSPILOT_DB_USERNAME` / `OPSPILOT_DB_PASSWORD` | `sa` / empty | Database credentials |
| `OPSPILOT_JWT_SECRET` | development secret | **Change for any shared deployment** |
| `OPSPILOT_ALLOWED_ORIGINS` | localhost | Comma-separated browser origins |
| `OPSPILOT_SEED` | `true` | Demo data on first start |
| `OPSPILOT_COOKIE_SECURE` | `false` | Set `true` behind HTTPS |

Example with PostgreSQL and a real secret:

```bash
export OPSPILOT_DB_URL='jdbc:postgresql://localhost:5432/opspilot'
export OPSPILOT_DB_USERNAME='opspilot'
export OPSPILOT_DB_PASSWORD='...'
export OPSPILOT_JWT_SECRET='at-least-32-random-bytes...'
export OPSPILOT_SEED='false'
java -jar opspilot.jar
```

For a production-shaped deployment, use the `prod` profile and read
[the Kubernetes guide](https://github.com/bharath609/OpsPilot/blob/main/platform/k8s/README.md).
The production profile refuses to start with development secrets, insecure cookies, seed data,
localhost origins, or H2.

## 5. Important limitations

This is a downloadable, self-hostable application, not a managed service:

- The default H2 database is convenient, not a production database. Use PostgreSQL for real data.
- Demo seeding is enabled by default; disable it before real use.
- There is no bundled identity provider, WAF, managed backup, or vendor support. OIDC/SSO is
  configurable in the jar but needs your own provider; see the
  [provider checklist](oidc-provider-checklist.md).
- Run it on a trusted network or behind your own reverse proxy with TLS. The compose stack includes
  an optional nginx TLS proxy (`--profile edge`).
- Read [Known limitations](https://github.com/bharath609/OpsPilot#known-limitations) before
  handling real data.

## Build from source instead

```bash
mvn -B -DskipTests package
java -jar apps/api/target/opspilot-api-0.1.0.jar
```

The browser UI must be built first if you are not using the packaged release; see the
[root README](https://github.com/bharath609/OpsPilot#quick-start).
