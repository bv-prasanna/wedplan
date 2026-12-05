# WedFlow security remediation and verification matrix

**Review date:** 5 December 2026 · **Target:** OWASP ASVS 5.0.0, risk-based Level 2 design baseline.  
**Status vocabulary:** Implemented in source ≠ executed and passed. “Runtime verification pending” means the code exists but needs a real PostgreSQL/browser/provider run. “Gap” means not implemented.

| Area | WedFlow control / implementation | Test evidence added | Status / remaining work |
|---|---|---|---|
| Authentication | BCrypt cost 12; 12-character minimum; 72 UTF-8-byte maximum; dummy bcrypt check for unknown emails; generic login failure | `AuthControllerSecurityTest` | Source implemented; full DB test pending |
| Access token | 256-bit random opaque bearer; SHA-256 hash at rest; 120-minute default; logout and logout-all | `BearerFilterTest`, `SecurityApiIntegrationTest` | Source implemented; verify expiry/revocation on PostgreSQL |
| Account recovery | Generic request response; per-IP and per-email throttle; random 256-bit token; hash only in DB; 20-minute expiry; single use; revoke all sessions; asynchronous bounded email dispatch | `PasswordRecoveryServiceTest`, web route assertions | Source implemented; Brevo delivery and browser UAT pending |
| Email verification | No verified-email state or registration verification workflow | None | **Gap** |
| MFA / privileged step-up | No TOTP/WebAuthn/OTP challenge for admin and finance operations | None | **P0 gap before high-risk production use** |
| Authentication abuse | Email failure window plus persistent PostgreSQL IP/route limiter; forwarded headers trusted only from explicit peer allowlist; 429/Retry-After; fail closed if DB limiter unavailable | `LoginAttemptServiceTest`, `AuthRateLimitFilterTest` | Source implemented; proxy chain and load tests pending |
| Authorization | DB-loaded role authority; `@EnableMethodSecurity`; `@PreAuthorize` for admin/finance; SQL owner checks remain | `BearerFilterTest`, `SecurityApiIntegrationTest`, existing controller tests | Source implemented; test all endpoints and cross-tenant IDs |
| Admin provisioning | No public admin registration; one-time bootstrap only when both runtime secrets supplied; existing admin is never overwritten | `SuperAdminBootstrapTest` | Source implemented; verify secure first boot and remove secrets |
| Session / CSRF | Stateless bearer header, no authentication cookies, no server session; CSRF disabled only for this header-token architecture | Security integration tests | Verify no cookie-based auth is added later; otherwise reassess CSRF |
| CORS | Exact allowlist from `WEDFLOW_ALLOWED_ORIGINS`; empty default denies browser origins; no credentials; restricted methods/headers; expose support headers | `SecurityCorsTest` | Set exact production origins and test real preflight |
| Request size | 1 MiB API body limit including chunked bodies; 16 KiB request-header limit | `RequestBodyLimitFilterTest`, `ApiErrorStatusTest` | Source implemented; reverse proxy must enforce equivalent limits |
| Input validation | Bean Validation on DTOs, explicit enum/range/length checks, prepared JDBC parameters, bounded vendor filters | Existing validation tests | Review every endpoint and add fuzz tests |
| SQL injection | Parameterized JDBC; dynamic vendor search adds only fixed SQL fragments and binds user filters | Source review | No SQL injection test suite/DAST yet |
| XSS/output encoding | Frontend uses `escapeHTML` for user-controlled content before `innerHTML`; error toasts use `textContent`; CSP disallows inline scripts | `core.test.mjs`, `routes.test.mjs` | Browser DOM-XSS test pending; `sessionStorage` token remains JS-readable |
| Browser headers | HSTS, nosniff, referrer policy, frame denial, permissions policy, CSP; no arbitrary HTTPS image or API target in default policy | `routes.test.mjs` | **Production deployment must add the exact API origin to CSP `connect-src`** |
| API security headers | Content type options, frame denial, strict-origin referrer policy; Spring HSTS applies only when the application sees HTTPS, so the reverse proxy must set HSTS when TLS terminates upstream | Security API tests | Verify actual TLS/proxy response headers |
| Errors | Safe problem JSON with stable status/code, request ID; all API responses set no-store/no-cache; generic 500; 400/401/403/404/405/409/413/415/429/502/503 paths | `ApiErrorHandlerTest`, `ApiErrorStatusTest`, `SecurityApiIntegrationTest` | Run all negative API tests; avoid leaking validation values |
| Logs / correlation | Server-generated request and correlation UUID; API method/normalized route/status/latency; security events; no body/query/token/password/geo headers in telemetry | `RequestIdFilterTest`, telemetry source review | Central log retention, access controls and alerts are environment work |
| Audit / location | Mutating API events persisted with actor/subject/status/request ID; optional location is explicitly `CLIENT_REPORTED`; accuracy bounded; missing GPS does not block event | `ApiAuditInterceptorTest`, `EventLocationTest` | Audit persistence is best-effort and not tamper-evident; client GPS is spoofable |
| Payment | Razorpay fixed HTTPS API, server-side credentials, HMAC-SHA256 signature comparison, event-id idempotency, amount/currency checks | Signature/webhook/refund tests | Sandbox checkout, replay and refund reconciliation UAT pending |
| Secrets | API keys/passwords configured through environment/secret store; frontend config explicitly public | Source review | Secret scanning and production secret rotation evidence pending |
| Dependencies / supply chain | Dependabot monthly updates for Maven and GitHub Actions; manual CodeQL workflow for Java and JavaScript | Config added | CodeQL/SCA has not been executed yet; DAST and penetration testing remain outstanding |
| Health / operations | Actuator health/info only, hidden details, liveness/readiness; DB cleanup for expired auth and recovery rows | PostgreSQL workflow | Verify deployment health, alerting, backup/restore |
| File uploads | No upload API or persisted user documents in WedFlow | Not applicable | If upload is introduced, require extension/MIME/magic-byte validation, quarantine, size limit, malware scan (ClamAV or equivalent), storage isolation and authorization |
| Availability | Auth rate limit and bounded async recovery executor | Unit tests | Global API rate limiting, quotas, queue/DB saturation and load tests remain |

## Required production configuration

- `WEDFLOW_ALLOWED_ORIGINS`: comma-separated exact browser origins; no wildcard.
- `WEDFLOW_AUTH_TRUSTED_PROXIES`: exact IP literals of immediate trusted proxies only; empty means ignore all forwarded client-IP headers.
- `WEDFLOW_AUTH_RATE_LIMIT_PER_MINUTE`: default 20, allowed 5–1000.
- `WEDFLOW_ACCESS_TOKEN_TTL_MINUTES`: default 120, allowed 5–1440.
- `WEDFLOW_BOOTSTRAP_ADMIN_EMAIL` and `WEDFLOW_BOOTSTRAP_ADMIN_PASSWORD`: one-time only; remove after bootstrap.
- Razorpay and Brevo keys: secret manager only; never expose in `web/config.js`.
- Set exact backend API origin in `web/_headers` `connect-src` before production deploy. The checked-in default intentionally allows only same-origin and local development.
- Reverse proxy must terminate TLS, strip client-supplied `Forwarded` / `X-Forwarded-*` headers and apply body/header limits.

## Manual verification commands

```bash
cd web && npm run verify && cd ..
mvn -B -f backend/pom.xml clean verify
```

The manual GitHub workflow provisions PostgreSQL 16 and runs Flyway through the application. Keep Surefire, JaCoCo and Node test reports with the release SHA. A clean source review does not replace SAST/DAST, dependency review or penetration testing.
