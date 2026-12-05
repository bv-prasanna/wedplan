# WedFlow — deployment, maintenance, operations and customer KT playbook

**Handover pack updated:** 10 November 2026; source SHA must be recorded on the actual release ticket. **Not an attestation of a deployed service, executed UAT, working Razorpay merchant or restored backup.**

## 1. Technical ownership / RACI

| Activity | Product engineer | Operations / DBA | Finance / customer admin | UAT lead |
|---|---|---|---|---|
| Source release and migrations | Build/change review | Apply approved release, backup/restore | Approve downtime | Verify regression |
| Customer/vendor authorization | Implement backend checks | Monitor access logs | Approve staff accounts | Check wrong-role cases |
| Payments and refunds | Provider signature/idempotency implementation | Monitor callbacks, worker queues | Approve refund amounts/deductions, reconcile gateway | Check test-mode provider results |
| Domain/email configuration | Document endpoint contract | DNS, TLS, CORS, secrets, sender | Approve branded identity | Browser/device smoke |
| Privacy/geo audit | Consent and access controls | Retention and encryption | Confirm lawful use/retention | Verify opt-out/missing GPS |
| Incident handling | Diagnose/fix | Coordinate containment/recovery | Customer communications | Re-test and sign off |

Keep production secret values only in the approved secret store; record *references*, never secret contents or customer PAN/guest PII in GitHub issues and KT.

## 2. Clone, build and local demo

```bash
git clone https://github.com/bv-prasanna/wedplan.git
cd wedplan

# Node 20+, Java 21 + Maven 3.9+, PostgreSQL
cd web && npm run verify && cd ..
mvn -B -f backend/pom.xml clean verify

# Review backend/src/main/resources/application.properties
# Set disposable PostgreSQL JDBC and local CORS env.
export DATABASE_URL='jdbc:postgresql://localhost:5432/wedflow'
export DATABASE_USERNAME='wedflow'
export WEDFLOW_ALLOWED_ORIGINS='http://localhost:4173'
# Supply DATABASE_PASSWORD securely.
mvn -f backend/pom.xml spring-boot:run

# Separate terminal: use an isolated backend origin in web/config.js
python3 -m http.server 4173 --directory web
```

The browser UI is a static single-page app under `web/`; no React build is required. Backend Flyway is enabled at startup. Never point the development frontend or UAT gateway keys to live customer records.

## 3. Controlled DB migration and physical schema

All committed migration files are in `backend/src/main/resources/db/migration/V*__*.sql`. At this revision, expected versions are **V1–V14**. This is a *source* count; the real DB must be inspected.

```bash
# Safe/read-only, no DB credentials needed
bash docs/architecture-kt/migrate-safe.sh plan

# For actual DB inspection, supply FLYWAY_URL/FLYWAY_USER/FLYWAY_PASSWORD
# through approved environment/secret manager, never in docs:
bash docs/architecture-kt/migrate-safe.sh info
bash docs/architecture-kt/migrate-safe.sh validate

# Read-only PostgreSQL physical schema and Flyway history:
# supply PGHOST, PGDATABASE, PGUSER and secure authentication
bash docs/architecture-kt/migrate-safe.sh export-schema

# Only after tested restore, change approval, source SHA and a maintenance lock:
export MIGRATION_APPROVAL=APPROVED
export RESTORE_TESTED=true
export BACKUP_REFERENCE='<approved-snapshot-reference>'
export RELEASE_SHA="$(git rev-parse HEAD)"
bash docs/architecture-kt/migrate-safe.sh migrate
```

The operator wrapper refuses arbitrary shell migration commands, unknown engines, duplicate versions, git SHA mismatch, dirty migration SQL and migration without backup/restore acknowledgement. **It does not prove** the snapshot exists or a restoration actually worked: independent approval and evidence remain required. Do not run the CLI migrator concurrently with a newly starting Spring instance that has automatic Flyway enabled. Do not erase applied checksums with `repair` or `clean`.

## 4. Production configuration checklist

- [ ] HTTPS web/API with verified DNS and certificate; CORS `WEDFLOW_ALLOWED_ORIGINS` matches exact client origins
- [ ] Distinct PostgreSQL prod and UAT DB, tested backup/restore, application user has least needed rights
- [ ] Java 21 compatible version, health endpoint, resource limits and Hikari connection pool sized to DB
- [ ] `web/config.js` points to the correct API; no private key/secret in `web/`
- [ ] Razorpay key ID, secret and webhook key in secret store; signed webhook endpoint reachable
- [ ] Brevo verified sender, queue retries and failure alerts; SMS not advertised as working
- [ ] Admin access provisioned through approved procedures; strong password, future MFA/recovery program
- [ ] Payment refund reasons, fee deductions and `REQUIRES_RECONCILIATION` runbook owned by finance
- [ ] Audit privacy, geolocation consent and retention policy reviewed
- [ ] Manual CI and disposable PostgreSQL migration/integration test evidence retained
- [ ] Page-by-page UX, accessibility and negative UAT checklists signed

**No live go-live recommendation without the unchecked items and documented limitations in the release-status file.**

## 5. Operational daily/weekly/monthly checks

**Daily:** HTTP 5xx, abnormal 401/403/429, overdue payment intent, signed webhook failures, refund state `PROCESSING` or `REQUIRES_RECONCILIATION`, email `FAILED`, stale outbox leases, DB availability, customer cases.

**Weekly:** confirm backup success, run disposable restoration test, inspect Flyway checksum drift, active auth tokens/lockouts, refund provider IDs and amount reconciliation, merchant settlement mismatches and cost/quota thresholds.

**Monthly:** dependency/security updates, role access review, data privacy/retention requests, certificate expiry, backup RTO/RPO review, load/booking concurrency test and breach response drill.

### Incident response

| Severity | Trigger | Immediate action |
|---|---|---|
| P0 | Unauthorized data exposure, duplicate refund/transfer, leaked gateway credentials | Disable affected payment/refund operations, isolate secrets, preserve request IDs and provider receipts, notify incident owner |
| P1 | Widespread login, booking or payment outage; webhook processing stuck | Stop new checkout if consistency uncertain; maintain DB backup; reconcile gateway before replaying |
| P2 | Isolated page or email failure | Capture request ID, reproduce on UAT, create regression case and deploy approved fix |

**Financial retry protocol:** if a refund is `REQUIRES_RECONCILIATION`, verify the corresponding provider payment, notes `wedflow_refund_id`, amount and external refund status in the actual Razorpay account. Do **not** resubmit blindly. Preserve the original request key and provider evidence. Do not set `PROCESSED` without signed callback/provider reconciliation backed by an approved audit procedure.

**Outbox:** stale `SENDING` emails can retry after five minutes. A provider may have accepted a message before the worker crashed, so an email can be delivered twice. Never use email delivery as proof of payment/refund success.

## 6. KT demonstration script — 60–90 minutes

| Step | Demonstration | Required evidence |
|---|---|---|
| 1. Architecture | Walk through frontend, APIs, PostgreSQL, Razorpay, Brevo and audit boundaries | Mermaid diagrams and release SHA |
| 2. Customer | Register/sign in, create wedding, ceremonies, tasks, guests and budget | Screenshots, 201/200 and 400/409 negative |
| 3. Vendor | Register business, admin approval, service listing, enquiries and quotations | Role-based 403; unapproved vendor 409 |
| 4. Booking | Select date, accept quote, prevent vendor/day conflict, cancel booking | Booking record, unique-index evidence, 409 duplicate |
| 5. Finance | Test-mode order, captured/failed callback, cancel booking, administrator-approved partial refund with deduction | HMAC validation, PENDING/VERIFIED, QUEUED/PROCESSED distinctions |
| 6. Reliability | Simulate provider timeout, refund reconciliation queue and stale mail worker | State transitions and idempotency key evidence |
| 7. Errors | Invalid request, expired auth, wrong owner, 404/405/413/415/429/500 | Safe problem payload, code and X-Request-ID |
| 8. Geo and audit | Consent-enabled client request vs denied/missing coordinates | Audit event and honest source `CLIENT_REPORTED` / unavailable |
| 9. Operations | Schema-only export, Flyway validate, backup restoration and on-call checklist | Operator run log, no disclosed secrets |
| 10. Handover | Open defects, release gating and support responsibilities | Signed UAT matrix, owner and planned corrective actions |

Demonstrate only against isolated **synthetic UAT data** and Razorpay sandbox; do not perform real payments, customer refunds or migration merely for a sales/KT demonstration.

## 7. Expected handover artifacts

Release manifest (commit SHA, build/test reports), deployment/env inventory, architecture/ER diagrams, PostgreSQL schema-only export, Flyway history, backup and restore evidence, approved API inventory, business/role matrix, Razorpay sandbox receipts, audit retention rules, privacy policy, negative UAT screenshots, open-defect list, on-call escalation, and KT attendee signoff.

[Source review](SYSTEM_ARCHITECTURE.md) · [Deployment diagrams](DEPLOYMENT_TOPOLOGIES.md) · [Logical ER](ER_FULL_DOMAIN.md) · [Versioned schema catalogue](SCHEMA_INDEX.md) · [Page UAT](../SCREEN-BY-SCREEN-UAT-2026-11-10.md).


## Security hardening and production configuration (5 December 2026)

The BuildPro comparison and security evidence are maintained in [SECURITY-BASELINE-BUILDPRO.md](SECURITY-BASELINE-BUILDPRO.md), [SECURITY-REMEDIATION-MATRIX.md](SECURITY-REMEDIATION-MATRIX.md) and [SECURITY-TEST-MATRIX.md](SECURITY-TEST-MATRIX.md).

### Required environment settings

| Setting | Default / rule | Deployment requirement |
|---|---|---|
| WEDFLOW_ALLOWED_ORIGINS | Empty means no cross-origin browser access | Exact comma-separated frontend origins only; no wildcard |
| WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE | 20; allowed 5–1000 | Tune with real traffic; do not disable |
| WEDFLOW_AUTH_TRUSTED_PROXIES | Empty | Exact immediate proxy IP literals only; CIDR is not supported; untrusted XFF is ignored |
| WEDFLOW_ACCESS_TOKEN_TTL_MINUTES | 120; allowed 5–1440 | Shorten for high-risk deployments; no refresh-token flow exists |
| WEDFLOW_BOOTSTRAP_ADMIN_EMAIL/PASSWORD | Empty; bootstrap disabled | Use once through secret manager, password 16+ chars and <=72 UTF-8 bytes, then remove |
| BREVO_API_KEY / NOTIFY_FROM_EMAIL | Empty | Configure securely to deliver password-reset email and notifications |
| RAZORPAY_KEY_ID / RAZORPAY_KEY_SECRET / RAZORPAY_WEBHOOK_SECRET | Empty | Sandbox first; production secrets never belong in browser config |

The browser Content-Security-Policy intentionally restricts connect-src to same-origin and local development. Before deploying a separate API origin, add that exact HTTPS origin to web/_headers. Do not replace the restriction with a blanket https: source.

### Authentication and recovery operations

- Access tokens are opaque random values; only their SHA-256 hashes are stored. Default expiry is two hours. Logout and logout-all delete server-side token records.
- Password recovery always returns the same public message. If the account exists, a one-time 256-bit code is sent by Brevo; the database stores only its hash. The code expires in 20 minutes, can be used once, and successful reset revokes every active session.
- Authentication IP limits are persisted in PostgreSQL. X-Forwarded-For is trusted only when the immediate TCP peer is explicitly listed. The backend sets server.forward-headers-strategy=none. The reverse proxy must strip incoming client-supplied forwarded headers, inject its own X-Forwarded-For chain, be listed by exact immediate-peer IP and set HSTS on API responses.
- Admin/finance operations use database-loaded authorities and method-level role guards in addition to controller/SQL checks.
- No email verification or MFA/step-up exists yet. Do not represent the product as having either.

### API limits and safe diagnostics

- API request body limit: 1 MiB, including chunked requests; request-header limit: 16 KiB.
- 401/403 responses include a request reference and no-store; 401 includes WWW-Authenticate: Bearer.
- X-Request-ID and X-Correlation-ID are generated by the server; caller-supplied values are ignored.
- Logs include normalized route, method, status, duration and security event category; do not log request bodies, query strings, tokens, reset codes, passwords, guest PII or GPS headers.
- Audit GPS is optional, user-enabled, short-lived and labelled CLIENT_REPORTED. It is not proof of physical presence; denied/missing GPS must not block the business action.

### Required release security checks

1. Run npm run verify and Maven clean verify against PostgreSQL 16 with Flyway V1–V14.
2. Test anonymous 401, customer-to-admin 403, wrong-owner IDs, invalid/revoked bearer, rate-limit 429, reset replay, and oversized chunked body 413.
3. Test actual reverse-proxy headers, CORS preflight, CSP connect-src, TLS/HSTS and API host in the browser.
4. Verify Brevo delivery without exposing reset codes in logs or database; test reset expiry and session revocation.
5. Run the manual CodeQL workflow for Java and JavaScript, a dependency vulnerability scan/SCA, DAST and an independent penetration test; none has yet been executed for this branch.
6. Retain test reports, release SHA, DB migration history, backup/restore evidence and UAT signoff.

[BuildPro comparison](SECURITY-BASELINE-BUILDPRO.md) · [ASVS remediation matrix](SECURITY-REMEDIATION-MATRIX.md) · [Security test matrix](SECURITY-TEST-MATRIX.md) · [V1–V14 schema](SCHEMA_INDEX.md).


## 14. Identity, MFA, session and audit-chain operations

- WEDFLOW_MFA_ENCRYPTION_KEY: Base64 for 32 cryptographically random bytes. It encrypts administrator TOTP seeds using AES-256-GCM. Keep the same key through restarts and backups; never commit it. A missing/invalid key makes MFA enrollment/verification fail closed.
- WEDFLOW_API_READ_RATE_LIMIT_PER_MINUTE: default 300, allowed 10–10000.
- WEDFLOW_API_WRITE_RATE_LIMIT_PER_MINUTE: default 120, allowed 10–5000.
- WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE: default 20 for login/register/recovery/email-verification/MFA endpoints.
- Existing administrator accounts are grandfathered as email-verified by V15 but must enroll TOTP at their next login. Controlled super-admin bootstrap is verified out-of-band through deployment secrets; use an actual monitored mailbox.
- Existing access tokens are not MFA-verified after V15. Re-login is required; administrator tokens enter the restricted enrollment/challenge flow.

### Operator runbook

1. Generate a 32-byte random MFA encryption key and store its Base64 value in the secret manager. Record only the secret reference and rotation owner in the release ticket.
2. Back up PostgreSQL and prove restore to an isolated instance. Apply V15–V17 using the guarded migration process; verify Flyway history and schema constraints.
3. Verify the admin first-login setup token can call only /account/mfa/enroll and /account/mfa/confirm. Confirm TOTP and securely store the one-time recovery codes.
4. Sign out and sign in again; verify a challenge token cannot read admin APIs and valid TOTP/recovery code yields an access token.
5. Verify the refund workflow requires a fresh /auth/mfa/step-up proof. Do not share recovery codes with support or store them in tickets.
6. Check GET /api/v1/account/sessions, revoke-one and revoke-others behavior, and verify a session becomes invalid after 30 minutes idle.
7. Check GET /api/v1/admin/audit/integrity and scheduled verification. Investigate any invalid chain immediately; preserve database logs and backups before attempting repair.
8. Exercise global read/write quotas with controlled load. Tune only through approved environment values; do not disable fail-closed behavior to mask database failures.

**Limitations:** pre-V17 audit rows are not hash-chained; a database superuser can rewrite the current chain and head because there is no external immutable anchor. This is tamper-evident, not WORM/immutable audit storage.


### Refresh-token lifecycle

- Access token default: 15 minutes (WEDFLOW_ACCESS_TOKEN_TTL_MINUTES, allowed 5–60).
- Refresh token default: 14 days sliding (WEDFLOW_REFRESH_TOKEN_TTL_DAYS, allowed 1–30); the family has a hard 30-day absolute ceiling.
- Both access and refresh sessions are invalidated after 30 minutes of inactivity. Refresh tokens are 256-bit opaque values; only their SHA-256 hashes are stored.
- POST /api/v1/auth/refresh rotates a refresh token exactly once. Reuse of an old token revokes the complete family and all access tokens in it.
- Logout revokes the current family; revoke-others and logout-all invalidate their corresponding families. Password reset revokes all access and refresh credentials.
- A refresh token is not an API bearer token. The frontend sends it only in the refresh request body and serializes refresh attempts within a tab.
- Browser storage is sessionStorage and remains JavaScript-readable. Strong CSP/XSS controls reduce but do not eliminate token theft risk; an HttpOnly-cookie/CSRF design remains a separate future architecture decision.


V18 forces existing pre-family access tokens to reauthenticate. After the migration, verify all active users sign in again and that their new sessions appear in GET /api/v1/account/sessions. Refresh rows are bound to the role at issuance; a role change invalidates the family on the next refresh.

- MFA setup, challenge, step-up and verification endpoints have a stricter hard-coded ceiling of 5 requests per client per minute; login/recovery/email-verification use the configured authentication ceiling.
