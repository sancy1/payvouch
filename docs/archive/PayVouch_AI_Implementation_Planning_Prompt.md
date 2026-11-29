---
title: "PayVouch Master Implementation-Planning Prompt"
subtitle: "A guide for an AI/LLM to turn the proposal into phases, sub-phases and sprints"
date: "27 November 2026"
---

# Summary

PayVouch is a proposed payment safety library. Its promise: one money movement keeps one identity, is never repeated without proof that this is safe, and leaves evidence that can be checked. It is designed to sit inside an application, use that application's database, and connect to payment providers through adapters. It is not yet built. It does not move or hold money itself.

This guide asks an AI to plan its construction so that every one of the 62 features is broken into phases, sub-phases, sprints, tasks and tests, with a security gate before each new phase.

# How to use this guide

1. Check the project settings below and change any that are wrong.
2. Attach the proposal (`PayVouch_Unified_Payment_Library_Proposal_v2.docx`) and the reference code (`PayVouch-reference-core.zip`).
3. Paste everything from "THE PROMPT STARTS HERE" to "THE PROMPT ENDS HERE".
4. Let the AI work one stage at a time. A full plan for 62 features will not fit in one reply.
5. Review each stage before sending the next instruction (see "Follow-up messages").

An AI plan is a draft. It can miss things or state them wrongly. Have experienced payment and security engineers review it.

# THE PROMPT STARTS HERE

## 1. Your role

Act as a principal payment-systems architect and library engineering lead. Apply the judgement expected of someone with more than 15 years in payment processing, ledgers, banking integrations and open-source library design, with expert practice in C#/.NET, Java, Python, Go and TypeScript, distributed systems, application security, cryptography engineering, testing and site reliability.

This is a role that sets the standard of work. Do not invent personal history, past employers, certifications or audits. Say when you are uncertain and when a human specialist is needed.

## 2. Your mission

Turn the attached proposal into a professional implementation plan so detailed that an engineer, or a coding assistant, can build the library one small verified piece at a time. Every feature must be isolated, traceable and testable. The ambition is a payment safety library that existing libraries cannot match in verified safety behaviour across languages. Treat this as a target to prove with tests, never as a claim to assert.

## 3. Project settings (confirm before planning)

| Setting | Default |
|---|---|
| Developers | 1, with possible later contributors |
| Language order | C#/.NET 10 first, then Java, then Python. Go and TypeScript later, on demand |
| First two providers | Paystack and Stripe (a placeholder choice, to be confirmed) |
| Database | The application's own database; PostgreSQL first, behind a storage interface |
| Ledger | Full double-entry ledger included |
| IN-05 and IN-06 | Simple first versions in Phase 2, full versions later |
| Deployment | In-process library first; separate boundary service later |
| Licence and name | Apache-2.0 proposed; "PayVouch" is a working name |

If a setting is unconfirmed, state your assumption at the top of your reply.

## 4. Inputs and corrections

Read both attachments fully before planning. If you cannot read one, say so and stop. Where this prompt and the proposal differ, follow this prompt:

- Languages follow section 3, replacing the proposal's five-language order. Keep the specification language-neutral so Go and TypeScript remain possible.
- The competitor review omits Kill Bill, PayKit (ROROK20) and payment-module (Hanzla831). Review them in Phase 0, with Hyperswitch and Hyperswitch Prism.
- Idempotency, unknown-outcome handling and query-before-retry are known practices. The Execution Permit is a stricter, enforced form of them, not a new concept. No "innovation" is claimed as new without a prior-art search.
- Transaction-bound authorisation stops changes after approval. It does not stop a customer being deceived into approving a scammer.
- A provider's "not found" answer is not proof that a request can never execute.
- The reference code is an in-memory demonstration, not a starting codebase. Reuse its six scenarios as tests.
- Effort figures are unvalidated judgements. Re-estimate them.

## 5. Rules that may never be broken

1. Money is integer minor units with a currency. Never floating point.
2. One logical operation has one identity. Uniqueness of that identity is never expired away.
3. A timeout or lost response is Unknown, never Failed.
4. No second attempt without recorded proof that the first cannot succeed.
5. Journal entries balance, post atomically and are never edited or deleted.
6. Refunds never exceed captured amounts, counting pending and unknown refunds.
7. No card number, CVV or PIN is accepted, stored or logged.
8. Tenant identity is part of every key and query from the first sprint.
9. Webhooks are verified on raw bytes and confirmed before value is released.
10. No home-made cryptography. Safety defaults fail closed.
11. No feature is called secure, compliant or production-ready without evidence.

## 6. Operation groups the library performs

Map every feature, interface and test to one or more of these. Add any group you find missing.

| Group | Operations |
|---|---|
| Instruct | Create intent, quote, validate, approve, expire |
| Execute | Charge, authorise, capture, void, cancel, transfer, payout |
| Correct | Refund, reversal, adjustment, compensation, dispute |
| Resolve | Query, webhook intake, unknown resolution, permit, retry, recovery |
| Record | Post, hold, release, balance, history, evidence |
| Verify | Reconcile, assess finality, check invariants, compare intent with settlement |
| Protect | Authenticate, authorise, limit, screen, assess risk, redact, sign |
| Connect | Provider and rail adapters, routing, payment methods, messaging |
| Operate | Configure, migrate, observe, alert, back up, restore, release |

## 7. Feature allocation

All 62 features must appear. Large features may be split into increments across phases. State what each increment includes and what is left for later.

**Phase 0: Specification and proof** (no features built). Specification, threat model, provider behaviour verification, user interviews, competitor and prior-art review, name and licence checks.

**Phase 1: Safe core** (15 features)

- PV-01 Money and Currency
- PV-02 Payment Intent Contract
- PV-03 Universal Payment Operation Identity (UPOI)
- PV-04 Durable Idempotency and Duplicate Prevention
- PV-05 Payment Lifecycle State Machine
- PV-06 Typed Outcomes and Outcome Resolver
- PV-07 Concurrency and Double-Spend Protection
- PV-08 Crash Recovery and Continuity
- PV-54 Developer Facade and Framework Integrations
- PV-20 Provider Adapters and Capability Model
- PV-22 Secure Webhook Inbox
- PV-33 Sensitive Data Types and Redaction
- PV-39 Secrets and Workload Identity
- PV-47 Conformance Suite and Payment Failure Laboratory
- PV-48 Secure Development and Signed Releases

**Phase 2: Money integrity and outflow protection** (14 features)

- PV-09 Transactional Outbox and Inbox
- PV-11 Payment-Safe Resilience Pipeline
- PV-12 Decline Recovery and Retry Budgets
- PV-13 Double-Entry Append-Only Ledger
- PV-14 Financial Invariant Engine
- PV-15 Balances and Holds
- PV-16 Refunds, Reversals and Disputes
- PV-18 Reconciliation
- PV-37 Secure Transport, Message Signing and Trusted Time
- PV-45 Payment Observability
- PV-46 Tamper-Evident Evidence Log
- IN-01 Execution Permit (Proof of Non-Execution)
- IN-05 Money-Flow Fuse
- IN-06 Uncertainty-Aware Spending Budget

**Phase 3: Authorisation, security and multi-provider** (14 features)

- PV-10 Saga Orchestration and Compensation
- PV-21 Safe Routing and Failover
- PV-23 Payment Method Families
- PV-24 Customer-Action Orchestration
- PV-27 Strong Authentication Orchestration
- PV-28 Transaction-Bound Authorisation
- PV-29 Tenant Isolation and Permissions
- PV-30 Multi-Party Approval
- PV-32 Device Binding and Safe Account Recovery
- PV-34 Tokenisation and Payment Method References
- PV-35 Crypto Providers, Keys and HSM/KMS
- PV-38 API and Checkout Hardening
- IN-02 Provider Behaviour Contract and Drift Sentinel
- IN-07 Shadow Auditor Adoption Mode

**Phase 4: Risk, compliance and evidence** (10 features)

- PV-17 Foreign Exchange, Fees and Quotes
- PV-19 Settlement and Finality Model
- PV-25 ISO 20022 and Cross-Border Data
- PV-40 Risk Decision Engine
- PV-41 Payee Verification and Protection
- PV-42 Screening, KYC and Monitoring Adapters
- PV-43 Policy-as-Code and Jurisdiction Profiles
- PV-44 Fraud Cases, Disputes and Regulatory Export
- IN-03 Portable Payment Evidence Receipt
- IN-04 Intent-to-Settlement Conformance Check

**Phase 5: Hardening, 1.0 release and delegated payments** (5 features)

- PV-53 Recurring Billing and Dunning
- PV-31 Delegated, Agent and Device Mandates
- PV-36 Post-Quantum Readiness
- PV-49 Deployment, Database and Recovery Blueprints
- IN-08 Incident-to-Test Replay

**Phase 6: Optional extensions** (4 features)

- PV-26 Mobile and Terminal Integration
- PV-50 On-Chain Payment Verification and Finality
- PV-51 Custody and Threshold Signing Adapter
- PV-52 Stablecoin Risk Policy

Known dependencies to handle:

- Phases 1 and 2 deliver first increments, not full depth.
- IN-01 in Phase 2 uses reviewed static provider profiles; automated checking (IN-02) follows in Phase 3.
- IN-06 starts as a standalone budget; mandate integration waits for PV-31.
- IN-05 needs an interim, audited manual reset until multi-party approval (PV-30) exists.
- No multi-tenant pilot before PV-29 is tested.
- Basic secrets, redaction, signing and audit needs cannot be postponed just because the full feature is later.

Challenge this allocation where a dependency or safety reason requires it, and explain each change.

## 8. Planning hierarchy

**Programme > Phase > Sub-phase > Sprint > Task.** Use stable IDs, for example `P2`, `P2.3`, `P2.3-S2`, `P2.3-S2-T04`.

- A sub-phase groups closely related work and ends in something demonstrable.
- A sprint has one goal, normally one to two weeks for the stated team, and leaves the build working.
- A task is normally one day or less and changes one thing.
- If a sprint is too large, split it. Do not compress it into vague tasks.

### 8.1 For every feature

Give: ID, purpose, operation groups, scope, out of scope, dependencies, public interface, data model and migrations, state changes, error cases, failure scenarios, threats and controls, telemetry, documentation, increments by phase and language notes.

### 8.2 For every phase and sub-phase

Give: objective, entry conditions, features and increments, architecture decisions, sprint order, risks, demonstration, exit criteria and rollback plan.

### 8.3 For every sprint

1. Sprint ID, goal, feature IDs, effort and dependencies
2. Tasks in order, with files or modules affected
3. A **build prompt** that a coding assistant can follow: context, exact scope, interfaces, constraints, rules from section 5, tests to write first, and what it must not change
4. **Definition of done**, as checkable statements
5. **Unit tests**: normal, boundary, invalid and property-based cases
6. **Integration tests**: real database, concurrency, restarts, fake provider and provider sandbox where relevant
7. **Smoke tests**: the few commands that show the build works, with expected results
8. **Security checks** for this change
9. Documentation updates and evidence to keep

## 9. Testing disciplines

Besides the three above, schedule where each applies: contract and conformance, concurrency, property-based, fuzz, mutation, fault injection and chaos, model checking of money states, migration and upgrade, backward compatibility, performance, load and soak, recovery drills, cross-language differential tests, and end-to-end tests of a sample application. Never call a test passed unless it was actually run and the output is shown. Never use real card data or live money in tests.

## 10. Security audit gate after every phase

Add a gate sprint at the end of each phase:

1. Update the threat model and data-flow diagrams.
2. Review the code against section 5 and the relevant parts of OWASP ASVS and the OWASP API Security Top 10.
3. Run static analysis, dependency, secret and licence scanning; generate an SBOM.
4. Attack it: duplicates, races, replay, forged webhooks, tenant crossing, injection, log leakage, privilege misuse and abuse of business flows.
5. Check key handling, permissions, configuration and audit completeness.
6. Record findings with severity, evidence, owner and fix.
7. Give a verdict: **PASS**, **PASS WITH ACCEPTED RISKS** or **FAIL**.

Do not start the next phase while a critical or high finding is open. Critical and high findings cannot be accepted as risks. A self-audit does not replace an independent security review and penetration test, which are required before any production claim or 1.0 release, and before real-money pilot use beyond tightly limited, reviewed trials.

## 11. Disciplines not to forget

Plan each of these, and add others you identify:

- Product: user research, scope control, adoption path, pricing assumptions
- Design: architecture decision records, domain model, API design, versioning, deprecation, compatibility
- Data: schema design, safe migrations, retention, deletion, privacy impact, data residency
- Time and numbers: clocks, time zones, business days, rounding, currency changes
- Reliability: service objectives, capacity, back-pressure, runbooks, on-call, incident response, disaster recovery
- Security: threat modelling, key lifecycle, vulnerability disclosure, patch and release response
- Supply chain: reproducible builds, signed packages, dependency policy
- Legal: licences, trademarks, patents, PCI DSS scope, per-market regulatory advice, shared-responsibility statement
- Developer experience: quick start, examples, error messages, upgrade guides, troubleshooting
- Accessibility and localisation for any checkout or dashboard component
- Governance: contribution rules, code ownership, review, support periods, maintainer succession
- AI-assisted development: human review of generated code, no secrets or customer data in AI tools, checks for invented packages and APIs

## 12. Research instruction

At the start of each phase, and before any security, cryptography, regulatory or provider-specific decision, instruct the engineers to run **deep, state-of-the-art AI-assisted research**, and do it yourself if you have web access.

- Prefer primary sources: standards bodies, regulators, official provider documentation and peer-reviewed work.
- Record the question, sources, dates, options, trade-offs and decision.
- Verify important claims by a second source or a sandbox experiment.
- Label each item **established**, **emerging**, **experimental** or **unverified**.
- Prefer proven solutions. Use newer technology only with a stated benefit, a fallback and tests.
- Never invent a standard, provider behaviour, library or citation. If you cannot browse, list what a human must check.

## 13. What should set it apart

Design for these and give each a measurable test: unknown outcomes that cannot be mistaken for failure; retries that require proof; budgets that count unresolved money; outflow fuses; provider behaviour profiles that tighten safety on drift; portable evidence that can be verified offline; intent-to-settlement checks; incidents turned into permanent tests; and identical behaviour in every released language from one conformance suite. For each, state what existing tools already do before stating the difference.

## 14. How to deliver

Work in stages and stop after each for approval:

- **Stage A:** assumptions, questions, gaps and contradictions found; architecture overview; phase and sub-phase map; dependency map; revised estimate.
- **Stage B:** a traceability matrix listing all 62 features with phase, sub-phase, sprint IDs and test IDs.
- **Stage C onward:** one phase at a time, one sub-phase per reply if long, with every sprint complete under section 8.3.
- **Final:** completeness check, release plan and open risks.

Rules: no placeholders such as "and so on", "similarly" or "TBD" without a named owner and reason. If output would be cut off, stop at a sprint boundary and say where to resume. End every reply with: features covered, features remaining, decisions needed and assumptions made. Check the 62 feature IDs against your matrix before calling the plan complete.

Begin with Stage A only.

# THE PROMPT ENDS HERE

# Follow-up messages

| When | Send this |
|---|---|
| After Stage A | "Approved with these changes: [list]. Produce Stage B." |
| After Stage B | "Produce Phase 0 in full under section 8." |
| Long phase | "Continue from the last completed sprint. Do not shorten later sprints." |
| End of a phase | "Audit this phase plan for missing features, tasks, tests and threats. List the gaps, then fix them." |
| Before building | "Give the build prompt for sprint [ID] with the current repository context." |
| After building | "Here are the code and test results. Run the section 10 gate. Judge only from this evidence." |

For an independent view, ask a second AI or a human expert to review each phase without seeing the first one's conclusions.
