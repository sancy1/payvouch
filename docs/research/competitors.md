# Competitor and prior-art review

Sprint P0.6-S1, searches dated 2026-11-28. Labels: vendor-stated / documented / code-inspected / tested. Nothing here was tested by us.

## Projects reviewed

| Project | Layer | Licence | What it does | Relation to PayVouch | Label |
|---|---|---|---|---|---|
| Hyperswitch (Juspay) | Orchestration platform | Apache 2.0 | Routing, retries, vaulting, observability across connectors; Rust | Adjacent: orchestration, not embedded safety; its retry logic is exactly what PV-12 restricts | documented (vendor docs, GitHub) |
| Hyperswitch Prism | Connector library | Apache 2.0 | Stateless unified connector API (protobuf spec), 60+ connectors, no retry/routing logic | Closest to PV-20 adapter contract; but stateless — no idempotency, outcome typing or evidence | documented |
| Kill Bill | Billing + payments platform | Apache 2.0 | Full platform: payment API with PENDING/UNKNOWN statuses, janitor re-asks plugins, plugins per gateway | Closest prior art for outcome resolution; but a whole platform, not an embedded library; no permit construct | documented |
| PayKit (paykit-php, paykit-sdk TS, paykit-sdk Python) | Adapter SDKs | MIT | Provider-agnostic gateway adapters with webhook verification | Name collision only; none match our scope (no idempotency/outcome safety) | documented |
| TigerBeetle | Ledger engine | Apache 2.0 | Fixed-schema double-entry store, u128 amounts, Jepsen-analyzed | Candidate for PV-13 later; not PostgreSQL-native; revisit at Phase 2 export decision (D14) | documented |
| Formance Ledger | Ledger engine | MIT (core) | Double-entry + Numscript DSL, PostgreSQL | Candidate for PV-13 later; Enterprise modules are proprietary | documented |
| Midaz | Ledger engine | Elastic License 2.0 | Multi-asset ledger | Not OSI open source; excluded | documented |
| Blnk | Ledger engine | Apache 2.0 | Ledgers, balances, identities | Candidate for PV-13 later | documented |

## Reuse decision (task 2)

- **PV-20 adapter contract:** no reuse. Prism is stateless and lacks outcome typing; PayVouch's contract adds capabilities, profile gating and typed outcomes. Decision: build our own contract; study Prism's protobuf spec as prior art.
- **Ledger (PV-13):** no reuse for Phase 2 core. Build the double-entry ledger on PostgreSQL per specification/ledger.md. Revisit TigerBeetle/Formance as an optional export target in Phase 2 (D14 connector reuse decision, owner).
- **Outcome resolution:** Kill Bill's janitor is prior art for re-asking providers; PayVouch's resolver adds evidence rules, permits and quarantine. No reuse (different language, platform coupling).

## Prior art for IN-01 to IN-08 (task 3)

Dated search 2026-11-28 ("proof of non-execution" payment retry idempotency permit distributed systems; idempotence literature; agent payment recovery).

| Innovation | Closest found | Gap | Label |
|---|---|---|---|
| IN-01 Execution Permit | Idempotency-key contracts; provider idempotency guarantees; reconciliation procedures | No "single-use permit bound to recorded evidence of non-execution" construct found | no direct prior art in dated search; **not proof of novelty** |
| IN-02 Provider behaviour profiles | Provider docs, sandbox testing | No machine-readable per-provider safety profile with evidence labels found | same caveat |
| IN-03 Portable receipts | Signed audit logs, transparency logs | No payment-operation receipt format with offline verification in all languages found | same caveat |
| IN-04..IN-08 | Not searched in depth this sprint | — | deferred to Phase 4/5 sprints |

Per the sprint constraint: an empty search is not proof of novelty. No "first" or "new" claim is made anywhere in this repository.
