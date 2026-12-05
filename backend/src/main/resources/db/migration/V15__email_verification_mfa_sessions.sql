-- Email ownership, privileged TOTP MFA, and stateful session lifecycle metadata.
ALTER TABLE app_users ADD COLUMN IF NOT EXISTS email_verified_at TIMESTAMPTZ;
UPDATE app_users SET email_verified_at=created_at WHERE email_verified_at IS NULL;
ALTER TABLE auth_action_tokens DROP CONSTRAINT IF EXISTS auth_action_tokens_purpose_check;
ALTER TABLE auth_action_tokens DROP CONSTRAINT IF EXISTS ck_auth_action_tokens_purpose;
ALTER TABLE auth_action_tokens ADD CONSTRAINT ck_auth_action_tokens_purpose CHECK (purpose IN ('PASSWORD_RESET','EMAIL_VERIFY'));
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS token_kind VARCHAR(24) NOT NULL DEFAULT 'ACCESS';
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS mfa_verified BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS mfa_verified_at TIMESTAMPTZ;
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS last_used_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE auth_tokens DROP CONSTRAINT IF EXISTS ck_auth_tokens_token_kind;
ALTER TABLE auth_tokens ADD CONSTRAINT ck_auth_tokens_token_kind CHECK (token_kind IN ('ACCESS','MFA_CHALLENGE','MFA_SETUP'));
CREATE INDEX IF NOT EXISTS idx_auth_tokens_user_created ON auth_tokens(user_id,created_at DESC);
CREATE TABLE IF NOT EXISTS email_verification_requests (
  email_hash CHAR(64) PRIMARY KEY CHECK (email_hash ~ '^[0-9a-f]{64}$'),
  window_started_at TIMESTAMPTZ NOT NULL,
  request_count INT NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  blocked_until TIMESTAMPTZ
);
CREATE TABLE IF NOT EXISTS user_mfa (
  user_id UUID PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
  secret_ciphertext TEXT,
  pending_secret_ciphertext TEXT,
  pending_expires_at TIMESTAMPTZ,
  enabled_at TIMESTAMPTZ,
  last_totp_step BIGINT,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK ((enabled_at IS NULL AND secret_ciphertext IS NULL) OR (enabled_at IS NOT NULL AND secret_ciphertext IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS user_mfa_recovery_codes (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  code_hash CHAR(64) NOT NULL CHECK (code_hash ~ '^[0-9a-f]{64}$'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  used_at TIMESTAMPTZ,
  UNIQUE(user_id,code_hash)
);
CREATE INDEX IF NOT EXISTS idx_user_mfa_recovery_unused ON user_mfa_recovery_codes(user_id,created_at) WHERE used_at IS NULL;
