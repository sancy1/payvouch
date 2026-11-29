# PayVouch: standing instructions for any coding assistant or new team member
Applies to every language folder. If your tool reads another file name (for example CLAUDE.md), copy or link this file.

## Rules that may never be broken
1. Money is an integer count of minor units with a currency code. Never floating point.
2. One logical money movement has one operation identity, created and stored before any provider call.
3. A timeout, lost connection or unclear answer is Unknown, never failure.
4. No second attempt without proof the first cannot succeed, held as a single-use Execution Permit (Phase 2). Phase 1 makes no second attempt at all.
5. 'Not found' is not proof unless a reviewed, unexpired provider profile says when it is.
6. No parallel or hedged financial writes.
7. Tenant ID is part of every key and query.
8. No card number, CVV or PIN is accepted, stored or logged. No secrets in code, logs or tests.
9. Verify webhooks on raw bytes before parsing; confirm with the provider before changing money state.
10. Ledger and evidence records are append-only; corrections are new entries.
11. No home-made cryptography. Use established libraries and key services.
12. Nothing is called secure, compliant, exactly-once or production-ready without evidence, and never on a self-review alone.

## How to work
- One sprint at a time, using its file in docs/delivery/prompts/. Do not start a sprint whose dependencies are not marked done.
- Read the specification before code. If it is silent or contradicts itself, stop and ask; do not guess.
- Write the failing tests first. Never weaken, skip or delete a test to make a build pass.
- Report only what you ran, with the command and result. "Not run" is an acceptable report; an invented pass is not.
- Do not add dependencies, change public APIs, change schemas or loosen provider profiles without a recorded decision.
- Use only fake providers or approved test environments. Never live keys, real card data or real customer data.
- Verify provider behaviour, standards and library APIs against current official documentation; record link and date.
- Finish each sprint with an evidence record (docs/delivery/templates/sprint-evidence.md).

## Repository rules
- The folder layout in PROJECT_STRUCTURE.md replaces master plan section 5.3 and any older path in a prompt. Never create src/ or tests/ at the repository root. The path table is in START_HERE.md.
- Work inside one languages/<name> folder per change, unless the shared specification changes.
- A language never imports code from another language folder. They share only specification/, conformance/ and database/.
- Changing specification/ or conformance/ requires running every language's tests.
- Dependencies point inwards: core depends on nothing in this repository.
