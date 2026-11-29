-- PayVouch Phase 1 data model: DESIGN SKETCH for review in sprint P0.5-S1, not a production migration.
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

-- Business uniqueness: kept for the life of the records. The cached response may be cleared.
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
  tenant_id uuid NOT NULL REFERENCES tenant,
  provider_id text NOT NULL,
  event_key text NOT NULL,          -- derived per provider profile; never the raw signature alone
  body_sha256 bytea NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now(),
  processed_at timestamptz,
  status text NOT NULL CHECK (status IN ('RECEIVED','CONFIRMING','APPLIED','IGNORED','DEAD')),
  PRIMARY KEY (tenant_id, provider_id, event_key));

-- Added in Phase 2 (IN-01): at most one unconsumed permit per operation.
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

-- Runtime role: no rewriting of history.
CREATE ROLE payvouch_runtime NOLOGIN;
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO payvouch_runtime;
REVOKE UPDATE ON operation_event, payment_intent FROM payvouch_runtime;
