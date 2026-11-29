-- P3.1-S1: tenant isolation and permissions (PV-29).
-- Per-service credentials. Deny by default at the application layer.

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'payvouch_api') THEN
    CREATE ROLE payvouch_api LOGIN PASSWORD 'local-dev-only';
  END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'payvouch_worker') THEN
    CREATE ROLE payvouch_worker LOGIN PASSWORD 'local-dev-only';
  END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'payvouch_auditor') THEN
    CREATE ROLE payvouch_auditor LOGIN PASSWORD 'local-dev-only';
  END IF;
END $$;

-- Services inherit the runtime role's table privileges.
GRANT payvouch_runtime TO payvouch_api;
GRANT payvouch_runtime TO payvouch_worker;
GRANT payvouch_runtime TO payvouch_auditor;
