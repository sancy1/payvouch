# Security policy
**Status: Phase 1 (preview). Do not use with real money.**

## Reporting a vulnerability
**Do not open a public issue for security problems.** Report privately via GitHub's private vulnerability reporting (Security → Report a vulnerability) or by direct message to the repository owner. Include what you found, where, how to reproduce it, and the impact you believe it has. We aim to acknowledge within 7 days; please give us reasonable time to fix before public disclosure.

## Scope
In scope: the core engine, storage adapters, provider adapters, webhook verification, evidence log and the conformance suite. Out of scope: the host application, provider sandboxes and third-party dependencies (report those upstream).

## What we will never accept
- Card numbers, CVV or PIN in any code, log, test or issue.
- Live provider keys in the repository, tests or CI.
- Real customer data in fixtures or vectors.

## If a secret is committed
Revoke and rotate it first; removing it from history is not enough.

## Current status
No production or compliance claim is made. Independent security review is scheduled before 1.0 (decision D13).
