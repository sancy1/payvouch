# Scope

Sprint P0.1-S1. Status: draft for owner approval.

## What PayVouch is

PayVouch is an embedded payment-safety library. It runs inside an application (in-process first; an optional boundary service later) and sits between that application and its payment providers, banks and wallets. It takes over the code where money is most often lost: duplicate requests, timeouts, forged notifications, wrong balances, unsafe retries and unclear approvals.

The one-sentence promise: **one money movement keeps one identity, is never repeated without proof that it is safe, and leaves evidence that can be checked.**

PayVouch is provider-neutral. No provider is required. Every real provider is an optional adapter gated by its own reviewed behaviour profile (ADR-0002). The library is proven against a scripted fake provider; real adapters are verified per provider, by whoever contributes them, before they may be enabled.

## What PayVouch is responsible for

- One stable identity per logical money movement, created before any provider call.
- Durable idempotency: repeating a request never starts the same operation twice.
- Typed outcomes: Succeeded, Rejected, Unknown. A timeout or lost response is Unknown, never failure.
- Resolution of Unknown outcomes by evidence (status queries, webhooks, settlement files), never by guessing.
- A lifecycle state machine with four independent dimensions: execution, amounts, settlement, dispute.
- In Phase 2: a double-entry append-only ledger, balances and holds, refunds bounded by captures, reconciliation, the Execution Permit for proven-safe retries.
- In Phase 3: tenant isolation, authorisation, multi-party approval, provider routing with failover only on proof.
- In Phase 4: risk decisions, payee verification, screening adapters, policy-as-code, cases and evidence export.
- Evidence: tamper-evident log, portable receipts, observability in payment language.

## What stays with others

| Responsibility | Owner |
|---|---|
| Holding funds, settlement, licensing as a payment service | Provider / bank / regulated institution |
| Card data capture (PAN, CVV, PIN) | Certified provider hosted fields/pages; PayVouch never accepts it |
| 3-D Secure / strong customer authentication execution | Issuer and certified provider; PayVouch orchestrates |
| Tax rules, tax rates, tax law | The application |
| FX rates for settlement | The application's rate provider; PayVouch locks and records quotes |
| Compliance decisions and filings | The institution; PayVouch supplies controls and evidence |
| Provider account, keys, contracts | The application owner |
| Choosing which provider to use | Application policy; PayVouch enforces safety of the choice |

## Honest position

The library does not yet exist beyond a skeleton. Nothing here is bank-approved, certified, compliant or production-proven. PayVouch holds no customer funds and is not a licensed payment service. No text in this repository claims provider-side exactly-once execution or automatic compliance.
