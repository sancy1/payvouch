# PayVouch for Java

Payment-safety core for Java 21 — Maven multi-module project. **Skeleton status: structure and draft contracts only; no payment feature is implemented yet.**

> **Skeleton.** This folder defines the module layout and shared specification conformance only. It cannot take or protect a payment. The C# implementation in `languages/dotnet` is the reference.

## Install

Not published. Build from source:

```bash
mvn -B verify
```

Requires JDK 21 and Maven 3.9+.

## Quick start

```bash
mvn test
```

## Features

| Feature | Status |
|---|---|
| Module structure mirroring the shared specification | Available |
| Draft contracts (money, intent, idempotency, outcomes) | Available |
| Payment execution, provider adapters, persistence | Planned |

## Configuration

None yet — no runnable service exists in this folder.

## Providers

None implemented. The provider contract is defined by the shared specification; adapters arrive with implementation sprints.

## Limits

- Cannot process payments.
- Contracts may change until the specification is frozen.

## Help and security

- Questions and bugs: https://github.com/sancy1/payvouch/issues
- Report vulnerabilities privately: https://github.com/sancy1/payvouch/security/advisories/new

## Licence

No licence has been chosen yet, so no rights are granted. See [LICENSE.md](../../LICENSE.md).
