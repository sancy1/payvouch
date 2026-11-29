# Security gate: Phase <n>
Date / auditor / independent reviewer (or 'none'):
- [ ] Threat model and data-flow diagrams updated
- [ ] Each rule in AGENTS.md checked with evidence
- [ ] Relevant OWASP ASVS and API Security Top 10 items reviewed (record the versions used)
- [ ] Static analysis, dependency, secret and licence scans; SBOM kept
- [ ] Attacks tried where relevant: duplicates, races, replay, forged webhook, tenant crossing, injection, log leakage, privilege misuse
- [ ] Secrets, permissions, key lifecycle, configuration and audit completeness reviewed
- [ ] Findings recorded in findings.csv
Verdict: PASS / PASS WITH ACCEPTED RISKS / FAIL
Critical or high findings block the next phase and cannot be accepted. A self-audit is not an independent review.
