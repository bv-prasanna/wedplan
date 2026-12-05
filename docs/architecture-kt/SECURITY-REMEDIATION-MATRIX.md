# WedFlow security remediation and verification matrix

**Review date:** 5 December 2026 · **Target:** OWASP ASVS 5.0.0, risk-based Level 2 design baseline.  
**Status vocabulary:** Implemented in source ≠ executed and passed. “Runtime verification pending” means the code exists but needs a real PostgreSQL/browser/provider run. “Gap” means not implemented.

| Area | WedFlow control / implementation | Test evidence added | Status / remaining work |
|---|---|---|---|
| Authentication | BCrypt cost 12; 12-character minimum; 72 UTF-8-byte maximum; dummy bcrypt check for unknown emails; generic login failure | `AuthControllerSecurityTest` | Source implemented; full DB test pending |
| Access token | 256-bit random opaque bearer; SHA-256 hash at rest; 15-minute default; hash-only refresh rotation; logout and logout-all | `BearerFilterTest`, `SecurityApiIntegrationTest` | Source implemented; verify expiry/revocation on PostgreSQL |
| Account recovery | Generic request response; per-IP and per-email throttle; random 256-bit token; hash only in DB; 20-minute expiry; single use; revoke all sessions; asynchronous bounded email dispatch | `PasswordRecoveryServiceTest`, web route assertions | Source implemented; Brevo delivery and browser UAT pending |
| Email verification | Registration creates a one-time 256-bit email-verification code; only its SHA-256 hash is stored; 24-hour expiry, one-time use, generic resend response and per-email hourly throttle. Existing accounts are grandfathered as verified by V15. | EmailVerificationServiceTest, SecurityApiIntegrationTest | Source implemented; Brevo delivery, inbox verification and browser UAT pending |
| MFA / privileged step-up | TOTP is mandatory for ADMIN/SUPER_ADMIN; setup/challenge tokens are path-restricted; AES-256-GCM encrypted secret; 10 one-time recovery codes stored as hashes; TOTP replay protection; 5-minute challenge; refund requires a fresh 10-minute step-up. | MfaServiceTest, BearerFilterTest, RefundControllerSecurityTest | Source implemented; set WEDFLOW_MFA_ENCRYPTION_KEY, verify authenticator/recovery flow and finance step-up in UAT |
| Authentication abuse | Persistent per-client auth-route limiter; login failure counters are keyed by email/client pair to prevent victim-wide lockout; global per-client resource/method API quotas; trusted-proxy allowlist; 429/Retry-After; fail closed on limiter DB failure. | LoginAttemptServiceTest, AuthRateLimitFilterTest, ApiRateLimitFilterTest | Source implemented; proxy chain, tuning and load tests pending |
| Authorization | DB-loaded role authority; `@EnableMethodSecurity`; `@PreAuthorize` for admin/finance; SQL owner checks remain | `BearerFilterTest`, `SecurityApiIntegrationTest`, existing controller tests | Source implemented; test all endpoints and cross-tenant IDs |
| Admin provisioning | No public admin registration; one-time bootstrap only when both runtime secrets supplied; existing admin is never overwritten | `SuperAdminBootstrapTest` | Source implemented; verify secure first boot and remove secrets |
| Session / CSRF | Opaque bearer header; no auth cookies; 15-minute access token plus 14-day rotating refresh token (30-day family absolute cap) and 30-minute inactivity expiry; session listing, per-session revoke and revoke-others; CSRF disabled only for header-token architecture. | BearerFilterTest, SecurityApiIntegrationTest | Source implemented; multi-device session/revocation and idle-expiry PostgreSQL tests pending; reassess CSRF if cookies are introduced |
| CORS | Exact allowlist from `WEDFLOW_ALLOWED_ORIGINS`; empty default denies browser origins; no credentials; restricted methods/headers; expose support headers | `SecurityCorsTest` | Set exact production origins and test real preflight |
| Request size | 1 MiB API body limit including chunked bodies; 16 KiB request-header limit | `RequestBodyLimitFilterTest`, `ApiErrorStatusTest` | Source implemented; reverse proxy must enforce equivalent limits |
| Input validation | Bean Validation on DTOs, explicit enum/range/length checks, prepared JDBC parameters, bounded vendor filters | Existing validation tests | Review every endpoint and add fuzz tests |
| SQL injection | Parameterized JDBC; dynamic vendor search adds only fixed SQL fragments and binds user filters | Source review | No SQL injection test suite/DAST yet |
| XSS/output encoding | Frontend uses `escapeHTML` for user-controlled content before `innerHTML`; error toasts use `textContent`; CSP disallows inline scripts | `core.test.mjs`, `routes.test.mjs` | Browser DOM-XSS test pending; `sessionStorage` token remains JS-readable |
| Browser headers | HSTS, nosniff, referrer policy, frame denial, permissions policy, CSP; no arbitrary HTTPS image or API target in default policy | `routes.test.mjs` | **Production deployment must add the exact API origin to CSP `connect-src`** |
| API security headers | Content type options, frame denial, strict-origin referrer policy; Spring HSTS applies only when the application sees HTTPS, so the reverse proxy must set HSTS when TLS terminates upstream | Security API tests | Verify actual TLS/proxy response headers |
| Errors | Safe problem JSON with stable status/code, request ID; all API responses set no-store/no-cache; generic 500; 400/401/403/404/405/409/413/415/429/502/503 paths | `ApiErrorHandlerTest`, `ApiErrorStatusTest`, `SecurityApiIntegrationTest` | Run all negative API tests; avoid leaking validation values |
| Logs / correlation | Server-generated request and correlation UUID; API method/normalized route/status/latency; security events; no body/query/token/password/geo headers in telemetry | `RequestIdFilterTest`, telemetry source review | Central log retention, access controls and alerts are environment work |
| Audit / location | Mutating API events are serialized into canonical payloads and appended to a transaction-locked SHA-256 hash chain; head and sequence are checked on a schedule and through an admin integrity endpoint. Location remains explicitly CLIENT_REPORTED. | ApiAuditInterceptorTest, EventLocationTest, AuditIntegrityController | New rows are chained; pre-V17 legacy rows are unverified; a database superuser can rewrite the chain/head. External immutable anchoring and fail-closed business transactions remain unimplemented. |
| Payment | Razorpay fixed HTTPS API, server-side credentials, HMAC-SHA256 signature comparison, event-id idempotency, amount/currency checks | Signature/webhook/refund tests | Sandbox checkout, replay and refund reconciliation UAT pending |
| Secrets | API keys/passwords configured through environment/secret store; frontend config explicitly public | Source review | Secret scanning and production secret rotation evidence pending |
| Dependencies / supply chain | Dependabot monthly updates for Maven and GitHub Actions; manual CodeQL workflow for Java and JavaScript | Config added | CodeQL/SCA has not been executed yet; DAST and penetration testing remain outstanding |
| Health / operations | Actuator health/info only, hidden details, liveness/readiness; DB cleanup for expired auth and recovery rows | PostgreSQL workflow | Verify deployment health, alerting, backup/restore |
| File uploads | No upload API or persisted user documents in WedFlow | Not applicable | If upload is introduced, require extension/MIME/magic-byte validation, quarantine, size limit, malware scan (ClamAV or equivalent), storage isolation and authorization |
| Availability | Persistent API quotas by hashed client, resource group and read/write method; bounded asynchronous security-email executor; cleanup jobs for rate-limit state. | ApiRateLimitFilterTest, EmailVerificationServiceTest | Source implemented; quota tuning, provider queue/DB saturation and load tests pending |

## Required production configuration

- `WEDFLOW_ALLOWED_ORIGINS`: comma-separated exact browser origins; no wildcard.
- `WEDFLOW_AUTH_TRUSTED_PROXIES`: exact IP literals of immediate trusted proxies only; empty means ignore all forwarded client-IP headers.
- `WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE`: default 20, allowed 5–1000.
- `WEDFLOW_ACCESS_TOKEN_TTL_MINUTES`: default 15, allowed 5–60.
- `WEDFLOW_REFRESH_TOKEN_TTL_DAYS`: default 14, allowed 1–30; family maximum 30 days.
- `WEDFLOW_BOOTSTRAP_ADMIN_EMAIL` and `WEDFLOW_BOOTSTRAP_ADMIN_PASSWORD`: one-time only; remove after bootstrap.
- WEDFLOW_MFA_ENCRYPTION_KEY: Base64 encoding of exactly 32 random bytes; required for administrator TOTP secret encryption/decryption. Store in the secret manager, back it up securely, and rotate only with an MFA re-enrollment plan.
- WEDFLOW_REFRESH_TOKEN_TTL_DAYS: default 14, allowed 1–30; session family absolute maximum is 30 days.
- WEDFLOW_API_READ_RATE_LIMIT_PER_MINUTE: default 300, allowed 10–10000.
- WEDFLOW_API_WRITE_RATE_LIMIT_PER_MINUTE: default 120, allowed 10–5000.
- Razorpay and Brevo keys: secret manager only; never expose in web/config.js.
- Set exact backend API origin in `web/_headers` `connect-src` before production deploy. The checked-in default intentionally allows only same-origin and local development.
- Reverse proxy must terminate TLS, strip client-supplied `Forwarded` / `X-Forwarded-*` headers and apply body/header limits.

## Manual verification commands

```bash
cd web && npm run verify && cd ..
mvn -B -f backend/pom.xml clean verify
```

The manual GitHub workflow provisions PostgreSQL 16 and runs Flyway through the application. Keep Surefire, JaCoCo and Node test reports with the release SHA. A clean source review does not replace SAST/DAST, dependency review or penetration testing.


| Refresh token lifecycle | Opaque 256-bit refresh tokens are stored as SHA-256 hashes; each refresh rotates the token; 14-day sliding expiry, 30-day family absolute expiry, 30-minute inactivity timeout; reuse of a rotated/revoked token revokes the whole family and its access tokens. | SessionTokenService, AccountSessionIntegrationTest | Source implemented; concurrent refresh, expiry boundary and browser multi-tab tests pending |
