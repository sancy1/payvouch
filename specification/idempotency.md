# Durable idempotency (PV-04)

Status: draft for approval (P0.4-S1). Language-neutral. Follows the IETF Idempotency-Key draft behaviour (400/409/422) — the draft is not yet final; its status codes are adopted.

## Scope and key

- Scope = `(tenantId, idemKey)`. The tenant is part of every key and query (INV-14).
- `idemKey`: 1–200 characters, application-chosen (e.g. order ID). Missing key → **400** `missing_idempotency_key`.

## Fingerprint

- `fingerprint = lowercase hex SHA-256(canonical_request_bytes)` where the canonical form is the same JCS rules as intent.md, covering the operation type and all request fields that affect the money movement.
- Same key + same fingerprint → replay (return stored response, or **409** `request_in_progress` while the first is still executing).
- Same key + different fingerprint → **422** `idempotency_mismatch`; the original content must be used.

## Reservation

- Atomic insert of `(tenant, key, fingerprint, operationId)` with a unique constraint; `ON CONFLICT DO NOTHING` → 0 rows means replay/conflict.
- 100 simultaneous identical requests produce exactly one operation and one provider call (C-001).

## Two lifetimes

| Record | Lifetime | Purpose |
|---|---|---|
| Cached response | May expire (provider/profile-defined window) | Fast replay of the original answer |
| Business-operation uniqueness | Life of the ledger | The same key can never start a second logical operation, ever |

## Outbound side

- Calls to providers use the provider's own idempotency mechanism where its profile documents one (e.g. Paystack transfer reference); the retention window is recorded in the profile.
- Where the provider has no idempotency (e.g. Paystack charges — documented), the library relies on its own reservation plus verify-before-retry; it never blindly retries.

## Vectors

`conformance/vectors/idempotency.json` — fingerprint cases (same/different content, canonicalisation edge cases).
