-- P3.4-S1: saga orchestration (PV-10).
-- Durable step log, compensations, pause on Unknown, manual intervention.

CREATE TABLE IF NOT EXISTS saga (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  saga_id uuid NOT NULL,
  state text NOT NULL CHECK (state IN ('RUNNING','PAUSED','BALANCED','PARKED','FAILED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, saga_id)
);

CREATE TABLE IF NOT EXISTS saga_step (
  tenant_id uuid NOT NULL,
  saga_id uuid NOT NULL,
  step_no int NOT NULL CHECK (step_no > 0),
  step_kind text NOT NULL,
  status text NOT NULL CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED','UNKNOWN','COMPENSATED')),
  compensation_kind text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, saga_id, step_no),
  FOREIGN KEY (tenant_id, saga_id) REFERENCES saga(tenant_id, saga_id)
);

REVOKE UPDATE, DELETE ON saga FROM payvouch_runtime;
REVOKE UPDATE, DELETE ON saga_step FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON saga TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON saga_step TO payvouch_runtime;
