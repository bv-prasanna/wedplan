-- Persistent, hashed client-address throttling for public authentication endpoints.
-- Raw IP addresses are never stored. Entries are bounded by a one-day cleanup job.
CREATE TABLE IF NOT EXISTS auth_client_rate_limits (
  route_key VARCHAR(64) NOT NULL,
  client_hash CHAR(64) NOT NULL CHECK (client_hash ~ '^[0-9a-f]{64}$'),
  window_started_at TIMESTAMPTZ NOT NULL,
  request_count INT NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  blocked_until TIMESTAMPTZ,
  PRIMARY KEY (route_key, client_hash)
);
CREATE INDEX IF NOT EXISTS idx_auth_client_rate_limits_window
  ON auth_client_rate_limits(window_started_at);
