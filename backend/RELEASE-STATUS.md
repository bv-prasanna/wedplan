# WedFlow — release status (5 December 2026)

**Release decision: NOT UAT-CERTIFIED / NOT PRODUCTION-READY.**

## Security and application source committed on this review branch

- Java 21 Spring Boot API with stateless opaque bearer tokens, SHA-256 token hashes, BCrypt cost 12, 72-byte UTF-8 password ceiling, dummy bcrypt check and configurable 120-minute token lifetime.
- Persistent PostgreSQL per-client authentication rate limiting, explicit trusted-proxy parsing, email login attempt throttling and cleanup.
- One-time password recovery using a 256-bit random token, hash-only database persistence, 20-minute expiry, per-email and per-IP throttling, generic response, bounded async email dispatch and session revocation.
- Database-loaded role authorities, method security and explicit administrator/finance annotations, in addition to SQL ownership checks.
- Request body 1 MiB limit (including chunked bodies), 16 KiB request-header limit, safe 413 and problem responses, request/correlation IDs, API telemetry and security event logs.
- Exact CORS allowlist, static CSP/HSTS/browser headers, Actuator health/info only and hidden health details.
- Razorpay order/webhook/refund controls, payment event idempotency and reconciliation workflow; no live provider test is claimed.
- Flyway V1–V18, security comparison with BuildPro, ASVS remediation matrix, security test matrix, SECURITY.md, Dependabot configuration and updated deployment/KT documents.

## Source versus execution evidence

| Gate | Current evidence |
|---|---|
| Security changes on review branch | Yes; verify current branch head SHA |
| Web JavaScript syntax / unit tests | Not executed in this environment after latest edits |
| Java 21 Maven compile / JUnit | Not executed |
| PostgreSQL 16 Flyway V1–V18 and integration tests | Not executed |
| JaCoCo coverage | Not measured |
| Brevo password reset email delivery | Not verified |
| Browser CSP/CORS/accessibility and recovery UX | Not verified |
| Razorpay sandbox checkout/refund/webhook | Not verified |
| TLS/proxy/secrets/backup/restore configuration | Not verified |
| CodeQL/SAST | Manual workflow added; not executed |
| SCA/DAST/penetration test | Not executed |

## Remaining security blockers

Email verification, admin/finance MFA or step-up, refresh-token rotation, global API rate limiting, tamper-evident audit, external security scanning, penetration testing and production environment validation. Per-email failed-login lockout can be abused to temporarily lock a target account and needs operational monitoring/review. Frontend API origin must be added to CSP connect-src before deployment.

## Functional blockers

Vendor settlements/payouts, planner collaborators, itemized quote versions, guest seating/dietary workflows, support/disputes and advanced analytics remain incomplete. Razorpay order/refund reconciliation needs sandbox and finance UAT. SMS is not implemented.

## Required verification

    cd web && npm run verify && cd ..
    mvn -B -f backend/pom.xml clean verify

Run the manual workflow against PostgreSQL 16, retain Surefire/JaCoCo/Node reports and inspect migration history at the release SHA. Do not deploy without a tested backup/restore and signed UAT.

[Security baseline](../docs/architecture-kt/SECURITY-BASELINE-BUILDPRO.md) · [Security matrix](../docs/architecture-kt/SECURITY-REMEDIATION-MATRIX.md) · [Security tests](../docs/architecture-kt/SECURITY-TEST-MATRIX.md) · [Architecture](../docs/architecture-kt/SYSTEM_ARCHITECTURE.md) · [Deployment](../docs/architecture-kt/DEPLOYMENT_TOPOLOGIES.md) · [ER](../docs/architecture-kt/ER_FULL_DOMAIN.md) · [Schema](../docs/architecture-kt/SCHEMA_INDEX.md) · [Maintenance/KT](../docs/architecture-kt/DEPLOYMENT_MAINTENANCE_KT.md).


## Security hardening added in the continuation

- Email verification for new accounts, generic resend response, 24-hour one-time code and grandfathered pre-existing accounts.
- Mandatory TOTP MFA for ADMIN/SUPER_ADMIN, AES-256-GCM encrypted secrets, one-time hashed recovery codes, TOTP replay prevention, restricted setup/challenge tokens and 10-minute financial step-up.
- 30-minute idle session expiry, session inventory and revoke-one/revoke-others APIs; 120-minute absolute access-token ceiling remains configurable.
- Persistent global read/write API quotas, with hashed client identifiers and fail-closed database behavior.
- New audit events use a transaction-locked SHA-256 hash chain with scheduled integrity checks and an administrator status endpoint. Pre-V17 events are legacy/unverified; no external immutable anchor exists.
- Login failure throttling is scoped to email/client pairs so one hostile client cannot impose a victim-wide account lockout.

**Verification remains outstanding:** Java/Maven and PostgreSQL Flyway integration, Node test suite, CodeQL/SCA, real Brevo delivery, browser MFA/session UAT, Razorpay sandbox and independent penetration testing have not been executed for this new head. Do not promote this source branch to production until all mandatory gates pass.


## Rotating refresh sessions

Opaque access tokens now expire after 15 minutes by default. A separate 256-bit refresh token is stored hash-only and rotated on each refresh; the family has a 14-day sliding refresh expiry, 30-minute idle expiry and 30-day absolute ceiling. Reuse of a rotated token revokes the complete family and its access tokens. Refresh credentials are never accepted as API bearer tokens. The browser keeps both tokens in per-tab sessionStorage; this remains JavaScript-readable and is a documented XSS residual risk.


V18 adds role-bound rotating refresh sessions. Existing access tokens with no family are revoked during migration and users must authenticate again. Full Java/PostgreSQL and browser verification is still pending.
