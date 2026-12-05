# WedFlow — deployment blockers and release gates

**Status: BLOCKED — source changes are on a review branch; no successful security workflow or production UAT is verified.** A committed feature or test is not proof of a deployed control.

## Mandatory P0 gates

- [ ] Java 21 Maven clean verify passes at the release SHA; inspect Surefire and JaCoCo reports.
- [ ] Node npm verify passes; test public login, forgot-password and reset-password routes in a browser.
- [ ] Flyway V1–V18 validates and migrates on fresh PostgreSQL UAT; verify constraints and restore evidence.
- [ ] Anonymous admin request returns 401; customer/vendor wrong-role request returns 403; owner isolation tested for every ID-bearing route.
- [ ] Auth per-IP limiter works behind the actual trusted proxy chain; spoofed XFF is ignored; limiter DB failure returns 503.
- [ ] Password reset is generic for known/unknown email, email delivery works, tokens expire after 20 minutes, replay is denied, and all previous sessions are revoked.
- [ ] Bootstrap secrets are supplied once through secret manager and removed; no public admin registration.
- [ ] Exact production WEDFLOW_ALLOWED_ORIGINS; exact API host added to browser CSP connect-src; test real CORS preflight.
- [ ] Backend forward-header processing is disabled. Reverse proxy strips client-supplied forwarded headers, injects its own X-Forwarded-For chain, is configured as a trusted immediate peer, terminates HTTPS, sets HSTS and enforces body/header limits.
- [ ] Request/correlation IDs, safe 400/401/403/404/405/409/413/415/429/500 errors and security logs verified without PII/secrets.
- [ ] Razorpay test-mode checkout, signed capture/failure, duplicate/replayed webhook, refund queue, timeout and manual reconciliation pass.
- [ ] Full page-by-page UI, mobile, keyboard, screen-reader and payment-state UAT signed.
- [ ] TLS, database least privilege, encryption-at-rest, backup/restore, alerting, secret rotation, audit retention and incident/on-call owner verified.
- [ ] Manual CodeQL workflow run for Java/JavaScript; dependency vulnerability scan/SCA, DAST and independent penetration test completed or formally risk-accepted.

## Implemented security controls in source

- Opaque hashed bearer tokens, BCrypt cost 12, 72 UTF-8-byte password ceiling, dummy bcrypt comparison and 120-minute default access-token TTL.
- PostgreSQL-backed auth rate limits by client address/route; explicit trusted proxy parsing; email login lockout and recovery throttles.
- One-time 256-bit password recovery code with 20-minute expiry, hash-only persistence, generic public response, single use and session revocation.
- Method-level administrator/finance authorization plus existing SQL owner checks.
- 1 MiB API body cap including chunked payloads, 16 KiB request-header limit, safe problem JSON and server-generated request/correlation IDs.
- CORS allowlist, static CSP/HSTS/browser headers, security-event logs and limited API telemetry.
- Actuator health/info only, hidden details, liveness/readiness probes.
- Dependabot monthly Maven and GitHub Actions update checks.

## Remaining security gaps

- Email verification, MFA/step-up for administrators and finance, and refresh-token rotation.
- Global business-API rate limits and quotas.
- Per-email lockout can be abused to temporarily lock a victim account; operational monitoring and a less DoS-prone policy still required.
- Best-effort audit persistence is not tamper-evident or guaranteed in the same transaction as business changes.
- No independent security review, SAST/DAST/SCA report, penetration test or production environment validation.
- Client-provided geolocation is not trusted proof of physical presence; it is optional and labelled CLIENT_REPORTED.

## Known product limitations

Vendor settlement/payouts, quote versioning, planner collaboration, guest seating/dietary mapping, support/disputes and advanced analytics remain incomplete. Razorpay order creation still requires provider reconciliation hardening; refund PROCESSING/REQUIRES_RECONCILIATION requires provider-side evidence before any manual action. Email delivery is at-least-once and can duplicate after a crash; SMS is not implemented.

## Runbooks

[Security comparison](../docs/architecture-kt/SECURITY-BASELINE-BUILDPRO.md) · [Security matrix](../docs/architecture-kt/SECURITY-REMEDIATION-MATRIX.md) · [Security tests](../docs/architecture-kt/SECURITY-TEST-MATRIX.md) · [Architecture](../docs/architecture-kt/SYSTEM_ARCHITECTURE.md) · [Deployment](../docs/architecture-kt/DEPLOYMENT_TOPOLOGIES.md) · [ER](../docs/architecture-kt/ER_FULL_DOMAIN.md) · [Schema](../docs/architecture-kt/SCHEMA_INDEX.md) · [Migration script](../docs/architecture-kt/migrate-safe.sh) · [Maintenance/KT](../docs/architecture-kt/DEPLOYMENT_MAINTENANCE_KT.md).

**No production deployment or UAT signoff should be inferred from GitHub commits.**


## Additional P0 security gates introduced in V15–V17

- [ ] Apply V15–V17 only after verified backup/restore and a staging rehearsal; do not use Flyway clean/repair as a shortcut.
- [ ] Configure WEDFLOW_MFA_ENCRYPTION_KEY as Base64 of exactly 32 cryptographically random bytes in the secret manager. Verify restart with the same key can decrypt enrolled secrets; losing the key requires administrator MFA re-enrollment.
- [ ] Verify a new customer cannot sign in until the 24-hour email verification code is confirmed; duplicate registration and resend responses must remain generic. Test Brevo delivery and failed-provider handling.
- [ ] Verify administrator first login produces only a restricted MFA setup token; subsequent login produces only a restricted challenge token until a valid TOTP or unused recovery code is presented.
- [ ] Verify TOTP time-step replay is rejected and refunds require fresh step-up; recovery codes must not be shown again after initial display.
- [ ] Verify 30-minute idle expiry, absolute token expiry, session list, revoke-one and revoke-others behavior across multiple browsers/devices.
- [ ] Tune global read/write API quotas under realistic load; validate 429/Retry-After and fail-closed 503 when the limiter database is unavailable.
- [ ] Run the admin audit integrity endpoint and scheduled verifier; tamper with a staging event to prove detection. Keep the limitation that the database owner can rewrite an unanchored chain visible in release notes.
- [ ] Confirm email verification, MFA, step-up and API quotas do not break CORS, browser routes, Razorpay callbacks or support operations.


## Refresh-token production gates (V18)

- [ ] Apply V18 only after a verified PostgreSQL backup/restore and staging rehearsal.
- [ ] Keep WEDFLOW_ACCESS_TOKEN_TTL_MINUTES at 15 (allowed 5–60) unless a reviewed exception is approved.
- [ ] Set WEDFLOW_REFRESH_TOKEN_TTL_DAYS (default 14, allowed 1–30); the family hard ceiling remains 30 days and inactivity expiry 30 minutes.
- [ ] Verify refresh tokens are hash-only in auth_refresh_tokens and are never accepted as Authorization bearer tokens.
- [ ] Verify successful refresh rotates exactly once; replay of an old token revokes all refresh and access tokens in that family.
- [ ] Verify logout, logout-all, password reset, session revocation and revoke-others also revoke refresh credentials.
- [ ] Verify admin refresh requires verified email and active TOTP enrollment, preserves admin authority, and does not reset the separate 10-minute refund step-up timestamp.
- [ ] Browser UAT must cover a lost refresh response, concurrent requests and multi-tab behavior before production.


- V18 forces pre-existing access tokens without a refresh family to reauthenticate; plan the user communication and support window.
- Refresh families are role-bound; changing an account role invalidates the family at its next refresh.
