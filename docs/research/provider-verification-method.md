# Provider verification method

Sprint P0.2-S1. Status: method defined; applied to Paystack and Flutterwave on 2026-11-28 from official documentation only (no accounts, no probes — the team has no provider access yet).

## Purpose

Safety logic (retry, failover, permit, resolution) rests on facts about how a provider really behaves. This method decides what may be believed, and what must stay "unverified" (treated as unsafe).

## Evidence labels

Every fact in a provider profile carries exactly one label:

| Label | Meaning | May enable retry/failover? |
|---|---|---|
| documented+probed | Official docs AND observed in test/sandbox | Only the probed behaviour |
| documented | Official documentation only, not yet observed | No — documentation can be wrong or stale |
| probed only | Observed in sandbox, not in docs | No — needs documentation review |
| unverified | Nothing reliable known | **Never** |

Rules:
- Test mode does not prove live behaviour; live claims need live evidence.
- Absence of a feature in official docs is "documented absence" only if the docs are complete (e.g. an OpenAPI spec); otherwise it is unverified.
- A tutorial, blog, marketing page or third-party summary is never evidence. Official documentation and first-party sandbox probes only.
- Every fact records its evidence link(s) and access date.

## Probe checklist (run only with existing sandbox access)

For each provider, in test/sandbox mode, record request and response (redacted):

1. **Repeated same reference** — initialise twice with the same reference; record whether the second is rejected, deduplicated, or creates a second charge.
2. **Concurrent same reference** — N parallel initiations with one reference; count resulting transactions.
3. **Status query for unknown reference** — verify/query a reference that was never created; record the exact error.
4. **Query immediately after initiation** — how long until the transaction is visible to queries (consistency delay).
5. **Abandoned checkout then later completion** — start, abandon, complete later; record final state and timing.
6. **Webhook signature** — capture a real delivery; verify signature over the exact raw bytes; record header name and algorithm.
7. **Duplicate delivery** — replay a captured webhook; record whether the provider cares (it shouldn't — dedupe is our job) and whether redelivery schedule matches docs.
8. **Refund** — initiate a refund; record reference rules, idempotency behaviour, and whether refund state is queryable.
9. **Not-found conclusiveness** — determine whether any point exists after which "not found" proves the request never executed. Default answer until proven: **never conclusive**.

## Per-provider record

For each candidate provider, fill `conformance/provider-profiles/<name>/profile.yaml` per `profile.schema.json`:
- `safe_for_retry` / `safe_for_failover` stay `false` unless evidence proves otherwise.
- `reviewed_by`, `reviewed_on`, `review_by` are set only after human review.
- Profiles contain no secrets, keys or customer data.

## Current candidates

| Provider | Documentation reviewed | Probed | Profile |
|---|---|---|---|
| Paystack | 2026-11-28 (see findings) | No — no account | conformance/provider-profiles/paystack/ |
| Flutterwave | 2026-11-28 (see findings) | No — no account | conformance/provider-profiles/flutterwave/ |
