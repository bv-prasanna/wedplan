-- Rotating opaque refresh-token families; refresh credentials are never accepted as API bearer tokens.
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS family_id UUID;
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS revoked_at TIMESTAMPTZ;
-- Force pre-V18 access tokens to reauthenticate into a managed session family.
UPDATE auth_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE family_id IS NULL AND revoked_at IS NULL;
ALTER TABLE auth_tokens ADD COLUMN IF NOT EXISTS revoked_at TIMESTAMPTZ;
CREATE INDEX IF NOT EXISTS idx_auth_tokens_family_active ON auth_tokens(family_id,revoked_at) WHERE family_id IS NOT NULL;
CREATE TABLE IF NOT EXISTS auth_refresh_tokens (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  family_id UUID NOT NULL,
  issued_role VARCHAR(32) NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_used_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  family_expires_at TIMESTAMPTZ NOT NULL,
  rotated_at TIMESTAMPTZ,
  revoked_at TIMESTAMPTZ,
  replaced_by UUID,
  CHECK (expires_at <= family_expires_at)
);
CREATE INDEX IF NOT EXISTS idx_auth_refresh_user_family ON auth_refresh_tokens(user_id,family_id);
CREATE INDEX IF NOT EXISTS idx_auth_refresh_expiry ON auth_refresh_tokens(expires_at);
