-- Short-lived, single-use password recovery tokens. Raw tokens are never persisted.
CREATE TABLE IF NOT EXISTS auth_action_tokens (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  token_hash CHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('PASSWORD_RESET')),
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_auth_action_tokens_user_purpose
  ON auth_action_tokens(user_id,purpose,created_at DESC);

-- Per-email recovery throttling is pseudonymized and independent of account existence.
CREATE TABLE IF NOT EXISTS auth_recovery_requests (
  email_hash CHAR(64) PRIMARY KEY CHECK (email_hash ~ '^[0-9a-f]{64}$'),
  window_started_at TIMESTAMPTZ NOT NULL,
  request_count INT NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  blocked_until TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_auth_recovery_requests_window
  ON auth_recovery_requests(window_started_at);
