# Provider adapter contract (PV-20)

Status: draft for approval (P0.4-S2). Language-neutral. No provider types appear in the core; adapters implement this contract.

## Operations

| Operation | Moves money? | Notes |
|---|---|---|
| `create` / initiate | Yes | The only Phase 1 write |
| `authorise` | Yes (hold) | Phase 3 |
| `capture` | Yes | Phase 3 |
| `void` | Yes (release) | Phase 2, where supported |
| `refund` | Yes | Phase 2 |
| `query` | No (read) | Status by provider reference |
| `webhookVerify` | No | Signature check on raw bytes |

## Capability flags

Each adapter declares, per operation: `supported`, `idempotent` (provider-side dedupe documented), `queryable`, `finalityWindow` (when "not found" is conclusive, or null = never). Unsupported operations fail clearly **before any network call**.

## Cancellation and timeout meaning

- **Timeout** on a write = `Unknown`, never failure, never auto-retry.
- **Cancellation** of the caller's token after dispatch = `Unknown` (the provider may have received it).
- Cancellation **before** dispatch = `NotExecuted` (proven never sent).
- HTTP client retry and redirect policies are disabled for writes; the library makes exactly one attempt per permit.

## Error taxonomy

Provider errors map to the shared codes in `errors.csv`. Declines map to the decline taxonomy (hard/soft/unknown) — an unknown decline classification is treated as soft (retryable only with proof) and never as success.

## Profile gating

An adapter may be enabled only with a reviewed profile in `conformance/provider-profiles/<name>/`. Unverified facts keep unsafe values: no retry, no failover, "not found" never conclusive.
