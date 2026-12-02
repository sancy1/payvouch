# Decision: pre-dispatch rejection lifecycle event

- **Status:** accepted
- **Date:** 2026-12-01

## Context

Phase 3–6 features (risk, screening, policy, payee verification, transaction
authorisation, step-up, multi-party approval, mandates, budgets, fuse, FX,
stablecoin, on-chain, routing) must run *before* provider dispatch. A denial
must terminate the operation without dispatching. The execution lifecycle had
no legal transition out of `CREATED` except `dispatch → IN_FLIGHT`, so a
pre-dispatch denial had no terminal state.

## Decision

Add one row to `specification/lifecycle-execution.csv`:

```
CREATED,preflight_rejected,REJECTED,refused by a pre-dispatch check; nothing was sent
```

`REJECTED` is the correct terminal state: no attempt row is ever committed,
nothing was sent to a provider, and the outcome maps to `OutcomeKind.Rejected`
exactly like a provider-confirmed rejection. `NOT_EXECUTED` was rejected as the
target because it implies a dispatch was proven not to have happened; here no
dispatch was ever attempted.

## Consequences

- `PayVouchFacade.ChargeAsync` (C#) and `PayVouchFacade.charge` (Java) run the
  configured `ChargePipeline` after idempotency reservation (`Created`) and
  before `ExecutionEngine` dispatch. A `PreflightRejectedException` transitions
  the operation `CREATED → REJECTED` via `preflight_rejected` and returns a
  `ChargeResult` with `OutcomeKind.Rejected` and a `RejectionReason`.
- Idempotent replays (`ReservationKind.Replay`) return the stored outcome and
  never re-run checks.
- Both languages load the same CSV; the transition is available to both.
- No existing transition was modified or removed.
