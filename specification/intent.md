# Payment intent contract (PV-02)

Status: draft for approval (P0.4-S1). Language-neutral.

## What an intent is

A versioned, immutable record of what is meant to happen. Its canonical digest identifies exactly that instruction — the thing an approval is bound to (PV-28).

## Fields

| Field | Type | Notes |
|---|---|---|
| `intentId` | UUIDv7 string | Assigned at creation |
| `version` | positive integer | Starts at 1; any critical-field change creates version+1 |
| `tenantId` | UUID string | Part of every key and query |
| `amount` | money object | `{amountMinor: string, currency: string}` per money.md |
| `payer` | reference object | Opaque payer reference supplied by the application |
| `payee` | reference object | Opaque payee reference; verified later where adapters exist |
| `purpose` | string, ≤ 256 chars | Free text, screened for sensitive data |
| `methods` | array of method codes | Permitted payment method families; empty = provider default |
| `expiresAt` | RFC 3339 UTC timestamp or null | Expiry is not proof of non-payment |
| `limits` | object or null | Per-intent caps (e.g. max captures) |
| `metadata` | object | Size-limited (≤ 4 KB canonical), screened for sensitive data; never contains card data |

No field may contain a card number, CVV or PIN — schemas reject them and log filters mask them.

## Canonical form and digest

1. Serialise the intent as JSON per **RFC 8785 (JCS)**: UTF-8, object keys sorted by UTF-16 code units, minimal whitespace, numbers only where the spec allows (amounts are strings, so no floats appear).
2. `digest = lowercase hex SHA-256(canonical_bytes)` — 64 hex chars.
3. `canonVersion` records the canonicalisation version (starts at 1). Changing canonicalisation requires a new version number; old digests remain verifiable under their version.

## Versioning rules

- An intent is immutable. Any change to a critical field (amount, currency, payer, payee, purpose, methods, expiresAt, limits) produces a **new version** with a new digest.
- Approvals bind to `(intentId, version, digest)`; a new version voids earlier approvals.
- Vectors: `conformance/vectors/intent-digest.json` — canonical JSON and expected digests, produced by two independent implementations.

## Invariants

- Same input → same digest in every language (cross-language vector test).
- Any critical-field change → different digest and version.
- Digest is computed over canonical bytes only; never over provider-specific or transport-specific data.
