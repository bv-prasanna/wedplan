# WedFlow — system architecture and event lifecycles

**Source reviewed:** `bv-prasanna/wedplan` on 10 November 2026. These diagrams describe the code in `backend/`, `web/` and Flyway migrations **V1–V17**; they are not confirmation of deployed infrastructure, passing CI or complete SRS coverage.

## Application architecture

```mermaid
flowchart LR
  Couple[Couple / wedding organiser] --> Web[Static responsive web SPA]
  Vendor[Vendor / service provider] --> Web
  Admin[Administrator / finance] --> Web
  Web --> HTTP[Spring Boot REST API /api/v1]
  HTTP --> Auth[Bearer token authentication / role and owner checks]
  HTTP --> Validation[DTO validation / business rules]
  HTTP --> Audit[Request IDs / HTTP status / optional client GPS]
  Auth --> Domain[Weddings / guests / schedules / catering]
  Validation --> Domain
  Domain --> Commerce[Enquiries / quotes / vendor bookings]
  Domain --> Finance[Payment intents / refunds]
  Domain --> Notify[In-app notifications / outbound email]
  Audit --> PG[(PostgreSQL / Flyway V1–V12)]
  Commerce --> PG
  Finance --> PG
  Notify --> PG
  Finance --> PaymentWorker[Queued refund dispatch worker]
  PaymentWorker --> Razorpay[Razorpay REST]
  Razorpay --> Webhook[Signed webhook / duplicate event guard]
  Webhook --> PG
  Notify --> EmailWorker[Notification retry/lease worker]
  EmailWorker --> Brevo[Brevo email API]
```

The backend uses Java 21, Spring Boot, JDBC and Flyway; the frontend is dependency-free JavaScript/CSS/HTML under `web/`. The web uses short-lived client geolocation consent with `X-Geo-*` mutation headers, captured only when available. These are **self-reported** coordinates and are not independent proof of physical presence. There is **no native mobile application** in this repository.

## Customer, vendor and admin journeys

```mermaid
sequenceDiagram
  autonumber
  actor Customer
  participant Web as WedFlow web
  participant API as Spring API
  participant DB as PostgreSQL
  actor Vendor
  actor Admin
  Customer->>Web: Sign in and create wedding
  Web->>API: Authenticated wedding request
  API->>DB: Enforce wedding owner and save
  Customer->>Web: Send approved vendor enquiry
  Web->>API: POST /weddings/{id}/enquiries
  API->>DB: Check vendor approved; persist
  Vendor->>API: Send quote
  API->>DB: Check vendor owner and approval
  Customer->>API: Accept quote for service date
  API->>DB: Lock quote/vendor and reserve unique date
  Customer->>API: Create payment intent
  API->>DB: Lock booking; reserve unpaid balance
  Customer->>API: Request Razorpay checkout order
  API->>Razorpay: Create/reuse payment order
  Note over API,Razorpay: Order creation still requires provider failure/idempotency UAT
  Razorpay-->>API: HMAC-signed payment webhook
  API->>DB: Verify event, amount, currency and mark VERIFIED
  Customer->>API: Cancel confirmed booking
  API->>DB: Mark CANCELLED
  Admin->>API: Review cancellation, fee and refund amount
  API->>DB: Create idempotent QUEUED refund request
  API-->>Admin: 202 Accepted (not processed)
  Note over API,DB: Worker claims QUEUED after commit, submits once
  API->>Razorpay: Submit provider refund
  Razorpay-->>API: Signed refund processed/failed
  API->>DB: Reconcile provider callback and local refund status
```

**State semantics:** `PENDING` or `QUEUED` does not mean money was captured, transferred or returned. `VERIFIED` payment means the server accepted a validated captured webhook; a refund is `PROCESSED` only after a verified provider callback. Unknown refund outcomes become `REQUIRES_RECONCILIATION`; never auto-resubmit without a provider audit.

## Ownership and access boundaries

| Boundary | Source behavior | Known limitation |
|---|---|---|
| Authentication | Random 256-bit bearer token, stored hashed; bcrypt password; token revocation | Registration lacks verified-email and password-recovery flow |
| Wedding scope | Owner ID checked for ceremonies, guests, tasks, budgets, enquiries, payments | No planner/collaborator grant model yet |
| Vendor scope | Vendor owner queries; quote sending requires approval | No staff delegation or vendor portfolios |
| Admin | Role check on approvals, summaries and refund queues | Secure admin-account provisioning/bootstrap still required |
| Payment | Wedding owner can create intent/checkout; refunds require admin role and cancelled booking | Payment provider order creation/reconciliation needs further isolation and testing |
| Audit | Request/HTTP status IDs plus optional client GPS; no body logging | Audit persistence is best-effort; strong tamper-evidence/retention requires operations |
| Messaging | In-app inbox, Brevo email with retry worker | SMS, templates, delivery webhooks and duplicate-email minimization incomplete |

## Runtime patterns and maintenance concerns

- **Booking date uniqueness:** `ux_active_vendor_day` permits one confirmed booking per vendor/day. Quote acceptance serializes on database rows; test concurrency with real PostgreSQL.
- **Payments:** `payment_events.provider_event_id` deduplicates signed callbacks; checkout order creation calls the provider while holding a DB transaction and still requires a robust provider order reconciliation path.
- **Refunds:** V11 tracks request key, admin reason/deduction and provider dispatch. PROCESSING state is never automatically retried; an operator must verify the gateway outcome before manual action.
- **Outbox:** V12 adds claim times, retry times and stale lease recovery. Email delivery is at-least-once; process failure after gateway acceptance may resend the same email.
- **Logging:** requestId and API status are returned in problem responses; logs must avoid passwords, bearer tokens, raw payment or PII and client geo unless in access-controlled audit data.
- **Costs/hosting:** cloud service tiers, availability, quotas, mail/SMS fees and gateway charges must be verified before choosing production hosting.

## Next references

[Deployment topology](DEPLOYMENT_TOPOLOGIES.md) · [Full logical ER](ER_FULL_DOMAIN.md) · [SQL and migration catalogue](SCHEMA_INDEX.md) · [Operations and demo handover](DEPLOYMENT_MAINTENANCE_KT.md) · [UAT checklist](../SCREEN-BY-SCREEN-UAT-2026-11-10.md).


## Security trust boundaries and authentication sequence

- Browser uses a tab-scoped opaque bearer token; no authentication cookie is used. CSRF is disabled only because the current API accepts stateless Authorization headers and does not rely on ambient cookies.
- The API validates the token hash and expiry against PostgreSQL, joins the current app_users role, and attaches ROLE_* authority. Method security and controller SQL ownership checks both apply.
- Login/register/password recovery requests pass through a persistent per-client rate limiter. Forwarded client IP headers are considered only when the immediate remote peer is an explicitly trusted proxy.
- Password reset stores only a token hash, expires in 20 minutes, and revokes all sessions on success. Reset email dispatch happens after DB commit on a bounded asynchronous executor.
- All API requests receive a server-generated request and correlation UUID. API telemetry excludes request bodies, query strings, credentials and geolocation headers. Mutating events have best-effort audit rows with optional CLIENT_REPORTED coordinates.
- Razorpay secrets remain server-side; checkout and webhook status are verified server-side. Browser checkout callback is not proof of capture.

See [BuildPro security comparison](SECURITY-BASELINE-BUILDPRO.md), [ASVS remediation matrix](SECURITY-REMEDIATION-MATRIX.md) and [security test matrix](SECURITY-TEST-MATRIX.md). Source presence is not a penetration-test or production certification.


## Identity and security lifecycle (V15–V17)

- New customer registrations create an unverified identity and dispatch a one-time email-verification code after commit. Existing accounts are grandfathered as verified by migration; controlled super-admin bootstrap is verified out-of-band.
- Administrator authentication is a two-step flow: password login returns a short-lived restricted setup/challenge token; only successful TOTP verification produces a normal admin access token. TOTP seeds are AES-GCM encrypted at rest; ten one-time recovery codes are hashed, and TOTP time-step replay is rejected.
- Opaque sessions have a 120-minute absolute TTL and a 30-minute inactivity window. The backend exposes session inventory and user-scoped revocation operations.
- The auth-specific limiter protects identity endpoints; a second persistent API limiter applies read/write quotas per hashed client and resource group.
- New audit rows append to a transaction-locked SHA-256 chain. The integrity endpoint and scheduled monitor compare each event to the previous hash and the stored head. V1–V16 audit history remains unverified; external immutable anchoring is not implemented.


## Refresh-session architecture (V18)

- Successful customer login or completed administrator MFA issues a 15-minute opaque access token plus a 256-bit refresh token.
- The refresh token is hash-only in PostgreSQL and bound to a family. Refresh rotates the old row and creates a replacement in the same family; only the active row appears in the session inventory.
- A family expires absolutely after 30 days, has a 30-minute inactivity limit, and each refresh credential has a sliding lifetime controlled by WEDFLOW_REFRESH_TOKEN_TTL_DAYS.
- Reuse of a rotated token is treated as compromise: the complete family and its access tokens are revoked.
- Administrator refresh is denied if email verification or TOTP enrollment is no longer valid. Refresh does not grant a new financial step-up; refunds still require explicit recent authenticator proof.
