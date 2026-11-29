# Provider decisions

Sprint P0.2-S2, 2026-11-28. Method: P0.2-S1. No sandbox access exists, so every decision below is based on documentation coverage only.

| Provider | Documentation coverage | Sandbox access | Decision | Reason |
|---|---|---|---|---|
| Paystack | Good: transaction, verify, webhook, transfer docs + OpenAPI spec reviewed | None | **More evidence needed** | Reference rules and webhook scheme documented; idempotency, concurrency, consistency delay, refund, rate limits and not-found conclusiveness all unverified. Adapter design may proceed against the contract; enabling retry/failover requires probes. |
| Flutterwave | Partial: webhook docs reviewed (v3+v4); transaction/reference/idempotency docs not yet reviewed | None | **More evidence needed** | Webhook signature schemes documented (with a docs trap recorded); everything about money movement is unverified. |
| Any other provider | — | — | **Deferred** | No candidate nominated; the framework accepts any provider that later supplies documentation evidence and, where possible, sandbox probes. |

## Notes
- A deferral does not block Phase 1: the core is proven against the fake provider (ADR-0002).
- "Approved for adapter design" was not granted to any provider: approval requires the probe checklist in provider-verification-method.md to be run, which needs sandbox access.
- Real adapter sprints remain optional follow-on work per provider.
