-- P2.5-S1: balances, holds and double-spend protection (PV-15, PV-07).
-- Projections are rebuildable from the ledger. Holds expire; Unknown keeps its hold.

CREATE TABLE IF NOT EXISTS balance_projection (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  account_id uuid NOT NULL,
  currency text NOT NULL,
  settled bigint NOT NULL DEFAULT 0,
  pending bigint NOT NULL DEFAULT 0,
  reserved bigint NOT NULL DEFAULT 0,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, account_id, currency),
  FOREIGN KEY (tenant_id, account_id) REFERENCES ledger_account
);

CREATE TABLE IF NOT EXISTS hold (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  hold_id uuid NOT NULL,
  account_id uuid NOT NULL,
  operation_id uuid,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  currency text NOT NULL,
  state text NOT NULL CHECK (state IN ('ACTIVE','CAPTURED','RELEASED','EXPIRED')),
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  PRIMARY KEY (tenant_id, hold_id),
  FOREIGN KEY (tenant_id, account_id) REFERENCES ledger_account
);
CREATE INDEX IF NOT EXISTS hold_active_idx ON hold (tenant_id, account_id, currency) WHERE state='ACTIVE';

REVOKE UPDATE, DELETE ON balance_projection, hold FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON balance_projection TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON hold TO payvouch_runtime;
