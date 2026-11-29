-- P2.2-S1: permit binding to amount and currency (specification/permit.md).
ALTER TABLE execution_permit ADD COLUMN IF NOT EXISTS amount_minor bigint;
ALTER TABLE execution_permit ADD COLUMN IF NOT EXISTS currency text;
