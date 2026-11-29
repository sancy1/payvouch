# ADR-0008: Leases and fencing tokens for workers
Status: accepted
Context: PV-08. Stale workers must not write after losing their lease.
Decision: attempt rows carry lease_expires_at and a monotonic fencing_token per operation; every worker write checks the token; the database is the guarantee, never an in-memory lock.
Consequences: kill tests (P1.5-S4) prove at most one provider call per operation.
