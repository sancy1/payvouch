# ADR-0007: Append-only history enforced by database role
Status: accepted
Context: PV-46, PV-13. History must not be rewritable by the application.
Decision: The runtime role has no UPDATE/DELETE on operation_event, payment_intent and (Phase 2) journal/evidence tables. Corrections are new entries.
Consequences: verified by negative check "history is not rewritable" on PostgreSQL 16.
