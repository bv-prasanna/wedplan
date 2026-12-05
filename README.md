# WedFlow — Wedding Planning and Vendor Marketplace

A wedding-planning platform for couples, service vendors and administrators.

## Source modules

| Module | Implementation |
|---|---|
| backend/ | Java 21, Spring Boot, PostgreSQL, Flyway V1–V18, opaque bearer authentication, Razorpay API/webhooks and notification outbox |
| web/ | Responsive dependency-free JavaScript customer, vendor and administrator application, including password recovery |
| docs/ | Architecture/deployment/ER diagrams, schema index, guarded migration script, maintenance/KT, UAT and security handover |

**Release state:** Development implementation; not UAT or production certified. No successful Maven/PostgreSQL workflow, measured coverage, live browser/device UAT, complete payment/refund reconciliation or vendor payouts have been verified. See backend/DEPLOYMENT-BLOCKERS.md and backend/RELEASE-STATUS.md.

## Local development

Prerequisites: Java 21, Maven 3.9+, PostgreSQL 16+ and Python 3 or any static web server.

1. Create PostgreSQL database wedflow. Set DATABASE_URL, DATABASE_USERNAME and DATABASE_PASSWORD for an app-specific least-privilege user.
2. Set WEDFLOW_ALLOWED_ORIGINS=http://localhost:4173. Supply provider keys only through runtime environment, never in browser code.
3. Set WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE=20 and WEDFLOW_ACCESS_TOKEN_TTL_MINUTES=120 unless the environment requires approved overrides.
4. Run the backend from backend/: mvn spring-boot:run. Flyway applies V1–V14 on startup after reviewing the target database.
5. Set the public WEDFLOW_API_BASE in web/config.js for local development.
6. Run python3 -m http.server 4173 --directory web and open http://localhost:4173.
7. Run cd web && npm run verify and cd backend && mvn -B clean verify.

## Web features

- Login/registration, password reset, dashboard and wedding selection.
- Ceremonies, guests and RSVP, tasks, budget allocations, catering menus/items.
- Approved vendor discovery, enquiries, quotation acceptance and booking cancellation.
- Payment intents, Razorpay checkout initiation and verified/pending/failed status; refunds require administrator approval after cancellation, with queued provider workflow and reconciliation state.
- Vendor business setup, services, enquiries, quotations and bookings.
- Admin approval/rejection, PII-free operational KPIs, cancellation refund decisions and provider status queues.
- Notification inbox, safe API errors with request/correlation IDs, and optional short-lived client-reported geolocation for mutation audit.

## Security hardening

The security review compares WedFlow against the implementation and test patterns in BuildPro. It adds persistent proxy-aware authentication throttling, method-level administrator/finance authorization, password recovery, request-body limits, role-loaded bearer authorities, security event logs, request/correlation IDs, stricter browser CSP/HSTS, health probes and Dependabot updates.

- Passwords use BCrypt cost 12; input is capped at 72 UTF-8 bytes.
- Opaque 256-bit bearer tokens are stored as SHA-256 hashes and expire after 120 minutes by default.
- Password reset uses a one-time hashed code that expires in 20 minutes and revokes existing sessions.
- Authentication/recovery rate limits are persistent in PostgreSQL; configure trusted proxy IPs explicitly.
- CORS uses exact origins; the browser CSP requires the exact API host to be added to connect-src before production.
- See docs/architecture-kt/SECURITY-BASELINE-BUILDPRO.md, docs/architecture-kt/SECURITY-REMEDIATION-MATRIX.md, docs/architecture-kt/SECURITY-TEST-MATRIX.md and SECURITY.md.

## Remaining gaps and release constraints

Email verification, privileged MFA/step-up, refresh-token rotation, global business-API rate limiting, tamper-evident audit, vendor payouts, planner collaboration, quote versioning, guest seating/dietary workflows and advanced support/analytics remain incomplete. A manual CodeQL workflow is available but has not been run; no SCA/DAST or penetration test has been executed. Per-email failed-login lockout can be abused to temporarily lock a target account and needs operational monitoring.

The GitHub Actions workflow is manual-only to control CI minutes. It provisions PostgreSQL 16 and runs Node checks, Maven/JUnit and JaCoCo. A successful run is not yet verified for this review branch.


Manual CodeQL workflow: [Java and JavaScript security analysis](.github/workflows/manual-security-analysis.yml). It is workflow_dispatch only and has not yet been executed for this branch.


## Security controls added in the current review branch

Email verification for new customer registrations; mandatory administrator TOTP MFA with one-time recovery codes and refund step-up; 30-minute idle sessions and session revocation; persistent global API read/write quotas; and hash-chained audit events with a scheduled integrity verifier. These are source implementations only until the Java/PostgreSQL and browser workflows have passed at the release SHA. See backend/DEPLOYMENT-BLOCKERS.md.


The current security branch also implements role-bound rotating opaque refresh sessions (15-minute access token, 14-day refresh token, 30-day family ceiling, 30-minute idle expiry and family revocation on replay). The browser auto-refreshes once and retries the failed request; refresh tokens remain in sessionStorage and are JavaScript-readable.
