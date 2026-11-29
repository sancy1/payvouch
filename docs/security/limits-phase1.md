# PayVouch Phase 1 limits statement

PayVouch Phase 1 (Release 1 preview) is a **pre-1.0, single-tenant preview**. It is **not** production-ready, **not** independently reviewed, and makes **no compliance claim**.

## What Phase 1 does
- Durable idempotency with atomic reservation (C-001, C-002).
- Execute once with typed outcomes; timeout/lost/unclear is Unknown, never failure.
- Outcome resolver with evidence, quarantine and audited manual resolution (C-003, C-004, C-005).
- Crash recovery: stale in-flight swept to Unknown; stale worker cannot write.
- Webhook inbox: signature over raw bytes, dedup, store-before-process, confirm-before-state-change (C-007, C-008, C-009).
- Reference provider adapter over HTTP (fake provider only) with redirect next action.
- Minimal outbox with polling dispatcher; handler crash does not lose the outcome (C-010).
- C# facade + ASP.NET Core integration + sample shop.

## What Phase 1 does NOT do
- No refunds, transfers, capture or chargebacks (Phase 2+).
- No real provider adapter is enabled; each needs a reviewed profile first.
- No multi-tenant isolation beyond tenant_id in every key/query.
- No tamper-evident hash-linked evidence log (Phase 2).
- No Execution Permit; no second attempt is possible in Phase 1.
- No broker; outbox is polling-based.
- No independent security review; this is a self-audit.

## Accepted risks
- F-001: preview packages are not strong-name signed.
- F-002: no independent security review.
- F-003: no real provider adapter has been reviewed or tested.

## Before production
- Independent security review.
- Real provider profiles reviewed and verified.
- Phase 2 Execution Permit, ledger, evidence log.
- Signed releases and reproducible builds.
