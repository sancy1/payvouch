# Threat model

Sprint P0.3-S1. Status: draft, **not yet independently reviewed**. Per the sprint rule, no likelihood ratings are invented; the register leaves them blank for review. Missing independent review is recorded as open risk R5 and blocks any production claim (D13).

## Assets

| Asset | Why it matters |
|---|---|
| Money correctness | Duplicate charges, over-refunds, lost funds are the product's reason to exist |
| Operation identity & idempotency keys | Their compromise or confusion creates duplicate money movements |
| Provider credentials / secrets | Theft enables direct fraud at the provider |
| Ledger and evidence records | Must be append-only and tamper-evident; rewriting them hides loss |
| Tenant isolation | Cross-tenant access exposes one merchant's payments to another |
| Authorisation approvals | Bound to intent digest; theft or replay approves the wrong payment |
| Webhook authenticity | Forged "success" releases goods without payment |
| Personal data (minimal) | Payee names, references; kept out of logs and receipts where possible |

## Actors and trust boundaries

```
                    UNTRUSTED                          TRUSTED (application zone)
  payer/customer ──► browser/return URL ──► [integration layer] ──► [core] ──► [storage]
  attacker ────────► public endpoints ────►      │                    │
  provider ────────► webhooks (signed) ──► [webhook inbox]           │
  provider ◄──────── HTTPS + API ───────── [provider adapter] ◄──────┘
```

**In-process mode:** the library runs inside the application. Trust boundary = the application process. A compromised host can abuse whatever that host is allowed to do (accepted risk R4); least privilege and the boundary-service mode (Phase 5) reduce it.

**Boundary-service mode (Phase 5):** the engine runs as a small isolated service; the main application holds no payment secrets. Adds a network hop and its own authentication boundary — designed in P5.1, not now.

## STRIDE per flow

| Flow | S | T | R | I | D | E |
|---|---|---|---|---|---|---|
| Financial write | forged intent | altered amount/payee in transit or at rest | replayed request | amount/PII in logs | provider outage, queue flood | confused deputy via stolen key |
| Webhook | forged delivery | altered body | replayed delivery | event data leakage | flood of deliveries | — |
| Resolution | — | altered evidence | — | provider refs exposed | resolver backlog growth | operator error resolving |
| Permit (P2) | forged evidence | altered binding | permit reuse | — | — | permit issued without proof |
| Ledger posting | — | altered entry | duplicate posting | financial data exposure | posting bottleneck | posting without approval |
| Evidence log | — | rewritten history | — | receipt contents | log growth | checkpoint compromise |

Full per-threat detail with controls: `threat-register.csv` (same folder). Every row names a controlling feature ID (PV-*/IN-*) or an accepted-risk owner.
