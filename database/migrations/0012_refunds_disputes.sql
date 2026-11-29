-- P2.6-S1: refunds, reversals and dispute records (PV-16, PV-20).
-- Refund is its own operation. Concurrent refunds never exceed captured.

CREATE TABLE IF NOT EXISTS refund (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  refund_id uuid NOT NULL,
  operation_id uuid NOT NULL,          -- the refund's own operation
  original_operation_id uuid NOT NULL, -- the captured payment being refunded
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  currency text NOT NULL,
  state text NOT NULL CHECK (state IN ('PENDING','UNKNOWN','SUCCEEDED','FAILED')),
  provider_ref text,
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz,
  PRIMARY KEY (tenant_id, refund_id),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation,
  FOREIGN KEY (tenant_id, original_operation_id) REFERENCES operation
);
CREATE INDEX IF NOT EXISTS refund_original_idx ON refund (tenant_id, original_operation_id);

CREATE TABLE IF NOT EXISTS dispute (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  dispute_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  provider_id text NOT NULL,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  currency text NOT NULL,
  reason text NOT NULL,
  state text NOT NULL CHECK (state IN ('OPEN','EVIDENCE_SUBMITTED','WON','LOST','EXPIRED')),
  deadline timestamptz NOT NULL,
  evidence jsonb NOT NULL DEFAULT '{}',
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, dispute_id),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation
);

REVOKE UPDATE, DELETE ON refund, dispute FROM payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON refund TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON dispute TO payvouch_runtime;
