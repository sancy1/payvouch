-- P3.2-S2: tokenisation and method references (PV-34).
-- Applications hold opaque references; provider tokens stay encrypted.

CREATE TABLE IF NOT EXISTS method_reference (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  reference_id text NOT NULL,
  provider text NOT NULL,
  encrypted_token bytea NOT NULL,
  key_id text NOT NULL,
  key_version int NOT NULL,
  state text NOT NULL CHECK (state IN ('ACTIVE','REVOKED','DELETED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz,
  PRIMARY KEY (tenant_id, reference_id)
);

REVOKE UPDATE, DELETE ON method_reference FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON method_reference TO payvouch_runtime;
