-- P2.9-S2: uncertainty-aware budget, first version (IN-06).
-- Unknown money still counts. remaining = limit - spent - reserved - unknown.

CREATE TABLE IF NOT EXISTS budget (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  budget_id uuid NOT NULL,
  limit_minor bigint NOT NULL CHECK (limit_minor > 0),
  currency text NOT NULL,
  window_start timestamptz NOT NULL DEFAULT now(),
  window_end timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, budget_id)
);

CREATE TABLE IF NOT EXISTS budget_reservation (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  reservation_id uuid NOT NULL,
  budget_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  state text NOT NULL CHECK (state IN ('RESERVED','SPENT','RELEASED','UNKNOWN')),
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  PRIMARY KEY (tenant_id, reservation_id),
  FOREIGN KEY (tenant_id, budget_id) REFERENCES budget,
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation
);
CREATE INDEX IF NOT EXISTS budget_reservation_budget_idx ON budget_reservation (tenant_id, budget_id, state);

REVOKE UPDATE, DELETE ON budget, budget_reservation FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON budget TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON budget_reservation TO payvouch_runtime;
