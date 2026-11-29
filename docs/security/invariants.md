# Security invariants

Sprint P0.3-S1. Each invariant becomes a test (unit, integration or conformance scenario). "Must" = enforced by code or database; "Must not" = forbidden behaviour.

## Identity and idempotency
- INV-1: One logical money movement has exactly one operation identity, created and stored **before** any provider call.
- INV-2: The same (tenant, idempotency key) never produces two operations, under any concurrency.
- INV-3: Same key + different content is rejected (422); concurrent repeat is a conflict (409); missing key is 400.
- INV-4: Business-operation uniqueness outlives cached responses.

## Outcomes
- INV-5: A timeout, lost connection or unclear answer is **Unknown**, never failure.
- INV-6: No code path reaches a provider for a second attempt without consuming a valid, single-use Execution Permit (Phase 2; Phase 1 makes no second attempt at all).
- INV-7: Resolution reads evidence; it never writes money. Conflicting evidence quarantines; it never overwrites.
- INV-8: "Not found" grants a permit only when the provider's reviewed profile says when it is conclusive.

## Lifecycle and money
- INV-9: Only transitions listed in `specification/lifecycle-execution.csv` succeed; every other pair is rejected.
- INV-10: Unmapped provider status quarantines the operation; it never counts as success.
- INV-11: Journal entries balance to zero per currency; unbalanced or duplicate posting is impossible through the runtime role.
- INV-12: Refunds (pending + succeeded) never exceed captured, under concurrency.
- INV-13: Corrections are new entries; history is never rewritten.

## Tenancy and authorisation
- INV-14: Tenant ID is part of every key and every query; cross-tenant access is impossible by construction.
- INV-15: An approval is valid only for the exact intent digest it was issued for, and only until expiry.
- INV-16: Deny by default; object-level checks on every access.

## Data and secrets
- INV-17: No public API accepts a card number, CVV or PIN; none appears in logs, traces, errors or receipts.
- INV-18: Secrets come from the secret provider interface; live keys in development mode are refused at startup.
- INV-19: Webhook signatures verify on raw bytes with constant-time comparison before parsing; replays and duplicates cause no second effect.
- INV-20: State changes from webhooks happen only after server-side confirmation with the provider, matching amount and currency.

## Evidence
- INV-21: Editing, deleting or reordering any evidence entry is detected; whole-chain replacement is detected against an external checkpoint.
- INV-22: Telemetry failure never fails a payment; no personal data in span attributes.

## Process
- INV-23: Money, state and crypto code requires second-person review before merge.
- INV-24: No release passes unless every released language passes every mandatory conformance scenario for its phase.
