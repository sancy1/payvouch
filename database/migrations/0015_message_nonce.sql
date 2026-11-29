-- P2.8-S2: secure transport, message signing and trusted time (PV-37).
-- Nonce store for replay protection of PayVouch's own messages.

CREATE TABLE IF NOT EXISTS message_nonce (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  nonce text NOT NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, nonce)
);
CREATE INDEX IF NOT EXISTS message_nonce_expiry_idx ON message_nonce (expires_at);

REVOKE UPDATE, DELETE ON message_nonce FROM payvouch_runtime;
GRANT SELECT, INSERT ON message_nonce TO payvouch_runtime;
