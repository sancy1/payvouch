-- P2.3-S1: full transactional outbox and inbox (PV-09).
-- Delivery is at-least-once. Payloads are redacted before publication.

ALTER TABLE outbox ADD COLUMN IF NOT EXISTS publish_attempts int NOT NULL DEFAULT 0;
ALTER TABLE outbox ADD COLUMN IF NOT EXISTS last_error text;

CREATE TABLE IF NOT EXISTS inbox_message (
  tenant_id uuid NOT NULL,
  consumer text NOT NULL,
  message_key text NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now(),
  processed_at timestamptz,
  PRIMARY KEY (tenant_id, consumer, message_key)
);

CREATE TABLE IF NOT EXISTS outbox_dead_letter (
  tenant_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  seq bigint NOT NULL,
  event_type text NOT NULL,
  payload text NOT NULL,
  attempts int NOT NULL,
  last_error text,
  dead_lettered_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, operation_id, seq)
);

REVOKE UPDATE, DELETE ON inbox_message FROM payvouch_runtime;
GRANT INSERT, SELECT ON inbox_message TO payvouch_runtime;
REVOKE UPDATE, DELETE ON outbox_dead_letter FROM payvouch_runtime;
GRANT INSERT, SELECT ON outbox_dead_letter TO payvouch_runtime;

-- outbox is a queue, not evidence (operation_event is the history): the runtime role may
-- delete dispatched rows for retention and move exhausted rows to the dead-letter table.
GRANT DELETE ON outbox TO payvouch_runtime;
