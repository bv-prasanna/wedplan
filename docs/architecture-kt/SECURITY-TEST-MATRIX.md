# WedFlow security, status and regression matrix

**Review branch:** `security/buildpro-parity-2026-12-05`  
**Status:** tests added to source; no successful Maven/PostgreSQL or browser run has yet been verified. Do not mark a row PASS until the manual workflow report at the release SHA is retained.

| ID | API / workflow | Positive assertion | Negative assertion | Test source | Priority |
|---|---|---|---|---|---|
| AUTH-01 | register/login | customer registration and login succeed | weak/oversized password, invalid credentials and duplicate registration fail safely | `AuthControllerSecurityTest`, `SecurityApiIntegrationTest` | P0 |
| AUTH-02 | opaque bearer | valid token maps to current DB user and role | malformed, expired or revoked token does not authenticate | `BearerFilterTest`, `SecurityApiIntegrationTest` | P0 |
| AUTH-03 | logout | token revoked; logout-all clears sessions | replay after logout/reset denied | Existing account tests; add DB replay test | P0 |
| AUTH-04 | auth throttling | trusted proxy chain resolves client correctly | spoofed XFF ignored; limit returns 429/Retry-After; DB failure returns 503 | `AuthRateLimitFilterTest`, `LoginAttemptServiceTest` | P0 |
| AUTH-05 | password recovery | generic response and one-time email reset code | unknown account does not disclose existence; invalid/expired/replayed token rejected; previous sessions revoked | `PasswordRecoveryServiceTest`, web route assertions | P0 |
| AUTH-06 | password policy | bcrypt cost 12; password accepted within 72 UTF-8 bytes | over-72-byte password rejected rather than bcrypt prefix truncation | `AuthControllerSecurityTest` | P0 |
| RBAC-01 | admin APIs | administrator authority can be provisioned by controlled bootstrap | anonymous admin request 401; customer admin request 403; no public role elevation | `SecurityApiIntegrationTest`, `SuperAdminBootstrapTest` | P0 |
| RBAC-02 | data ownership | owner reads/mutates own records | cross-owner wedding/vendor/guest/payment identifiers denied | Existing controller tests; expand PostgreSQL IDOR matrix | P0 |
| DATA-01 | wedding delete | no-history wedding removable | enquiries/bookings yield 409 | Existing controller/source checks | P0 |
| DATA-02 | guests/RSVP | owner manages own guest list | foreign wedding/guest denied | Existing API tests; extend integration coverage | P0 |
| VEND-01 | vendor approval | admin approval persists | customer/vendor cannot approve; unapproved vendor cannot quote | `VendorApprovalGuardTest`, `SecurityApiIntegrationTest` | P0 |
| BOOK-01 | booking | accepted quote reserves date | duplicate and concurrent booking denied | Existing booking tests | P0 |
| PAY-01 | checkout | order amount/currency match | cross-owner order creation denied | Existing Razorpay tests | P0 |
| PAY-02 | webhook | valid HMAC capture handled once | bad signature/replay/amount/currency mismatch denied | `RazorpaySignatureTest`, `RazorpayWebhookValidationTest` | P0 |
| PAY-03 | refund | eligible admin-approved refund queued | customer 403; duplicate key/over-refund/cancel conflict denied; ambiguous provider result never blindly retried | `RefundControllerSecurityTest`, `RefundDispatchWorkerTest` | P0 |
| PAY-04 | settlement | reconciled vendor ledger | double payout and negative net denied | Financial reconciliation still incomplete | P0 |
| NOTIF-01 | outbox | email delivery state recorded | provider outage retries without false success; stale leases recovered | `NotificationWorkerRecoveryTest` | P0 |
| AUDIT-01 | geolocation | paired coordinates recorded as CLIENT_REPORTED | invalid range, incomplete pair and excessive accuracy rejected | `ApiAuditInterceptorTest`, `EventLocationTest` | P0 |
| SEC-01 | errors | safe 4xx/5xx + request/correlation reference | no stack trace, PII, token or secret leakage | `ApiErrorHandlerTest`, `ApiErrorStatusTest`, `SecurityApiIntegrationTest` | P0 |
| SEC-02 | CORS | exact configured origin accepted | unconfigured origin and TRACE rejected; no credentialed wildcard | `SecurityCorsTest` | P0 |
| SEC-03 | body limit | API accepts body up to 1 MiB | declared and chunked bodies over 1 MiB return 413 | `RequestBodyLimitFilterTest` | P0 |
| SEC-04 | request ID | server-generated request/correlation IDs returned | caller-supplied IDs are not trusted; MDC cleared | `RequestIdFilterTest` | P0 |
| SEC-05 | abuse | authentication and recovery throttles enforced | repeated login/register/recovery attempts blocked | `AuthRateLimitFilterTest`, `PasswordRecoveryServiceTest` | P0 |
| UI-01 | XSS/CSP | escaped user content and strict script CSP | no inline script execution or broad image/API destinations by default | `core.test.mjs`, `routes.test.mjs` | P1 |
| UI-02 | auth recovery | forgot/reset screens submit correct APIs | stale session token does not block public recovery route | `routes.test.mjs` | P1 |
| UI-03 | workspace screens | responsive and accessible | empty/error/offline/retry handled | Browser UAT pending | P1 |

## BuildPro parity test pattern

- Keep real security filters and method security active in MVC/integration tests.
- Test anonymous 401 and authenticated wrong-role 403 with correlation IDs.
- Exercise trusted-proxy parsing and spoofed forwarded-header rejection.
- Use real PostgreSQL + Flyway for repository/API integration tests; do not replace with H2 or globally disable migrations.
- Preserve Java 21 Maven reports and web Node reports for the exact release SHA.
- Antivirus scanning is not applicable while WedFlow has no file-upload API; if uploads are introduced, add quarantine and ClamAV/equivalent tests before enabling them.

## Required execution

```bash
cd web && npm run verify && cd ..
mvn -B -f backend/pom.xml clean verify
```

The manual GitHub workflow provisions PostgreSQL 16 and runs Flyway through application startup. Attach test reports, JaCoCo XML/HTML, migration history, timestamp and commit SHA. A code review or a test class in the repository is not evidence that the test passed.


## Additional identity, availability and audit tests

| ID | API / workflow | Positive assertion | Negative assertion | Test source | Priority |
|---|---|---|---|---|---|
| AUTH-07 | email verification | new registration sends a 24-hour one-time code after commit; verified account can sign in | unknown email response remains generic; invalid, expired or replayed code rejected; resend throttled | EmailVerificationServiceTest, SecurityApiIntegrationTest | P0 |
| AUTH-08 | administrator MFA | admin enrollment returns TOTP secret; confirmation enables MFA and issues full access token; challenge yields access token | setup/challenge token cannot call unrelated APIs; invalid TOTP/recovery code denied; recovery code works once; TOTP time-step replay denied | MfaServiceTest, AdminMfaIntegrationTest, BearerFilterTest | P0 |
| AUTH-09 | privileged step-up | administrator can refresh MFA verification before a refund | refund is rejected when MFA proof is older than 10 minutes; recovery codes are one-time | RefundControllerSecurityTest | P0 |
| AUTH-10 | session lifecycle | sessions are listed and an owned session or all other sessions can be revoked | cross-user session ID cannot be revoked; 30-minute idle token and expired token denied | BearerFilterTest; account-session integration tests pending | P0 |
| SEC-06 | global API quotas | read/write route buckets enforce configured per-client quotas | over-limit returns 429/Retry-After; DB outage fails closed with 503; OPTIONS/auth/webhook bypass documented filters | ApiRateLimitFilterTest | P0 |
| AUDIT-02 | hash-chain integrity | appended audit events extend the previous hash and head sequence | altered/deleted/reordered event is detected; legacy rows remain explicitly unverified | AuditIntegrityController; PostgreSQL tamper test pending | P0 |


## PostgreSQL integration coverage added

| ID | Workflow | Assertion | Test |
|---|---|---|---|
| AUDIT-03 | audit-chain integrity | A newly appended event extends the head; a modified canonical payload is detected and the test transaction rolls back | AuditChainIntegrationTest |
| AUTH-11 | session lifecycle | A user can list sessions, revoke other sessions and cannot revoke another user's session by ID | AccountSessionIntegrationTest |


| AUTH-12 | refresh rotation and replay | valid refresh token rotates to a new hash-only credential and access token; active session remains listed once | reuse of a rotated token revokes the complete family and all access tokens; idle/expired/family-expired refresh denied | AccountSessionIntegrationTest | P0 |

| AUTH-13 | MFA brute-force throttling | MFA verification/setup routes use a stricter 5-request-per-minute client limit | request 6 is throttled with 429/Retry-After; limiter database outage fails closed | AuthRateLimitFilterTest | P0 |
| AUTH-14 | MFA recovery replay | a previously consumed TOTP step and a previously consumed recovery code cannot be reused | replayed TOTP/recovery code returns 401 | AdminMfaIntegrationTest | P0 |
