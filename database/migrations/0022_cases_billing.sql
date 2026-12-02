-- Cases, disputes and regulatory export (PV-44) + recurring billing schedules (PV-53).
-- Append-only case timeline; billing schedules are updatable (consent, status).

CREATE TABLE IF NOT EXISTS payment_case (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  case_id uuid NOT NULL,
  operation_id uuid,
  case_type text NOT NULL CHECK (case_type IN ('DISPUTE','SCAM_REPORT','REGULATORY')),
  status text NOT NULL CHECK (status IN ('OPEN','CLOSED')),
  deadline timestamptz,
  opened_at timestamptz NOT NULL DEFAULT now(),
  closed_at timestamptz,
  PRIMARY KEY (tenant_id, case_id)
);

CREATE TABLE IF NOT EXISTS payment_case_event (
  tenant_id uuid NOT NULL,
  case_id uuid NOT NULL,
  seq bigint NOT NULL,
  event_type text NOT NULL,
  detail text NOT NULL DEFAULT '',
  occurred_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, case_id, seq),
  FOREIGN KEY (tenant_id, case_id) REFERENCES payment_case(tenant_id, case_id)
);

CREATE TABLE IF NOT EXISTS billing_schedule (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  schedule_id uuid NOT NULL,
  customer_ref text NOT NULL,
  payee_ref text NOT NULL,
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  currency char(3) NOT NULL,
  frequency text NOT NULL CHECK (frequency IN ('MONTHLY','WEEKLY','YEARLY')),
  start_date date NOT NULL,
  consent_ref text,
  status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED','CANCELLED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, schedule_id)
);

REVOKE UPDATE, DELETE ON payment_case FROM payvouch_runtime;
REVOKE UPDATE, DELETE ON payment_case_event FROM payvouch_runtime;
GRANT SELECT, INSERT ON payment_case TO payvouch_runtime;
GRANT SELECT, INSERT ON payment_case_event TO payvouch_runtime;
GRANT SELECT, INSERT, UPDATE ON billing_schedule TO payvouch_runtime;
