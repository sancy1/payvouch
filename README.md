<div align="center">

# PayVouch

**An embedded payment-safety library. One operation, one identity, honest outcomes.**

Works with any payment provider · Runs inside your application · Five languages

![Status](https://img.shields.io/badge/status-v0.1.0%20developer%20preview-blue)
![Version](https://img.shields.io/badge/version-0.1.0-green)
![Languages](https://img.shields.io/badge/languages-C%23%20%7C%20Java%20%7C%20Python%20%7C%20TypeScript%20%7C%20Go-1F3A5F)
![Database](https://img.shields.io/badge/database-PostgreSQL-336791)
![Tests](https://img.shields.io/badge/tests-445%20passing-brightgreen)

[Start here](START_HERE.md) · [Quick start](#quick-start) · [Add a provider](docs/provider-adapter-guide.md) · [Roadmap](#roadmap) · [Contributing](CONTRIBUTING.md)

</div>

> [!WARNING]
> **Developer preview — not production-certified.** The C# implementation passes 445 tests and is verified against the Paystack sandbox and Privy signing sandbox. It has **not** been validated with live money, independently security-reviewed, or certified for production payment processing. See [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md) for the honest gap list.

---

## Contents

- [The problem](#the-problem)
- [What PayVouch does](#what-payvouch-does)
- [How it works](#how-it-works)
- [Open to any provider](#open-to-any-provider)
- [Languages](#languages)
- [Quick start](#quick-start)
- [Conformance](#conformance)
- [Repository map](#repository-map)
- [Roadmap](#roadmap)
- [Engineering rules](#engineering-rules)
- [Documentation](#documentation)

## The problem

Calling a payment provider is easy. Knowing what happened is not.

| What goes wrong | What it costs |
|---|---|
| The request times out and the application treats it as failed | The customer pays twice |
| A user double-clicks, or a job runs again | Two payments for one order |
| The process crashes between the provider call and the database write | Money moves and no record shows it |
| A webhook is forged, repeated or arrives out of order | Orders are released without payment, or released twice |
| Two refunds run at the same time | More is refunded than was taken |

Teams usually rebuild these protections in each project. PayVouch provides them once, tested the same way in every language.

## What PayVouch does

| Capability | Behaviour | Status |
|---|---|:---:|
| **Exact money** | Integer minor units with a currency. Never floating point | ? C# |
| **Durable idempotency** | A repeated request returns the same operation | ? C# |
| **Honest outcomes** | Succeeded, rejected, action required or **unknown** | ? C# |
| **Resolution and recovery** | Unknown payments are checked or sent to a person; crashes never charge again | ? C# |
| **Safe webhooks** | Verified on raw bytes, deduplicated and confirmed with the provider | ? C# |
| **Tenant isolation** | Tenant ID is part of every key and query | ? C# |
| **Append-only ledger** | Corrections are new entries, never edits | ? C# |
| **Paystack adapter** | Charge, verify, webhook — sandbox-verified 2026-11-29 | ? C# |
| **Privy custody adapter** | Wallet signing + quorum co-signing — sandbox-verified | ? C# |
| **Fake provider + simulator** | Full safety-engine testing with zero credentials | ? C# |
| **Public conformance suite** | `PayVouch.Conformance` — third parties test their own adapters | ? C# |
| **Permit-gated retries** | No second attempt without proof the first cannot succeed | ? C# |
| **Refunds, disputes, reconciliation** | Append-only double entry; refunds never exceed captured | ? C# |
| **Multi-tenant, approvals, routing** | Isolation, bound approval and safe failover | ? C# |
| **Risk, cases and evidence** | Explainable decisions and portable records | ? C# |
| **Extensions** | Mobile/terminal, on-chain, stablecoin, custody signing | ? C# |

> All rows above are implemented and covered by the 445-test suite with phase-gate evidence in `docs/delivery/gates/`. Gates were self-reviewed — see [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md) for what independent review is still required.

### What it is not

PayVouch is **not** a bank, payment gateway, processor, wallet provider or card vault. It holds no funds and never accepts card numbers, CVVs or PINs. It cannot by itself guarantee that an outside provider executes exactly once, or that your business complies with the law.

## How it works

PayVouch is a library in your process, using your PostgreSQL database.

```mermaid
flowchart LR
    App[Your application] --> PV[PayVouch core]
    PV <--> DB[(Your PostgreSQL)]
    PV --> A[Provider adapter]
    A --> P[Any payment provider]
    A -.-> S[Local simulator]
    P -- webhook --> PV
```

Every financial write follows one path:

1. **Reserve** the idempotency key and create the operation.
2. **Commit** the attempt before anything leaves your system.
3. **Call** the provider once, with a deadline and no automatic retry.
4. **Record** the result. If it cannot be established, record `UNKNOWN`.
5. **Resolve** unknowns by reading from the provider, never by charging again.

### Payment states

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> IN_FLIGHT: dispatch
    IN_FLIGHT --> SUCCEEDED
    IN_FLIGHT --> REJECTED
    IN_FLIGHT --> ACTION_REQUIRED
    IN_FLIGHT --> UNKNOWN: timeout or unclear
    IN_FLIGHT --> NOT_EXECUTED: proven not sent
    ACTION_REQUIRED --> SUCCEEDED
    ACTION_REQUIRED --> REJECTED
    ACTION_REQUIRED --> UNKNOWN: expired
    UNKNOWN --> SUCCEEDED
    UNKNOWN --> REJECTED
    UNKNOWN --> NOT_EXECUTED: conclusive absence
    REJECTED --> QUARANTINED: late success
    NOT_EXECUTED --> QUARANTINED: late success
```

> [!IMPORTANT]
> **A timeout is not a failure.** It is `UNKNOWN` until evidence says otherwise.

The full table, including permitted retries from Phase 2, is in [specification/lifecycle-execution.csv](specification/lifecycle-execution.csv).

## Open to any provider

No payment provider is built in or required. You can build and test the whole library **without opening an account anywhere**, using the fake provider and simulator in `PayVouch.Testing`.

To connect a real provider, write or install an adapter — PayVouch Core is never modified:

| Support level | Meaning |
|---|---|
| **Experimental** | Code exists; behaviour is not yet established |
| **Documented** | Behaviour profile is backed by the provider's official documentation |
| **Verified** | Sandbox evidence, conformance results and a named reviewer |

**Implemented today:** Paystack (payment processor, sandbox-verified), Privy (wallet/custody, sandbox-verified), Paystack Terminal (simulator-verified). **Planned:** Flutterwave, Stripe, PayPal and any gateway a third party integrates via the public contract.

Unproven behaviour is always treated as **unsafe**. See the [provider adapter guide](docs/provider-adapter-guide.md).

## Languages

Each folder has its own build, tests, version and CI workflow. Choose the one you need.

| Language | Folder | Published package | Requires | Plan order | Status |
|---|---|---|---|---|:---:|
| C# / .NET | [languages/dotnet](languages/dotnet/README.md) | [NuGet: PayVouch.*](https://www.nuget.org/packages/PayVouch.Core/) | .NET 10 SDK | 1st, reference | ? v0.1.0 |
| Java | [languages/java](languages/java/README.md) | [Maven Central: io.github.sancy1](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-core) | JDK 21, Maven 3.9 | 2nd | ? v0.1.0 |
| Python | [languages/python](languages/python/README.md) | — not yet published | Python 3.11+ | 3rd | Skeleton |
| TypeScript | [languages/typescript](languages/typescript/README.md) | — not yet published | Node.js 22+ | On demand | Skeleton |
| Go | [languages/go](languages/go/README.md) | — not yet published | Go 1.24+ | On demand | Skeleton |

**C# packages on NuGet** (latest): [PayVouch.Core](https://www.nuget.org/packages/PayVouch.Core/) · [PayVouch.Providers](https://www.nuget.org/packages/PayVouch.Providers/) · [PayVouch.Providers.Paystack](https://www.nuget.org/packages/PayVouch.Providers.Paystack/) · [PayVouch.Providers.Privy](https://www.nuget.org/packages/PayVouch.Providers.Privy/) · [PayVouch.Storage.PostgreSql](https://www.nuget.org/packages/PayVouch.Storage.PostgreSql/) · [PayVouch.AspNetCore](https://www.nuget.org/packages/PayVouch.AspNetCore/) · [PayVouch.Webhooks](https://www.nuget.org/packages/PayVouch.Webhooks/) · [PayVouch.Conformance](https://www.nuget.org/packages/PayVouch.Conformance/) · [PayVouch.Testing](https://www.nuget.org/packages/PayVouch.Testing/)

**Java packages on Maven Central**: [payvouch-core](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-core) · [payvouch-providers](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-providers) · [payvouch-provider-paystack](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-provider-paystack) · [payvouch-provider-privy](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-provider-privy) · [payvouch-storage-postgres](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-storage-postgres) · [payvouch-spring-boot-starter](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-spring-boot-starter) · [payvouch-webhooks](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-webhooks) · [payvouch-testing](https://central.sonatype.com/artifact/io.github.sancy1/payvouch-testing)

The order is a recommendation. Whichever language goes first becomes the reference and completes the shared specification. **C# is the reference implementation.**

## Quick start

You need `make`, your language's toolchain and, for database work, Docker.

```bash
cd languages/<dotnet|java|python|typescript|go>
make setup
make test
```

<details>
<summary><b>Python: create a virtual environment first</b></summary>

```bash
cd languages/python
python -m venv .venv
source .venv/bin/activate
make setup
make test
```
</details>

<details>
<summary><b>Start the local database</b> (needed from sprint P1.2-S2)</summary>

```bash
cp .env.example .env
make db-up      # PostgreSQL 16
make db-down    # stop it
```
</details>

**C# today:** 445 tests pass. `dotnet run --project languages/dotnet/samples/SampleShop` runs the fake-provider demo with no credentials. Real Paystack sandbox needs `PAYSTACK_SECRET_KEY` / `PAYSTACK_PUBLIC_KEY` in `.env` (see `.env.example`).

**Java today:** 444 tests pass. `java -cp "languages/java/examples/sample-shop/target/classes;<module jars>" dev.payvouch.sample.SampleShop` runs the same fake-provider demo. Same `PAYSTACK_*` env vars for the sandbox.

## Conformance

"Same behaviour in five languages" has to be proven, not promised.

**Shared scenarios.** [conformance/](conformance/README.md) holds the scenario catalogue. A language may claim a phase only when it passes every mandatory scenario for it. For example:

| ID | Scenario |
|---|---|
| C-001 | 100 concurrent identical requests make one provider call |
| C-003 | A lost response resolves to success with one charge |
| C-007 | A forged webhook changes nothing |
| C-011 | Concurrent refunds never exceed the captured amount |

**Adapter conformance — available now.** The `PayVouch.Conformance` NuGet package (C#) and `dev.payvouch.providers.conformance` Maven package (Java) let anyone building an adapter run the same safety-contract checks against it, without knowing PayVouch internals: provider identity, declared capabilities, fail-fast unsupported operations, typed initiate results, status vocabulary and rejection of forged webhooks. Reference third-party adapters live in `languages/dotnet/samples/ThirdPartyAdapterExample` and `languages/java/examples/third-party-adapter-example`.

```csharp
var report = await ProviderConformanceSuite.RunAsync(
    () => new MyProviderAdapter(sandboxConfig));

Assert.True(report.Passed, report.ToString());
```

## Repository map

```text
payvouch/
+-- specification/   Language-neutral behaviour: the source of truth
+-- conformance/     Scenarios, test vectors, provider profiles
+-- database/        Shared schema design and migrations
+-- languages/       dotnet · java · python · typescript · go
+-- docs/            Plan, sprint prompts, architecture, security, evidence
+-- .github/         CI per language + publish-nuget.yml (OIDC, no API key)
```

Full annotated tree: [PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md).

## Roadmap

| Release | Phase | Scope and limits |
|:---:|:---:|---|
| **0.1.x** preview | Phase 1 | ? C# core + Paystack/Privy sandbox adapters. Single tenant, no live-money validation, not independently reviewed |
| **0.2–0.4** | Phases 2–4 | ? Implemented and gated in code: ledger, permit-gated retries, refunds, multi-tenant, routing, risk, cases, evidence. Self-reviewed gates only |
| **0.5** | Phase 6 | ? Extensions shipped behind their own gates: mobile/terminal, on-chain, stablecoin, custody |
| **1.0** | Phase 5 | ? Pending: independent security review, penetration test, live-money validation, signed packages. **Not released** |

Phase 0 (specification and proof) is complete. The [master plan](docs/delivery/PayVouch_Master_Implementation_Plan.docx) covers 62 features in 85 sprints — all sprint prompts P1–P6 have gate evidence in `docs/delivery/`.

## Engineering rules

These apply to every contributor and coding assistant.

1. Money is integer minor units. Never floating point.
2. One money movement has one operation identity, stored before any provider call.
3. A timeout is `UNKNOWN`, never failure.
4. No second attempt without proof. No parallel or hedged financial writes.
5. Tenant ID is part of every key and query.
6. No card data accepted or stored. No secrets in code, logs or tests.
7. Verify webhooks on raw bytes, then confirm with the provider.
8. Financial and evidence records are append-only.
9. No home-made cryptography.
10. Nothing is called secure, compliant or production-ready without evidence.

Full version: [AGENTS.md](AGENTS.md).

## Documentation

| I want to | Read |
|---|---|
| Start building | [START_HERE.md](START_HERE.md) |
| Understand scope and order | [Master plan](docs/delivery/PayVouch_Master_Implementation_Plan.docx) |
| Work through a sprint | [Sprint prompts](docs/delivery/prompts/) |
| Add a provider | [Adapter guide](docs/provider-adapter-guide.md) |
| Check production readiness | [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md) |
| Present the case for the project | [Business proposal](docs/proposal/) |

## Contributing and security

- Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.
- Report vulnerabilities privately, as described in [SECURITY.md](SECURITY.md). Never open a public issue for one.

## Licence

No licence has been chosen yet, so no rights are granted. See [LICENSE.md](LICENSE.md).
