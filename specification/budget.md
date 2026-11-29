# Retry budget — full detail (PV-12)

Status: full detail for P2.1-S1. Language-neutral.

## Idea

A retry budget bounds the number of attempts (initial + retries) for a money movement, so a provider outage cannot cause unbounded retries or double charges.

## Rules

- Every operation has a budget: `max_attempts` (default 3, configurable per provider profile).
- The budget counts **attempts**, not retries; the first attempt consumes one.
- A retry is only possible with an Execution Permit (permit.md) and only when the evidence rules are met.
- Hard declines (confirmed rejection) never consume budget for retry; they close the operation.
- Soft failures (timeout, Unknown) consume budget only when a permit is issued.
- Budget exhaustion → operation moves to `UNRESOLVED` and a case is opened for a human.
- Budget state is recorded in the evidence log (append-only).

## Test vectors

- V-BG-1: first attempt consumes 1 of 3; two permits remain.
- V-BG-2: third attempt consumes the last; no further permit can be issued.
- V-BG-3: hard decline → operation closed, budget irrelevant.
- V-BG-4: budget exhaustion → UNRESOLVED + case opened.
- V-BG-5: concurrent permit issuance never exceeds max_attempts.
