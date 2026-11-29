-- P2.9-S1: Money-Flow Fuse, first version (IN-05).
-- Atomic counters per tenant, rail, direction. Hold, do not discard.

CREATE TABLE IF NOT EXISTS fuse_counter (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  rail text NOT NULL,
  direction text NOT NULL CHECK (direction IN ('OUTBOUND','INBOUND')),
  window_start timestamptz NOT NULL,
  total_minor bigint NOT NULL DEFAULT 0,
  count int NOT NULL DEFAULT 0,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, rail, direction, window_start)
);

CREATE TABLE IF NOT EXISTS fuse_state (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  rail text NOT NULL,
  direction text NOT NULL CHECK (direction IN ('OUTBOUND','INBOUND')),
  state text NOT NULL CHECK (state IN ('ACTIVE','TRIPPED')),
  tripped_at timestamptz,
  reason text,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, rail, direction)
);

CREATE TABLE IF NOT EXISTS fuse_reset_audit (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  reset_id uuid NOT NULL,
  rail text NOT NULL,
  direction text NOT NULL,
  reset_by text NOT NULL,
  reason text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, reset_id)
);

REVOKE UPDATE, DELETE ON fuse_counter, fuse_state, fuse_reset_audit FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON fuse_counter TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON fuse_state TO payvouch_runtime;
GRANT SELECT, INSERT ON fuse_reset_audit TO payvouch_runtime;
