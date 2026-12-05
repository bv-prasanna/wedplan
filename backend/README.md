# WedFlow backend — Java 21 / Spring Boot / PostgreSQL

**Development source; not production-certified.** Backend includes customer authentication, wedding planning, vendors, quotations, bookings, catering, audit, Razorpay checkout/webhooks/refunds and Brevo email delivery.

## Setup and validation

    # Java 21, Maven 3.9+, PostgreSQL 16+
    export DATABASE_URL='jdbc:postgresql://localhost:5432/wedflow'
    export DATABASE_USERNAME='wedflow'
    # Set DATABASE_PASSWORD through a secure environment/secret store.
    export WEDFLOW_ALLOWED_ORIGINS='http://localhost:4173'
    export WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE=20
    export WEDFLOW_ACCESS_TOKEN_TTL_MINUTES=120
    mvn -B clean verify
    mvn spring-boot:run

Flyway migrations are V1 through V18 (source only; confirm the target database history before release). Review the guarded migration script and operator runbook before any controlled deployment.

## Authentication and authorization

- Passwords use BCrypt cost 12; minimum 12 characters; maximum 72 UTF-8 bytes because bcrypt ignores input after its byte ceiling.
- Unknown-account login attempts still execute a dummy bcrypt comparison; public failure text does not disclose whether the account exists.
- Access tokens are random opaque 256-bit values; only SHA-256 hashes are stored. Default TTL is 120 minutes (WEDFLOW_ACCESS_TOKEN_TTL_MINUTES, allowed 5–1440). Logout and logout-all revoke database tokens.
- Authentication requests are limited per client IP/route in PostgreSQL. X-Forwarded-For is trusted only when the immediate remote peer is listed in WEDFLOW_AUTH_TRUSTED_PROXIES; otherwise it is ignored. The list accepts exact IP literals, not CIDR ranges. The backend disables automatic forwarded-header processing; the reverse proxy must strip spoofed headers and inject its own trusted chain.
- Failed-login throttling remains per normalized email hash. It can temporarily lock a target account if abused; monitor and review.
- Password recovery uses a generic request response, hashed one-time reset code, 20-minute expiry, per-email and per-IP limits, bounded asynchronous email dispatch and revocation of all sessions on reset.
- Bearer authorities are loaded from the current database role. Admin and finance endpoints have method-level role guards as well as existing SQL owner checks.
- Public admin registration is not available. One-time bootstrap requires both WEDFLOW_BOOTSTRAP_ADMIN_EMAIL and WEDFLOW_BOOTSTRAP_ADMIN_PASSWORD as secure runtime secrets; password must be 16+ characters and <=72 UTF-8 bytes. Remove both after successful bootstrap.

## HTTP, logging and browser security

- API body cap: 1 MiB, including chunked requests; request-header cap: 16 KiB.
- Safe problem JSON statuses include 400/401/403/404/405/409/413/415/429/502/503/500. 401/403 include support references and no-store.
- Server-generated X-Request-ID and X-Correlation-ID; telemetry records route/method/status/latency only, not bodies/query strings/tokens/coordinates.
- CORS is exact allowlist from WEDFLOW_ALLOWED_ORIGINS; empty value denies cross-origin browser access; credentials are disabled.
- Actuator exposes health/info only; health details hidden; liveness/readiness enabled.
- The web static CSP is intentionally strict. Add the exact deployed API origin to web/_headers connect-src before deployment. See the security remediation matrix.

## Remaining gaps

Email verification, privileged MFA/step-up, refresh-token rotation, global business-API rate limiting, tamper-evident audit, SAST/DAST/SCA and independent penetration testing remain incomplete. No security or production certification is implied by the source modules.

## Finance and notifications

Razorpay callbacks are HMAC-verified and event-id deduplicated. Refunds require admin authorization after booking cancellation and remain queued/processing/pending until provider evidence. Never blindly retry REQUIRES_RECONCILIATION. Brevo email delivery is at-least-once and may duplicate after a crash; SMS is not implemented.

## CI

The backend verification and CodeQL security-analysis workflows are dispatch-only to control CI minutes. It provisions PostgreSQL 16 and runs Node checks, Maven verify and JaCoCo. No successful run is yet verified for the current review branch.


Manual CodeQL workflow: [Java and JavaScript security analysis](../.github/workflows/manual-security-analysis.yml). It is workflow_dispatch only and has not yet been executed for this branch.


## Identity, MFA and session configuration

- New customer accounts require email verification before sign-in. Verification codes are one-time, 24-hour and hash-only in PostgreSQL; resend responses are generic.
- ADMIN/SUPER_ADMIN accounts must enroll a TOTP authenticator. Set WEDFLOW_MFA_ENCRYPTION_KEY to Base64 of exactly 32 random bytes; it is required to encrypt/decrypt TOTP seeds with AES-256-GCM. Do not rotate or lose it without an MFA re-enrollment plan.
- Access sessions expire after 30 minutes idle and the configured absolute token TTL (default 120 minutes). GET /api/v1/account/sessions, DELETE /api/v1/account/sessions/{id}, and POST /api/v1/account/sessions/revoke-others manage sessions.
- Global API quotas default to 300 GET and 120 write requests per minute per client/resource group; override with WEDFLOW_API_READ_RATE_LIMIT_PER_MINUTE and WEDFLOW_API_WRITE_RATE_LIMIT_PER_MINUTE.
- New audit events are hash-chained; the admin integrity endpoint is GET /api/v1/admin/audit/integrity. Pre-V17 rows are unverified and a DB superuser can recompute an unanchored chain.


## Refresh sessions

Access tokens default to 15 minutes; refresh tokens default to 14 days sliding, with a 30-day family absolute ceiling and 30-minute inactivity expiry. V18 forces reauthentication of legacy access tokens and refresh families are bound to the user's role at issuance. Refresh tokens are opaque, hash-only at rest, rotate on every use, and are not accepted as bearer tokens. Reuse of a rotated token revokes the complete family and its access tokens. Configure WEDFLOW_REFRESH_TOKEN_TTL_DAYS (1–30).
