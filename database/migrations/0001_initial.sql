-- Migration 0001: Phase 1 schema (from the reviewed design database/design/data-model.sql, P0.5-S1).
-- Adds: schema_migrations tracking, separate migrator/runtime roles, ownership.

CREATE TABLE IF NOT EXISTS schema_migrations (
  version text PRIMARY KEY,
  applied_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE tenant (tenant_id uuid PRIMARY KEY, created_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE payment_intent (
  tenant_id uuid NOT NULL REFERENCES tenant,
  intent_id uuid NOT NULL,
  version int NOT NULL CHECK (version > 0),
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
  canonical_json text NOT NULL,
  digest bytea NOT NULL CHECK (octet_length(digest) = 32),
  canon_version int NOT NULL,
  expires_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, intent_id, version));

CREATE TABLE operation (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  public_ref text NOT NULL CHECK (public_ref ~ '^pv-[0-9a-f]{32}$'),
  intent_id uuid NOT NULL,
  intent_version int NOT NULL,
  execution_state text NOT NULL CHECK (execution_state IN
    ('CREATED','IN_FLIGHT','ACTION_REQUIRED','SUCCEEDED','REJECTED','UNKNOWN','NOT_EXECUTED','QUARANTINED')),
  settlement_state text NOT NULL DEFAULT 'NONE',
  dispute_state text NOT NULL DEFAULT 'NONE',
  row_version bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, operation_id),
  UNIQUE (tenant_id, public_ref),
  FOREIGN KEY (tenant_id, intent_id, intent_version) REFERENCES payment_intent (tenant_id, intent_id, version));

CREATE TABLE idempotency_key (
  tenant_id uuid NOT NULL,
  idem_key text NOT NULL CHECK (length(idem_key) BETWEEN 1 AND 200),
  fingerprint bytea NOT NULL,
  operation_id uuid NOT NULL,
  cached_response jsonb,
  response_expires_at timestamptz,
  PRIMARY KEY (tenant_id, idem_key),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation DEFERRABLE INITIALLY DEFERRED);

CREATE TABLE attempt (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  attempt_no int NOT NULL CHECK (attempt_no > 0),
  provider_id text NOT NULL,
  provider_request_ref text NOT NULL,
  provider_ref text,
  dispatch_state text NOT NULL CHECK (dispatch_state IN ('PREPARED','DISPATCHING','ANSWERED','UNKNOWN','NOT_SENT')),
  fencing_token bigint NOT NULL,
  lease_expires_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, operation_id, attempt_no),
  UNIQUE (tenant_id, provider_id, provider_request_ref),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation);

CREATE TABLE operation_event (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  seq bigint NOT NULL,
  event_type text NOT NULL,
  schema_version int NOT NULL,
  occurred_at timestamptz NOT NULL,
  recorded_at timestamptz NOT NULL DEFAULT now(),
  redacted_payload jsonb NOT NULL,
  PRIMARY KEY (tenant_id, operation_id, seq),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation);

CREATE TABLE outbox (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  seq bigint NOT NULL,
  dispatched_at timestamptz,
  PRIMARY KEY (tenant_id, operation_id, seq),
  FOREIGN KEY (tenant_id, operation_id, seq) REFERENCES operation_event);

CREATE TABLE webhook_inbox (
  tenant_id uuid NOT NULL,
  provider_id text NOT NULL,
  event_key text NOT NULL,
  body_sha256 bytea NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now(),
  processed_at timestamptz,
  status text NOT NULL CHECK (status IN ('RECEIVED','CONFIRMING','APPLIED','IGNORED','DEAD')),
  PRIMARY KEY (tenant_id, provider_id, event_key));

CREATE TABLE execution_permit (
  tenant_id uuid NOT NULL,
  permit_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  intent_digest bytea NOT NULL,
  provider_id text NOT NULL,
  evidence jsonb NOT NULL,
  expires_at timestamptz NOT NULL,
  consumed_at timestamptz,
  revoked_at timestamptz,
  PRIMARY KEY (tenant_id, permit_id),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES operation);
CREATE UNIQUE INDEX one_open_permit ON execution_permit (tenant_id, operation_id)
  WHERE consumed_at IS NULL AND revoked_at IS NULL;

-- Roles: migrator owns the schema; runtime gets DML only, never DDL, never history rewrite.
DO $$ BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'payvouch_migrator') THEN
    CREATE ROLE payvouch_migrator NOLOGIN;
  END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'payvouch_runtime') THEN
    CREATE ROLE payvouch_runtime NOLOGIN;
  END IF;
END $$;

GRANT USAGE ON SCHEMA public TO payvouch_migrator, payvouch_runtime;

-- Ownership: the migrator owns every table so future migrations run as it.
ALTER TABLE tenant OWNER TO payvouch_migrator;
ALTER TABLE payment_intent OWNER TO payvouch_migrator;
ALTER TABLE operation OWNER TO payvouch_migrator;
ALTER TABLE idempotency_key OWNER TO payvouch_migrator;
ALTER TABLE attempt OWNER TO payvouch_migrator;
ALTER TABLE operation_event OWNER TO payvouch_migrator;
ALTER TABLE outbox OWNER TO payvouch_migrator;
ALTER TABLE webhook_inbox OWNER TO payvouch_migrator;
ALTER TABLE execution_permit OWNER TO payvouch_migrator;
ALTER TABLE schema_migrations OWNER TO payvouch_migrator;

-- Runtime grants: mutable tables get SELECT/INSERT/UPDATE; append-only get SELECT/INSERT only.
GRANT SELECT, INSERT, UPDATE ON tenant, operation, idempotency_key, attempt, outbox, webhook_inbox, execution_permit TO payvouch_runtime;
GRANT SELECT, INSERT ON payment_intent, operation_event TO payvouch_runtime;
REVOKE UPDATE, DELETE ON payment_intent, operation_event FROM payvouch_runtime;
REVOKE DELETE ON ALL TABLES IN SCHEMA public FROM payvouch_runtime;
