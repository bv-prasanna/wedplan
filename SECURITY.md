# Security policy

## Supported version

Security fixes are applied to the default branch and the current supported release. Older deployment snapshots may not receive fixes.

## Reporting a vulnerability

Please do not disclose suspected vulnerabilities in public issues, pull requests, screenshots or discussions.

Use GitHub's **Private vulnerability reporting / Security Advisory** feature for this repository when enabled. If it is not enabled, contact the repository owner through a private channel and include:
- affected commit SHA and component;
- impact and realistic attack preconditions;
- minimal reproduction steps or a non-destructive proof of concept;
- suggested mitigation, if known.

Do not include real customer data, passwords, access tokens, payment secrets, guest lists or precise location records in a report.

## Response expectations

The maintainer will acknowledge a private report, assess severity and affected releases, coordinate a fix, and publish an advisory after a mitigation is available. No fixed response-time SLA is promised.

## Deployment security

Never commit production secrets. Use HTTPS, exact CORS origins, trusted proxy configuration, restricted database credentials, backups, and the security gates in [the remediation matrix](docs/architecture-kt/SECURITY-REMEDIATION-MATRIX.md). A source-level control is not a substitute for production configuration or independent security testing.


## Maintainer repository settings

For this public repository, enable GitHub secret scanning and push protection, Dependabot alerts/security updates, and private vulnerability reporting under the repository security settings. The manual CodeQL workflow is available under Actions and must be run deliberately; a workflow file alone is not a scan result.


## MFA and verification requirements

- New account registrations must verify email before sign-in. Verification tokens are random, one-time, hash-only at rest and expire after 24 hours.
- ADMIN/SUPER_ADMIN access is denied until TOTP enrollment and challenge verification are complete. TOTP secrets are AES-256-GCM encrypted; recovery codes are single-use hashes.
- TOTP time-step replay is rejected; finance refund operations require a recent TOTP/recovery-code step-up.
- Keep WEDFLOW_MFA_ENCRYPTION_KEY in a secret manager. It must be Base64 for exactly 32 random bytes; losing it prevents decrypting enrolled seeds and requires re-enrollment.
- The audit hash chain is not externally anchored. It detects accidental/partial tampering but cannot prevent a database superuser from rewriting all rows and the head.


## Refresh-token protection

Refresh credentials are 256-bit opaque tokens; only SHA-256 hashes are stored. Every refresh rotates the credential. Replay of a rotated token revokes its entire family and related access tokens. Access and refresh sessions expire after 30 minutes idle; the family absolute lifetime is 30 days. Browser sessionStorage remains JavaScript-readable, so XSS protection and CSP must remain enabled.
