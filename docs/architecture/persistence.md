# Persistence, concurrency and repository design

Sprint P0.5-S1. Status: design for review. Schema sketch: `database/design/data-model.sql` (applied and negative-checked on PostgreSQL 16, 2026-11-28).

## Transactions

| Transaction | Tables | Locks | Isolation | Retryable errors | Crash after commit |
|---|---|---|---|---|---|
| T1 Reserve operation | operation, idempotency_key, operation_event | unique-key insert (tenant,key); row lock on operation | READ COMMITTED | unique violation → replay/conflict path | nothing sent; safe to retry same key |
| T2 Commit attempt + dispatch marker | attempt (dispatch_state=PREPARED→DISPATCHING) | row lock on operation | READ COMMITTED | serialization failure → retry whole tx | attempt row exists; sweeper marks Unknown |
| T3 Record outcome | operation, operation_event, outbox | row lock on operation (row_version check) | READ COMMITTED | stale row_version → reload and re-decide | outcome may be lost → resolver re-reads provider |
| T4 Webhook apply | webhook_inbox, operation, operation_event | inbox row lock; operation row lock | READ COMMITTED | duplicate event_key → no-op | inbox row RECEIVED; reprocessed on restart |
| T5 Permit consume (P2) | execution_permit, attempt, operation_event | permit row lock (consumed_at IS NULL) | READ COMMITTED | permit already consumed → abort | attempt Unknown; no second dispatch |

**Isolation justification:** READ COMMITTED everywhere. Serializable is not needed because every money decision is serialised by row locks on the operation row and unique constraints; SERIALIZABLE would add retries without adding safety. This is a deliberate choice, not a default.

## Leases and fencing tokens

- `attempt.fencing_token` (bigint, monotonic per operation) and `lease_expires_at`.
- A worker takes a lease by updating `lease_expires_at` and incrementing `fencing_token` in one statement; the token is checked on every write.
- A stale worker (lease expired, token superseded) cannot write: its token no longer matches.
- No in-memory lock is ever the guarantee; the database is.

## Migration, backup, restore, retention

- Migrations: single ordered SQL set in `database/migrations/`, applied by every language identically; forward-only, each with a down-note (not auto-reversible for append-only tables).
- Backup: PostgreSQL PITR; restore drill required before Phase 1 gate (P5.1 blueprint).
- Retention: operation/event records kept for the ledger's life; cached idempotency responses may expire; personal data minimised at source.
- **Personal-data erasure vs append-only:** personal data is kept out of append-only records or in separately erasable columns/tables; erasure is a recorded tombstone event, not a delete of history. Legal review in P0.5 (risk R8).

## Runtime role

`payvouch_runtime` has SELECT/INSERT/UPDATE on operational tables and **no UPDATE/DELETE** on `operation_event`, `payment_intent` (and later journal/evidence tables). Verified by negative check "history is not rewritable".
