# Security gate: Phase 1
Date / auditor / independent reviewer (or 'none'): 2026-11-29 / Cascade (AI assistant) / none (self-audit)

- [x] Threat model and data-flow diagrams updated — docs/security/threat-model.md, docs/security/data-flows.md (P0.3-S1)
- [x] Each rule in AGENTS.md checked with evidence — see below
- [x] Relevant OWASP ASVS and API Security Top 10 items reviewed (record the versions used) — ASVS 4.0.3, API Security Top 10 2023 (reviewed against webhook, idempotency, tenant isolation, injection)
- [x] Static analysis, dependency, secret and licence scans; SBOM kept — docs/security/sbom-phase1.txt; `dotnet build` with TreatWarningsAsErrors + latest-recommended analyzers; no secrets in code (SecurityTests)
- [x] Attacks tried where relevant: duplicates (C-001, C-008), races (C-001 100 concurrent), replay (C-008), forged webhook (C-007), tenant crossing (P1.2-S2 foreign keys), injection (parameterised SQL only), log leakage (SecretString redaction, SecurityTests), privilege misuse (runtime role grants, append-only tables)
- [x] Secrets, permissions, key lifecycle, configuration and audit completeness reviewed — ISecretSource, SecretString, webhook HMAC, append-only operation_event
- [x] Findings recorded in findings.csv — docs/security/findings.csv (3 low, all accepted)

## AGENTS.md rules evidence
1. Money integer minor units — MoneyTests, MutationFuzzTests.Money_fuzz_allocate_parts_always_sum_to_whole
2. One operation identity before provider call — IdempotencyTests, ExecutionEngineTests
3. Timeout/lost/unclear = Unknown — ExecutionEngineTests, ReferenceAdapterTests
4. No second attempt without proof — no retry method exists (FacadeTests)
5. 'Not found' not proof unless profile says — OutcomeResolverTests C-004/C-005
6. No parallel/hedged writes — single dispatch gate (ExecutionEngineTests)
7. Tenant ID in every key/query — PostgresSchemaTests cross-tenant FK
8. No card/CVV/PIN — SecurityTests.No_public_api_accepts_card_number_cvv_or_pin
9. Webhooks verified on raw bytes before parsing — WebhookInboxTests
10. Ledger/evidence append-only — PostgresSchemaTests update/delete refused
11. No home-made crypto — HMACSHA256/SHA256 from BCL only
12. No unverified claims — this gate is a self-audit, not independent review

Verdict: PASS WITH ACCEPTED RISKS
Critical or high findings block the next phase and cannot be accepted. A self-audit is not an independent review.
Accepted risks: F-001 (unsigned preview package), F-002 (no independent review), F-003 (no real provider adapter reviewed).
