# WedFlow Web

A responsive, dependency-free browser frontend for the Spring Boot REST API. It covers sign-in/register, password recovery, wedding planning, vendor discovery, enquiries, quotes, bookings, payments, catering, notifications, vendor workspace and admin approval.

## Local

1. Start the backend with PostgreSQL and Flyway migrations applied.
2. Run python3 -m http.server 4173 --directory web from the repo root.
3. Set the public API URL in web/config.js for local development, e.g. http://localhost:8080.
4. Include http://localhost:4173 in backend WEDFLOW_ALLOWED_ORIGINS.
5. Run cd web && npm run verify.

## Password recovery

- Forgot-password requests always show the same public response whether or not the email exists.
- If an account exists, a one-time 64-character hex code is sent to the account email.
- Enter the code on the reset-password screen within 20 minutes.
- Successful reset revokes all active sessions; sign in again with the new password.
- The reset code is not stored in the browser or database in raw form.

## Deployment and browser security

Cloudflare Pages: connect this repository, root directory web, no build command, output directory . Set the public HTTPS API URL in config.js before release; backend CORS must whitelist the exact HTTPS frontend origin. Do not place secrets in static files.

The checked-in CSP connect-src default allows only same-origin and local development. Before production, add the exact backend API origin to web/_headers connect-src; do not replace it with a broad https: wildcard. The default img-src is same-origin/data only. Review the CSP against the actual Razorpay checkout and font requirements.

Access tokens are kept in per-tab sessionStorage (not persistent localStorage). This is still JavaScript-readable, so prevent XSS, keep CSP strict and never add unsafe inline scripts. All user-controlled content must be escaped before innerHTML; use textContent for messages. Hiding navigation is not authorization: the backend enforces roles and ownership.

## Security and privacy

The browser may send optional, short-lived client-reported geolocation headers on mutating API requests only after the user enables location. Client coordinates are not trusted proof of presence; denied or missing GPS must not block the business action. See the security remediation matrix and BuildPro comparison.

This is not a certified production application. Verify authentication/recovery, real CORS/CSP, payment provider, role boundaries, accessibility and mobile behavior before release.


## Email verification and administrator MFA

- New registration displays a verification route; enter the 64-character code received by email. A resend request uses the same generic response for known and unknown accounts.
- Administrator first login opens the authenticator setup route. Add the displayed Base32 secret to an authenticator app, confirm a six-digit code and save the ten recovery codes privately.
- Later administrator logins require a six-digit authenticator code or an unused recovery code.
- Finance refund submission requires a fresh authenticator step-up; the proof lasts 10 minutes.
- Session inventory and revocation are available through the account sessions APIs; the browser token remains in per-tab sessionStorage and is JavaScript-readable.


## Refresh and session behavior

- Access credentials expire after 15 minutes; the browser uses a separate refresh credential to obtain a new access token and rotated refresh token.
- The refresh credential is not sent as an Authorization bearer token. It is posted only to /api/v1/auth/refresh.
- Reusing a previously rotated refresh credential revokes the whole session family; the user must sign in again.
- A session has a 30-minute inactivity timeout and 30-day absolute family ceiling. Refresh families are bound to the role at issuance and are revoked if the account role changes.
