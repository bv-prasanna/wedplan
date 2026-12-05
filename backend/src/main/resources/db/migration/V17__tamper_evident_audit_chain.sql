-- Hash-chain new audit events. Pre-existing audit rows remain legacy/unverified.
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS chain_sequence BIGINT;
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS previous_hash CHAR(64);
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS event_hash CHAR(64);
ALTER TABLE audit_events ADD COLUMN IF NOT EXISTS canonical_payload TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS ux_audit_events_chain_sequence ON audit_events(chain_sequence) WHERE chain_sequence IS NOT NULL;
CREATE TABLE IF NOT EXISTS audit_chain_heads (
  id SMALLINT PRIMARY KEY CHECK (id=1),
  last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
  last_hash CHAR(64) NOT NULL CHECK (last_hash ~ '^[0-9a-f]{64}$'),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO audit_chain_heads(id,last_sequence,last_hash) VALUES(1,0,repeat('0',64)) ON CONFLICT(id) DO NOTHING;
