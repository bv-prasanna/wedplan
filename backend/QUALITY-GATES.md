# WedFlow — engineering and security quality gates

**Updated:** 5 December 2026 · **Release status: BLOCKED until all P0 gates are evidenced.** This document defines required checks; it is not a test execution report.

## Mandatory commands

    cd web && npm run verify && cd ..
    mvn -B -f backend/pom.xml clean verify
    bash docs/architecture-kt/migrate-safe.sh plan

Use Java 21, Maven 3.9+, and a disposable real PostgreSQL 16 instance. Let Flyway apply V1–V14. Do not use H2 or globally disable Flyway. Keep the manual GitHub Actions workflow as the low-CI-cost execution path.

## Security controls now in source

- Stateless opaque bearer token, SHA-256 hash at rest, 2-hour default expiry, logout/logout-all and database revocation.
- BCrypt cost 12, 12-character minimum, explicit 72 UTF-8-byte maximum, dummy bcrypt comparison for unknown login identities.
- Persistent per-client/per-route authentication throttle; forwarded IP headers trusted only behind explicit proxy allowlist; per-email failed-login and recovery limits.
- One-time password reset code: random 256-bit token, hash-only DB storage, 20-minute expiry, generic response, single use, all sessions revoked.
- Database-loaded role authorities, method security, administrator/finance guards, and SQL resource ownership checks.
- No public admin registration; controlled one-time SUPER_ADMIN bootstrap secrets.
- CORS exact allowlist, stateless CSRF decision, request/correlation IDs, safe 401/403 problem responses and security-event logs.
- 1 MiB API body limit (including chunked requests), 16 KiB request-header limit, browser CSP/HSTS and safe output escaping.
- Razorpay HMAC verification and idempotent webhook/refund workflows; no secret in browser code.

## High-risk negative test gates

- Authentication: wrong password 401, expired/revoked token 401, unknown account response generic, bcrypt input over 72 UTF-8 bytes rejected.
- Abuse: login/register IP limit 429 with Retry-After; untrusted XFF ignored; limiter DB outage fails closed with 503; recovery requests limited per email.
- Recovery: generic 202 for known/unknown account; reset token hash only in DB; expired/replayed token rejected; reset revokes all access tokens.
- Authorization: anonymous admin 401; customer admin/finance request 403; vendor/customer cross-tenant IDs denied; role loaded from current DB state.
- Super-admin: bootstrap disabled by default; strong runtime secrets required; never overwrites existing admin; remove bootstrap secrets immediately.
- Money: invalid Razorpay signature, duplicate provider event, wrong amount/currency, cross-owner order and refund overrun rejected.
- Input/body: Bean Validation; malformed JSON 400; unsupported method 405; unsupported content type 415; declared/chunked payload over 1 MiB returns 413.
- Logs: no passwords, bearer/reset tokens, gateway secrets, guest PII, raw request bodies, query strings or precise GPS headers.
- Web: escape user content, CSP script-src without unsafe-inline, no broad external image/API destinations, sessionStorage only, no role enforcement in UI alone.

## Release blockers / security exceptions

- Email verification and admin/vendor MFA or step-up authentication are not implemented.
- There is no refresh-token flow; 2-hour expiry requires re-login.
- Per-email failed-login lock can be abused to temporarily lock a victim account; pair it with operational monitoring and review a progressive-delay policy.
- Rate limiting currently covers authentication and recovery endpoints, not all business APIs.
- Audit persistence remains best-effort after response completion, not tamper-evident.
- CORS origins, exact CSP API origin, trusted proxy IPs, TLS termination, forwarded-header sanitization, secrets, DB encryption-at-rest, backup/restore, alerting and log retention require deployment verification.
- Dependabot is configured monthly; a manual CodeQL workflow is available for Java/JavaScript but has not been run. No SCA, DAST or penetration test has been executed.
- Browser accessibility/visual regression, Razorpay sandbox refund/replay and production provider reconciliation still need signed UAT.

See [security comparison](../docs/architecture-kt/SECURITY-BASELINE-BUILDPRO.md), [remediation matrix](../docs/architecture-kt/SECURITY-REMEDIATION-MATRIX.md), [test matrix](../docs/architecture-kt/SECURITY-TEST-MATRIX.md), [deployment blockers](DEPLOYMENT-BLOCKERS.md) and [KT runbook](../docs/architecture-kt/DEPLOYMENT_MAINTENANCE_KT.md).
