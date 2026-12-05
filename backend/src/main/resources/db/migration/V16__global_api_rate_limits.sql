-- Persistent global API abuse limits. Only a one-way client digest is retained.
CREATE TABLE IF NOT EXISTS api_client_rate_limits (
  route_key VARCHAR(80) NOT NULL,
  method_group VARCHAR(12) NOT NULL CHECK (method_group IN ('READ','WRITE')),
  client_hash CHAR(64) NOT NULL CHECK (client_hash ~ '^[0-9a-f]{64}$'),
  window_started_at TIMESTAMPTZ NOT NULL,
  request_count INT NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  blocked_until TIMESTAMPTZ,
  PRIMARY KEY(route_key,method_group,client_hash)
);
CREATE INDEX IF NOT EXISTS idx_api_client_rate_limits_window ON api_client_rate_limits(window_started_at);
