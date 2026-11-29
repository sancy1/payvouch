-- P2.8-S1: reconciliation (PV-18).
-- Breaks are classified with owner and age. Never auto-adjust the ledger.

CREATE TABLE IF NOT EXISTS recon_import (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  import_id uuid NOT NULL,
  source text NOT NULL,           -- 'camt053', 'provider_settlement'
  filename text NOT NULL,
  record_count int NOT NULL,
  imported_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, import_id)
);

CREATE TABLE IF NOT EXISTS recon_break (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  break_id uuid NOT NULL,
  import_id uuid,
  classification text NOT NULL CHECK (classification IN ('MISSING_INTERNAL','MISSING_EXTERNAL','AMOUNT_MISMATCH','DUPLICATE','UNMATCHED')),
  owner text NOT NULL DEFAULT 'finance',
  age_days int NOT NULL DEFAULT 0,
  reference text,
  amount_minor bigint,
  currency text,
  evidence jsonb NOT NULL DEFAULT '{}',
  state text NOT NULL CHECK (state IN ('OPEN','RESOLVED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  PRIMARY KEY (tenant_id, break_id),
  FOREIGN KEY (tenant_id, import_id) REFERENCES recon_import
);
CREATE INDEX IF NOT EXISTS recon_break_open_idx ON recon_break (tenant_id, state, classification);

REVOKE UPDATE, DELETE ON recon_import, recon_break FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON recon_import TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON recon_break TO payvouch_runtime;
