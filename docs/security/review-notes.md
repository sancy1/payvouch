# Review notes — threat model

Sprint P0.3-S1.

## Review status
- Author: Cascade (AI assistant), 2026-11-28.
- Independent reviewer: **none yet**. The sprint's done-when allows this only if recorded as an open risk that blocks any production claim — recorded as **R5** (no independent reviewer funded) and **D13** (review required before 1.0 and any production claim).
- Likelihood ratings: deliberately left blank in `threat-register.csv`; the sprint forbids inventing them before review.

## What a reviewer should check
1. Every threat row has a control (feature ID) or a named accepted-risk owner — no orphan threats.
2. The trust-boundary description matches the deployment modes in scope.md (in-process now; boundary service Phase 5).
3. STRIDE coverage per flow is complete; nothing financial is missing.
4. Invariants INV-1 to INV-24 each map to a future test or scenario; flag any that cannot be tested.
5. Abuse cases cover: lost response, replay, forged webhook, refund race, stale worker, cross-tenant, stolen key, malicious host.

## Open questions for the reviewer
- Is the unresolved-queue operator role sufficiently constrained (read + resolve, never rewrite)?
- Are there threats specific to the boundary-service mode that must be designed in P5.1 rather than now?
- Does the evidence-log checkpoint anchoring need a defined external anchor in Phase 2, or is database-external file anchoring acceptable for preview releases?
