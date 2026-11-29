-- P2.3-S3: retry budgets (PV-12).
CREATE TABLE IF NOT EXISTS retry_budget (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  attempts_used int NOT NULL DEFAULT 0,
  max_attempts int NOT NULL DEFAULT 3,
  window_start timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, operation_id),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation
);

REVOKE UPDATE, DELETE ON retry_budget FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON retry_budget TO payvouch_runtime;
