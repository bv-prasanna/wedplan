# WedFlow — Wedding Planning and Vendor Marketplace

A wedding-planning platform for couples, service vendors and administrators.

## Source modules

| Module | Implementation |
|---|---|
| `backend/` | Java 21, Spring Boot, PostgreSQL, Flyway, bearer-token authentication, Razorpay API/webhooks, notification outbox |
| `web/` | Responsive dependency-free JavaScript web application: customer, vendor and administrator experiences |
| `docs/` | Architecture/deployment/ER diagrams, schema index, guarded migration script, maintenance/KT and UAT matrix |

**Release state:** Development implementation; **not UAT or production certified**. In particular, no live deployed frontend/browser screenshots, successful Maven/PostgreSQL CI report, full payment/refund reconciliation or vendor payouts have been verified. See [full screen-by-screen review](docs/SCREEN-BY-SCREEN-UAT-2026-11-10.md) and [backend deployment blockers](backend/DEPLOYMENT-BLOCKERS.md).

## Local development

Prerequisites: Java 21, Maven 3.9+, Docker Desktop (for the isolated local database) and Python 3 or any static web server.

1. WedPlan uses its own PostgreSQL database and Docker volume. The default host port is **5435**; the existing PlayNexa PostgreSQL on 5432 is not shared or modified. Confirm 5435 is free before creating the container.
2. In PowerShell, create a strong unique database password and start the isolated database:
   ```powershell
   $env:WEDFLOW_DB_PASSWORD = Read-Host "Strong unique WedPlan database password"
   docker run -d --name wedplan-postgres --restart unless-stopped `
     -e POSTGRES_DB=wedflow -e POSTGRES_USER=wedflow `
     -e POSTGRES_PASSWORD="$env:WEDFLOW_DB_PASSWORD" `
     -p 127.0.0.1:5435:5432 -v wedplan_postgres_data:/var/lib/postgresql/data `
     postgres:17-alpine
   ```
   If a container named `wedplan-postgres` already exists, inspect and recover it rather than deleting it or its volume.
3. Set backend runtime configuration in the same PowerShell session:
   ```powershell
   $env:SERVER_PORT = "8092"
   $env:DATABASE_URL = "jdbc:postgresql://localhost:5435/wedflow"
   $env:DATABASE_USERNAME = "wedflow"
   $env:DATABASE_PASSWORD = $env:WEDFLOW_DB_PASSWORD
   $env:WEDFLOW_ALLOWED_ORIGINS = "http://localhost:4173"
   ```
4. Run the backend from `backend/`: `mvn spring-boot:run`. Spring Boot listens on **8092** by default.
5. `web/config.js` points to `http://localhost:8092` for local development. Do not use ports 8080 or 8081 for WedPlan.
6. Run `python -m http.server 4173 --directory web` from the repo root and open http://localhost:4173.
7. Run `cd web && npm run verify` for the dependency-free JS syntax/unit suite, and `cd backend && mvn -B clean verify` for Java tests and JaCoCo.

## Web features

- Login/registration, dashboard and wedding selection.
- Ceremonies, guests and RSVP, tasks, budget allocations, catering menus/items.
- Approved vendor discovery, enquiries, quotation acceptance and booking cancellation.
- Payment intents, Razorpay checkout initiation and verified/pending/failed status (server remains authority); refunds require administrator approval after cancellation, with a queued provider workflow and reconciliation state.
- Vendor business setup, services, enquiries, quotations and bookings.
- Admin approval/rejection, PII-free operational KPIs, and cancellation refund decisions with deduction and status queues.
- Notification inbox, safe API error messages with correlation ID, and optional short-lived geolocation capture for mutation audit.

## Production configuration and limits

Use HTTPS backend and frontend URLs; restrict CORS; review `web/_headers` CSP against actual Razorpay checkout behavior before go-live. `web/config.js` contains only public API routing configuration, never secrets. Frontend auth token is stored in **sessionStorage**, not persistent storage; backend validates ownership/roles for every operation.

The current product does **not** yet provide complete password recovery/email verification, full planner collaboration, vendor payout settlements, browser/device certification, or automated provider reconciliation. A controlled one-time SUPER_ADMIN bootstrap is available via runtime-only secrets. Consult the [release status](backend/RELEASE-STATUS.md), [operations runbook](docs/architecture-kt/DEPLOYMENT_MAINTENANCE_KT.md), [schema catalogue](docs/architecture-kt/SCHEMA_INDEX.md), and [manual verification workflow](.github/workflows/manual-backend-verify.yml).

The GitHub Actions workflow runs **only when manually dispatched**; it does not consume actions minutes on ordinary pushes.

## Latest technical package

**12 Flyway versions**: V11 adds admin-only queued refunds, deduction amounts, idempotency and reconciliation metadata; V12 adds notification worker lease recovery and backoff. Customer actions cannot self-approve refunds. Controlled one-time admin bootstrap uses `WEDFLOW_BOOTSTRAP_ADMIN_EMAIL` and `WEDFLOW_BOOTSTRAP_ADMIN_PASSWORD` supplied securely; remove them after the first approved provisioning.

[Architecture & booking/refund sequence](docs/architecture-kt/SYSTEM_ARCHITECTURE.md) · [Deployment diagrams](docs/architecture-kt/DEPLOYMENT_TOPOLOGIES.md) · [Complete logical ER](docs/architecture-kt/ER_FULL_DOMAIN.md) · [Schema/migrations](docs/architecture-kt/SCHEMA_INDEX.md) · [Safe Flyway script](docs/architecture-kt/migrate-safe.sh) · [Maintenance and KT](docs/architecture-kt/DEPLOYMENT_MAINTENANCE_KT.md).

**Current release gate remains BLOCKED:** see [deployment blockers](backend/DEPLOYMENT-BLOCKERS.md). No live production deployment or UAT signoff should be inferred from source commits.
