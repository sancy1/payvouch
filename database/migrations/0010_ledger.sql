-- P2.4-S1: double-entry append-only ledger (PV-13).
-- Corrections are new entries. Runtime role: INSERT and SELECT only.

CREATE TABLE IF NOT EXISTS ledger_account (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  account_id uuid NOT NULL,
  kind text NOT NULL CHECK (kind IN ('ASSET','LIABILITY','EQUITY','REVENUE','EXPENSE')),
  currency text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, account_id)
);

CREATE TABLE IF NOT EXISTS ledger_journal (
  tenant_id uuid NOT NULL REFERENCES tenant(tenant_id),
  journal_id uuid NOT NULL,
  business_event_id text NOT NULL,
  description text NOT NULL DEFAULT '',
  reversal_of uuid,
  posted_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, journal_id),
  UNIQUE (tenant_id, business_event_id)
);

CREATE TABLE IF NOT EXISTS ledger_line (
  tenant_id uuid NOT NULL,
  journal_id uuid NOT NULL,
  line_no int NOT NULL CHECK (line_no > 0),
  account_id uuid NOT NULL,
  amount_minor bigint NOT NULL CHECK (amount_minor <> 0),
  currency text NOT NULL,
  PRIMARY KEY (tenant_id, journal_id, line_no),
  FOREIGN KEY (tenant_id, journal_id) REFERENCES ledger_journal,
  FOREIGN KEY (tenant_id, account_id) REFERENCES ledger_account
);

-- Deferred balance check: at commit, every journal must sum to zero per currency.
CREATE OR REPLACE FUNCTION ledger_check_balance() RETURNS trigger AS $$
DECLARE
  jid uuid;
  tid uuid;
  bad record;
BEGIN
  tid := NEW.tenant_id;
  jid := NEW.journal_id;
  FOR bad IN
    SELECT currency, SUM(amount_minor) AS total
    FROM ledger_line
    WHERE tenant_id = tid AND journal_id = jid
    GROUP BY currency
    HAVING SUM(amount_minor) <> 0
  LOOP
    RAISE EXCEPTION 'ledger journal % is unbalanced in %: %', jid, bad.currency, bad.total;
  END LOOP;
  RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS ledger_line_balance ON ledger_line;
CREATE CONSTRAINT TRIGGER ledger_line_balance
  AFTER INSERT ON ledger_line
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION ledger_check_balance();

-- Append-only: runtime role has INSERT and SELECT only.
REVOKE UPDATE, DELETE ON ledger_account, ledger_journal, ledger_line FROM payvouch_runtime;
GRANT SELECT, INSERT ON ledger_account, ledger_journal, ledger_line TO payvouch_runtime;
