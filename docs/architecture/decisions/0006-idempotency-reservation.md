# ADR-0006: Idempotency reservation before any provider call
Status: accepted
Context: PV-04. Duplicate requests must never start the same operation twice.
Decision: Atomic insert of (tenant, key, fingerprint, operationId) with a unique constraint before any provider call; same key + same fingerprint replays or returns 409; same key + different fingerprint returns 422; business uniqueness outlives cached responses.
Consequences: C-001 (100 concurrent identical requests → one operation) is enforced by the database, not by application logic.
