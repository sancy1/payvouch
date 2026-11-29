# Actors and responsibilities

Sprint P0.1-S1. Status: draft for owner approval.

| Actor | Who | Responsibility |
|---|---|---|
| Application | The merchant's or fintech's own code | Creates intents, calls PayVouch, fulfils or refuses orders, owns business decisions. Never touches provider secrets directly. |
| Payer | The person or business paying | Sees amount, currency and payee before approving; completes any customer action (redirect, OTP, bank app). |
| Payee | The person or business being paid | Verified where a payee-check adapter exists; changes to payee details may require approval and cooling periods (Phase 3+). |
| Tenant | The isolated customer of the application | Every record, key and query is scoped to a tenant. Cross-tenant access is impossible by construction (Phase 3 enforces and tests it). |
| Operator | Application staff with PayVouch access | Works the unresolved queue, cases and breaks. Cannot rewrite history; corrections are new entries. |
| Approver | Authorised person(s) | Approves transaction-bound authorisations and multi-party approvals (Phase 3). An approval is bound to the exact intent digest and expires. |
| Agent / device | Software agent, IoT device, delegated credential | Acts only inside a signed, limited, revocable mandate (Phase 5). Agent text is untrusted input; the policy engine decides. |
| Provider | Payment gateway, processor, bank or wallet | Executes the money movement. Its real behaviour is captured in a reviewed profile; unverified means unsafe. |
| Bank / rail | Scheme, instant rail, card network | Moves money between institutions. PayVouch consumes its evidence (webhooks, settlement files); it does not connect to schemes directly. |
| PayVouch library | This software | Identity, idempotency, outcomes, lifecycle, ledger, evidence, safety policy. It never holds funds and never guesses about money. |
| Auditor / reviewer | Security reviewer, second person, regulator's examiner | Reviews money and crypto code, gates, evidence records and receipts. A self-review alone never proves safety. |
| Regulator / scheme | External authority | Sets rules PayVouch helps the application follow (e.g. reimbursement deadlines, verification of payee). Filing decisions stay with the institution. |
