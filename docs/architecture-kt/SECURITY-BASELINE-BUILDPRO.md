# WedFlow security comparison with BuildPro

**Review date:** 5 December 2026  
**WedFlow repository:** `bv-prasanna/wedplan`  
**Reference implementation:** `bv-prasanna/build-pro`

This document compares source controls, test patterns and CI configuration. It does not claim that either application has passed an independent penetration test.

## BuildPro baseline inspected

| Control | BuildPro source / test |
|---|---|
| Stateless authentication | `SecurityConfig`, `JwtAuthenticationFilter`, `JwtService`; JWT signing secret must be at least 32 bytes; access token default 30 minutes |
| Method-level authorization | `@EnableMethodSecurity`, `AuthorizationService`, role authorities |
| Authentication throttling | `AuthRateLimitFilter`: per-client, per-auth-route windows; only trusts forwarded client IPs behind explicitly configured trusted proxies |
| CORS | `CorsConfig`: explicit origins, no credentials, restricted methods/headers |
| Password hashing | BCrypt cost 12 |
| API status contract | `ApiSecurityStatusTest`: anonymous admin call returns 401 and correlation ID; public liveness returns 200 |
| Security unit tests | `AuthRateLimitFilterTest`, `AuthorizationServiceTest`, `JwtServiceTest`, `GlobalExceptionHandlerTest`, `CorrelationIdFilterTest` |
| Integration test environment | Backend CI starts real PostgreSQL, runs Flyway and `mvn clean verify`; it does not replace PostgreSQL with H2 |
| Web validation | Separate web CI includes TypeScript checks, production build and Playwright browser smoke tests |
| Recovery | `AccountRecoveryService` uses the `OtpService` abstraction (Fast2SMS provider) and revokes active refresh tokens on password reset |

BuildPro's current backend CI uses PostgreSQL 17 Alpine, Java 21 and Maven. The current repository also has a separate web CI workflow. Its SMS OTP is used for account recovery; it is not by itself a general MFA/step-up challenge for every administrator action.

## What WedFlow now adopts

| BuildPro pattern | WedFlow implementation | Deliberate design choice |
|---|---|---|
| JWT authentication filter | Opaque 256-bit random bearer token, SHA-256 hash stored in PostgreSQL, user/role joined on every request | Keep opaque tokens: server-side revocation and logout-all are useful; JWT is not required for parity |
| Role authorities + method security | DB-loaded `ROLE_*` authorities, `@EnableMethodSecurity`, `@PreAuthorize` on administrator and finance operations | Existing SQL owner checks remain as a second authorization layer |
| In-memory IP rate limit | PostgreSQL-backed per-IP/per-route rolling-window limit, hashed client address, trusted-proxy parsing | Persistent across application instances; fail closed with 503 if the limiter table is unavailable |
| Password recovery | One-time random email reset token; only SHA-256 hash stored; 20-minute expiry; single use; revokes all active sessions | No raw reset token is stored in the database |
| 401/403 + correlation | Problem JSON, `X-Request-ID`, `X-Correlation-ID`, `Cache-Control: no-store`, `WWW-Authenticate: Bearer` for 401 | Both reference headers contain a server-generated UUID |
| Rate-limit negative tests | Proxy spoofing, nearest untrusted hop, 429/Retry-After, fail-closed storage, invalid config tests | PostgreSQL implementation instead of process-local map |
| PostgreSQL/Flyway tests | Manual workflow uses PostgreSQL 16 service and runs `mvn clean verify` | Manual-only workflow retained to control Actions minutes |

## Additional WedFlow-specific controls

- BCrypt password input is limited to 72 UTF-8 bytes to avoid bcrypt prefix truncation collisions; minimum 12 characters remains.
- Login performs a dummy bcrypt comparison for unknown accounts to reduce account-enumeration timing differences.
- Access tokens expire after 15 minutes by default (`WEDFLOW_ACCESS_TOKEN_TTL_MINUTES`, bounded to 5–60 minutes). Opaque refresh tokens rotate on every use, have a 14-day sliding expiry, a 30-day family ceiling and a 30-minute inactivity expiry.
- Request body limit is 1 MiB, including chunked requests; request headers are capped at 16 KiB.
- Security-relevant events include login success/failure, rate-limit events, invalid bearer tokens and authorization denials. API telemetry records method, normalized route, status, duration and request/correlation IDs, not request bodies or query strings.
- Frontend CSP no longer permits arbitrary HTTPS image/API destinations by default. Production API origin must be added explicitly to `connect-src`.
- Actuator exposes health and info only; health details are hidden and liveness/readiness probes are enabled.

## BuildPro controls intentionally not copied blindly

1. **JWT:** WedFlow retains opaque database-backed access and refresh credentials; refresh-token rotation and replay-family revocation are implemented without JWT signing-key rotation.
2. **ClamAV:** recent BuildPro verification reported negative scanner regression cases, but WedFlow currently has no user document/file-upload endpoint. Malware scanning is therefore not applicable until uploads are introduced; any future upload must be quarantined, type/size checked and scanned before use.
3. **Automatic CI:** BuildPro runs backend CI on pushes/PRs. WedFlow remains manual-only because the project owner has requested reduced CI-minute usage. The manual workflow still runs real PostgreSQL/Flyway, Maven tests and JaCoCo.
4. **Mobile controls:** this repository contains a static web application, not a native Android/iOS application; mobile-specific device security controls are out of scope here.

## Remaining gaps — do not call these complete

- Email address verification and privileged MFA/step-up authentication are not implemented.
- Refresh credentials are hash-only and rotated on every use. Reuse of an old refresh token revokes the family and its access tokens.
- The existing per-email failed-login lock can be abused to temporarily lock a victim's account; pair it with operational monitoring and review a progressive-delay policy.
- Rate limiting currently covers authentication and recovery endpoints, not all business APIs.
- Audit persistence is best-effort after request completion, not tamper-evident or transactionally guaranteed.
- Production CORS origins, reverse-proxy trust list, CSP API origin, TLS, secrets, DB encryption-at-rest, backups and log retention must be configured and verified in the target environment.
- A manual CodeQL workflow is now available for Java and JavaScript, but it has not been run. No DAST, dependency vulnerability scan, penetration test or independent security assessment has been executed for this WedFlow branch.
- PostgreSQL-backed integration tests and browser tests still require an executed manual workflow and retained reports.

## Reference standards

- [OWASP ASVS 5.0.0](https://asvs.owasp.org/) — security requirements and verification framework.
- [OWASP Logging Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html) — security event logging, sensitive-data exclusion and verification.
- [OWASP Authorization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html) — server-side authorization and deny-by-default.


## WedFlow continuation — additional parity controls

The review branch now adds verified-email registration, mandatory TOTP MFA for privileged administrators, hashed one-time recovery codes, TOTP replay prevention, restricted MFA setup/challenge tokens, a fresh step-up for refund approval, idle session expiry/revocation, persistent global API quotas and a hash-linked audit chain. These extend BuildPro's existing role/owner checks and per-client authentication throttling. They remain source-level implementations pending PostgreSQL/browser/provider tests; the audit chain is not externally immutable and legacy rows are unverified.


## Refresh-token parity

WedFlow now uses opaque, hash-only refresh credentials with single-use rotation, replay-family revocation, 30-minute inactivity expiry and a 30-day absolute family ceiling. Administrator sessions are issued only after TOTP enrollment/challenge; refresh cannot create a new finance step-up. Source and integration tests are present; full PostgreSQL and browser verification remain pending.
