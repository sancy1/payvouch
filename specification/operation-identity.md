# Operation identity (PV-03, UPOI)

Status: draft for approval (P0.4-S1). Language-neutral. "UPOI" is this project's design term, not an industry standard.

## Two identifiers per operation

| Identifier | Form | Purpose |
|---|---|---|
| `operationId` | UUIDv7 (internal) | Time-ordered, unique per tenant; used in storage keys |
| `publicRef` | `pv-` + 32 lowercase hex chars | Human-readable, provider-safe, shown to support and customers |

`publicRef` matches `^pv-[0-9a-f]{32}$` (128 bits of randomness). It is **not** a security token: it grants no access; tenant checks always apply (P0.4-S1 constraint, INV-14).

## Provider-facing references

- `providerRequestRef`: unique per (provider, operation, attempt); sent to the provider as its reference where the provider requires one. Must satisfy the provider's documented charset/length rules (P0.2 profiles); the adapter maps, never the core.
- `providerRef`: the provider's own transaction/transfer ID, stored as evidence.
- Bank/rail references are stored the same way.

## Hierarchy

```
operation (one logical money movement)
  └── attempt 1..n  (each provider call; Phase 1: exactly 1)
        └── providerRequestRef, providerRef, bank refs
  └── business events (webhooks, settlement lines) — each with unique event ID
```

## Rules

- Identity is created and committed **before** any provider call (INV-1).
- Any provider or bank reference resolves to exactly one operation within a tenant.
- References are never reused across tenants or operations.
- The public reference format was checked against P0.2 provider rules: `pv-` + lowercase hex is inside Paystack's documented charset (`-`, `.`, `=`, alphanumeric) and length limits; per-provider mapping remains the adapter's job.
- Vectors: `conformance/vectors/identity.json`.
