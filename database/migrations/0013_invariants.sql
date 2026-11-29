-- P2.7-S1: financial invariant engine (PV-14).
-- Breach freezes the affected flow and opens a case. Unfreeze is audited.

CREATE TABLE IF NOT EXISTS invariant_case (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  case_id uuid NOT NULL,
  rule text NOT NULL,
  severity text NOT NULL CHECK (severity IN ('CRITICAL','HIGH','MEDIUM')),
  state text NOT NULL CHECK (state IN ('OPEN','FROZEN','RESOLVED')),
  evidence jsonb NOT NULL DEFAULT '{}',
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  PRIMARY KEY (tenant_id, case_id)
);

CREATE TABLE IF NOT EXISTS flow_freeze (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  freeze_id uuid NOT NULL,
  scope text NOT NULL,           -- 'tenant', 'account', 'operation'
  scope_id uuid,                 -- account_id or operation_id when scoped
  reason text NOT NULL,
  state text NOT NULL CHECK (state IN ('ACTIVE','LIFTED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  lifted_at timestamptz,
  lifted_by text,
  PRIMARY KEY (tenant_id, freeze_id)
);
CREATE INDEX IF NOT EXISTS flow_freeze_active_idx ON flow_freeze (tenant_id, scope, scope_id) WHERE state='ACTIVE';

REVOKE UPDATE, DELETE ON invariant_case, flow_freeze FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON invariant_case TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON flow_freeze TO payvouch_runtime;
