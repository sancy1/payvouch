# Tamper-evident evidence log — full detail (PV-46)

Status: full detail for P2.1-S1. Language-neutral. Supersedes the P0.4-S3 outline.

## Idea

An append-only, hash-linked record of state changes, decisions and administrative actions. It complements the ledger; it never replaces it.

## Chain entry

```
{ seq, tenant_id, event_type, schema_version, occurred_at, recorded_at, redacted_payload, prev_hash, entry_hash }
```

`entry_hash = SHA-256( prev_hash || canonical_json(entry_without_hash) )`

- `prev_hash` is the `entry_hash` of the previous entry for the same tenant, or 64 zero hex chars for the genesis entry.
- `canonical_json` is the deterministic JSON encoding (sorted keys, no whitespace, UTF-8) of the entry without `entry_hash`.
- `seq` is a per-tenant monotonically increasing integer starting at 1.

## Rules

- Append-only; the runtime role has INSERT and SELECT only (no UPDATE/DELETE).
- Editing, deleting or reordering any entry is detectable by recomputing the chain.
- **A hash chain alone cannot detect total replacement.** Detection of whole-chain replacement requires periodic signed checkpoints anchored outside the database. This is required, not optional.
- Checkpoints are signed with an established signature algorithm (RSA-PSS or ECDSA over the chain head) using a key the runtime database role cannot read.
- Checkpoints are stored outside the database (file, object storage, or a second system).
- Receipts (IN-03, Phase 4) are signed subsets verifiable offline in every language.
- Complements bank and provider records; proves what was recorded here, not what a bank did.

## Checkpoint

```
{ tenant_id, seq, head_hash, signed_at, signature, key_id }
```

- `signature` covers `canonical_json({ tenant_id, seq, head_hash, signed_at, key_id })`.
- `verify()` reports the first bad link (index and reason) or OK.
- Whole-chain replacement is detected when the recomputed head does not match a trusted checkpoint.

## Test vectors

- V-EV-1: genesis entry hash = SHA-256(zeros64 || canonical(genesis_without_hash)).
- V-EV-2: editing payload of entry N changes entry_hash[N] and every later prev_hash → verify reports first bad link at N.
- V-EV-3: deleting entry N breaks the chain at N+1 (prev_hash mismatch) → verify reports first bad link at N+1.
- V-EV-4: reordering two entries breaks the chain at the second reordered entry.
- V-EV-5: replacing the whole chain with a freshly computed valid chain is undetectable by the chain alone, but the head differs from the last trusted checkpoint → detected.
