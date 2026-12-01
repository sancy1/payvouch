-- Audit fix: saga step transitions must be append-only (rule 10: corrections are new entries).
-- saga_step remains the current-state table; saga_step_event is the immutable log.

CREATE TABLE IF NOT EXISTS saga_step_event (
  tenant_id uuid NOT NULL,
  saga_id uuid NOT NULL,
  step_no int NOT NULL CHECK (step_no > 0),
  step_kind text NOT NULL,
  status text NOT NULL CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED','UNKNOWN','COMPENSATED')),
  compensation_kind text,
  recorded_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, saga_id, step_no, recorded_at),
  FOREIGN KEY (tenant_id, saga_id) REFERENCES saga(tenant_id, saga_id)
);

-- Append-only: no UPDATE or DELETE for the runtime role.
REVOKE UPDATE, DELETE ON saga_step_event FROM payvouch_runtime;
GRANT SELECT, INSERT ON saga_step_event TO payvouch_runtime;
