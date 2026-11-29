# Data flows

Sprint P0.3-S1. ASCII diagrams; "DB" is the application's PostgreSQL via the storage interface.

## 1. Financial write (the critical path)

```
app ──► PayVouch.Charge(intent, idemKey)
         │ 1. validate intent (schema, money, digest)
         │ 2. BEGIN; insert operation + attempt rows (state CREATED→IN_FLIGHT)
         │ 3. COMMIT                      <-- identity durable BEFORE any network call
         │ 4. call provider adapter ──► provider
         │ 5. provider answers: success | reject | timeout/lost
         │ 6. BEGIN; record outcome + event rows; COMMIT
         └─► return Succeeded | Rejected | Unknown   (never auto-retry)
```

Crash between 3 and 6 → sweeper (P1.5-S4) marks stale in-flight attempts **Unknown**, never retries.

## 2. Webhook

```
provider ──► POST /webhooks/<provider>  (raw bytes)
   verify signature on RAW bytes (constant-time) ── fail? 401, nothing stored
   dedupe by (tenant, provider, event_key) ── duplicate? 200, no second effect
   store inbox row (RECEIVED) ──► confirm with provider API ──► apply state change
   amount/currency mismatch or unmapped status ──► QUARANTINED + case
```

## 3. Resolution (Unknown → fact)

```
resolver ──► schedule: status query → webhook evidence → settlement file
   evidence SUCCEEDED/REJECTED ──► apply transition, close operation
   evidence conclusive-absent ──► NOT_EXECUTED (Phase 2: may grant permit)
   evidence inconclusive ──► stays UNKNOWN, ages on unresolved queue
   conflicting evidence ──► QUARANTINED + case (never overwrite)
```

Resolution **reads**; it never writes money.

## 4. Execution Permit (Phase 2, IN-01)

```
operation UNKNOWN/REJECTED ──► resolver.PermitRetry(op)
   evidence rules per provider profile:
     confirmed rejection | proven never dispatched | confirmed cancellation
     | conclusive absence (only if profile says when 'not found' is final)
   permit = single-use, bound to (operation, intent digest, amount, provider, expiry)
   consume + new attempt in ONE transaction ──► dispatch
   unverified profile ──► ErrNoProof, stays Unknown, goes to a human
```

## 5. Ledger posting (Phase 2)

```
event (captured/refunded/settled) ──► journal entry: lines sum to zero per currency
   synchronous invariant checks inside the posting transaction
   append-only: runtime role has no UPDATE/DELETE on journal tables
   corrections = new reversing entries linked to the original
   projections (balances) rebuildable by replay from zero
```

## 6. Evidence log

```
state change / decision / admin action ──► entry {prev_hash, body, hash=SHA256(prev+canonical(body))}
   periodic signed checkpoint anchored OUTSIDE the database
   edit/delete/reorder any entry ──► detectable; whole-chain replacement ──► detectable vs checkpoint
   complements the ledger; never replaces it
```
