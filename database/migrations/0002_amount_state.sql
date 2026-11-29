-- Migration 0002: amount dimension state on operation (PV-05 four dimensions).
ALTER TABLE operation ADD COLUMN IF NOT EXISTS amount_state text NOT NULL DEFAULT 'NONE'
  CHECK (amount_state IN ('NONE','PARTIAL','FULL','PARTIAL_REFUND','FULL_REFUND'));
