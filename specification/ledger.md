# Double-entry ledger — full detail (PV-13)

Status: full detail for P2.1-S1. Language-neutral. Supersedes the P0.4-S3 outline.

## Idea

Every money movement is recorded as balanced journal entries, posted atomically, never edited. History can be replayed to rebuild every balance.

## Journal entry

```
{ entry_id, tenant_id, business_event_id, posted_at, lines[] }
line = { account, direction (debit|credit), amount (money.md), currency }
```

## Rules

- Each journal entry has ≥ 2 lines; lines sum to zero per currency (checked arithmetic, money.md).
- Entries are append-only: the runtime role has no UPDATE/DELETE on journal tables.
- Corrections are new reversing entries linked to the original (`reverses_entry_id`).
- Posting is idempotent per business event (unique `(tenant_id, business_event_id)`).
- Balances and holds are projections rebuildable by replay from zero.
- Unbalanced or duplicate posting is impossible through the runtime role (database constraints + invariant engine, PV-14).

## Accounts

- `customer_clearing`, `provider_clearing`, `merchant_receivable`, `merchant_payable`, `fee_revenue`, `suspense`.
- Every account belongs to exactly one tenant.

## Posting

- Posting is one transaction: insert entry + lines + update projections.
- A posting that would make any account negative (where prohibited) is rejected.
- Reversal of a posted entry is a new entry with negated lines; the original is never touched.

## Test vectors

- V-LG-1: entry with lines [debit 10000 NGN, credit 10000 NGN] posts; replay reproduces balance.
- V-LG-2: entry with lines [debit 10000 NGN, credit 9999 NGN] is rejected (unbalanced).
- V-LG-3: duplicate business_event_id is rejected (idempotent posting).
- V-LG-4: reversal of V-LG-1 restores balances to zero.
- V-LG-5: replay from zero reproduces every projection exactly.
