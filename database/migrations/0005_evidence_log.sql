-- P2.1-S1: tamper-evident evidence log (PV-46).
-- Append-only hash-linked entries; runtime role has INSERT and SELECT only.

CREATE TABLE IF NOT EXISTS evidence_entry (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  seq bigint NOT NULL,
  event_type text NOT NULL,
  schema_version int NOT NULL DEFAULT 1,
  occurred_at timestamptz NOT NULL,
  recorded_at timestamptz NOT NULL DEFAULT now(),
  redacted_payload text NOT NULL,
  prev_hash text NOT NULL,
  entry_hash text NOT NULL,
  PRIMARY KEY (tenant_id, seq)
);

CREATE UNIQUE INDEX IF NOT EXISTS evidence_entry_hash_idx ON evidence_entry (tenant_id, entry_hash);

-- Append-only: no UPDATE or DELETE for the runtime role.
REVOKE UPDATE, DELETE ON evidence_entry FROM payvouch_runtime;
GRANT INSERT, SELECT ON evidence_entry TO payvouch_runtime;
