# Non-goals

Sprint P0.1-S1. Status: draft for owner approval.

PayVouch will never do the following. Each line is a boundary, not a backlog item.

## Money and providers
- Not a payment gateway, payment service provider, or processor. It does not hold funds, does not settle, and is not licensed to move money itself.
- No provider account, contract or key management for the application owner; the application supplies credentials through its own secret manager.
- No card number, CVV or PIN is accepted, stored or logged. Card data is collected by certified provider hosted fields; PayVouch holds only opaque references.
- No home-made cryptography, no home-made MPC, no custom card-reading kernel, no direct SWIFT or ATM connectivity.
- No tax rules, tax rates or tax law. The application supplies rates; PayVouch records what it is told.
- No currency conversion rates. PayVouch locks, expires and records quotes supplied by the application's rate provider.
- No hedging of financial writes, ever. Parallel duplicate charges are not a feature.
- No universal exactly-once claim. Across independent providers, at-most-once is a target proven per provider profile, not a promise.

## Compliance and claims
- No automatic PCI DSS, regulatory or legal compliance. PayVouch provides controls and evidence; assessment covers the whole environment.
- No "secure", "compliant", "production-ready" or "exactly-once" label without evidence, and never on a self-review alone.
- No AI model alone approves or blocks a high-value payment. Models contribute signals only.
- No compliance certification claim; jurisdiction profiles are examples for counsel, not guarantees.

## Scope exclusions (from the proposal, Section 7)
- Smart-contract authoring and security engineering.
- Cross-chain verification, atomic exchange, PvP/DvP.
- Federated-learning or differential-privacy fraud networks.
- Zero-knowledge compliance or solvency proofs.
- Offline payment authorisation (belongs to schemes, issuers, certified devices).
- CBDC and tokenised-deposit adapters until a real API and customer exist.
- Own card vault, 3-D Secure server, or scheme connectivity.

## What is deliberately deferred, not excluded
- Real provider adapters: optional, per provider, after profile verification (ADR-0002).
- Boundary-service deployment mode: designed in Phase 5 (D8).
- Ledger-engine integration (export adapter): Phase 2+ for teams that run a dedicated engine.
