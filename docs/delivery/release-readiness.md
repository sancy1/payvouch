# PayVouch release readiness assessment
Date: 2026-11-29 / Author: Cascade (AI assistant) / Reviewer: owner review pending

This document records the distinction between sprint completion, feature implementation
completion and production readiness. Sprint completion (85/85, 381 tests passing)
demonstrates implementation and test progress — it does not by itself demonstrate
production readiness.

## Milestones

### Milestone A — C# implementation complete (achieved)
- 85/85 planned sprints completed.
- 381 tests passing, 0 failing.
- C# feature implementations present.
- Evidence files available for every sprint.
- Deferred features explicitly identified.
- Placeholders clearly labelled.

### Milestone B — Integration-validated release (additional work required)
- Genuine Paystack sandbox adapter.
- Provider-specific behaviour verified (request/response, verification, webhook
  signatures, webhook correlation, timeout handling, unknown outcomes).
- Real webhook validation and correlation tested.
- Permissioned incident replay/export.
- Database concurrency and crash-recovery behaviour tested against PostgreSQL.
- Shared C# conformance suite passing.
- No unverified provider capability represented as verified.
- Clear labelling: sandbox-verified / live-verified / unverified.

### Milestone C — Production release approval (external assurance required)
- Independent security review and penetration testing.
- Critical and high-severity findings resolved or formally addressed.
- Production secrets and deployment configuration reviewed.
- Backup and recovery procedures tested.
- Operational monitoring and incident response established.
- Live provider onboarding and approval completed through the provider's
  legitimate process.
- Production release gate signed off.

## Assessment of the seven known omissions

| Omission | Recommendation | Required now? |
|---|---|---|
| Real provider adapters | Implement and verify Paystack | Yes, before real-provider use |
| Post-quantum cryptography | Replace HMAC placeholder only if PQ is claimed | No, unless releasing that feature |
| Custody signing | Defer real custodian/MPC integration | No |
| Terminal SDKs | Defer certified SDK integrations | No |
| Independent security review | Complete before production release | Yes, before production |
| Permissioned export | Implement before exposing incident replay/export | Yes, before exposing it |
| Multi-language conformance | Defer additional languages | No, while C# is the only released language |

Rationale:
- Real provider integration is required for Milestone B — the library cannot be used
  with real payment providers without a verified adapter.
- PQ, custody and terminal integrations belong to product extensions that are not
  being released; their interfaces, fakes and tests are retained and the real
  integrations deferred until scheduled.
- Independent security review is a mandatory production gate (D13 stays Open).
- Permissioned export is required before incident replay/export is exposed to users;
  if it remains internal-only, restricted access must be enforced until the complete
  permission model exists.
- Additional languages must not be implemented merely to close the conformance item;
  each future language must pass the same conformance suite before release.

## Revised completion status

### Completed and tested (C#)
- All 85 planned sprints; all core safety features (idempotency, outcomes, permits,
  ledger, fuse, budgets, mandates, saga, evidence receipts, cases/export, recovery,
  billing, risk, screening, conformance, gates).
- 381 automated tests passing.

### Completed but fake-only integrations
- Paystack provider adapter (fake/sandbox-shaped; no verified live behaviour).
- Webhook verification and correlation (fake provider only).
- Custody signing (`ICustodyProvider` + fake provider).
- Storage (PostgreSQL driver present; concurrency/crash drills not yet run against
  a live database in the sprint evidence).

### Placeholder implementations
- Post-quantum hybrid signature: HMAC-based placeholder, NOT ML-DSA/ML-KEM.
  Must not be described as post-quantum secure.

### Deferred product extensions
- Real custody/MPC provider integration.
- Certified terminal SDK adapters.
- Additional languages (Java, Python, Go, TypeScript) — skeletons only.
- Stablecoin live feeds (policy engine exists; feeds are inputs).

### Integration validation still outstanding (Milestone B)
- Paystack sandbox verification of real request/response behaviour.
- Real webhook signature verification and correlation.
- Timeout/unknown-outcome behaviour against the real provider.
- PostgreSQL concurrency and crash-recovery drills.
- Permissioned incident replay/export with audit trail.
- Provider capability labelling (sandbox-verified / live-verified / unverified).

### Independent assurance still outstanding (Milestone C)
- Independent security review and penetration test (D13 — needs budget and booking).
- Findings remediation.
- Production secrets/deployment review.
- Backup/recovery drill on the reference deployment.
- Monitoring and incident response.
- Live provider onboarding/approval.
- Release gate sign-off.

### Mandatory production-release blockers
1. Verified real provider adapter (Paystack sandbox first).
2. Permissioned export before exposing replay/export.
3. Independent security review with no open critical/high findings.
4. Provider capability honesty: nothing unverified labelled verified.
5. PQ placeholder must not be claimed as implemented if released.

## What the organization must provide

The following cannot be produced by the coding assistant and are required before
the corresponding milestone:

| Item | Needed for | Owner |
|---|---|---|
| Paystack sandbox/test credentials and account | Milestone B | Founder |
| Budget for independent security review + penetration test | Milestone C (D13) | Founder |
| ~10 user interviews (guide ready) | Roadmap validation (R11) | Founder |
| Licence decision (D11, Apache-2.0 proposed) | Release | Founder |
| Name/trademark clearance (D12) | Release | Founder |
| Custody/MPC provider selection (when scheduled) | Deferred extension | Founder |
| PQ cryptographic library selection (when scheduled) | Deferred extension | Founder |
| Certified terminal SDK partnership (when scheduled) | Deferred extension | Founder |
| Live provider onboarding approval | Milestone C | Founder + provider |

## Rules going forward
- Do not mark a placeholder or fake integration as a completed real-world capability.
- Do not reopen deferred features merely to claim 100% implementation.
- Do not claim production readiness from sprint/test counts alone.
- Every additional language must pass the same conformance suite before release.
