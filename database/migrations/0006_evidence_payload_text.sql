-- P2.1-S1 fix: redacted_payload must preserve the exact canonical string that was hashed.
-- jsonb normalizes formatting, which breaks hash verification after a DB round-trip.
ALTER TABLE evidence_entry ALTER COLUMN redacted_payload TYPE text;
