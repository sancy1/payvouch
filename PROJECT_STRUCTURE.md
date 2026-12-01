# Project structure

One repository, five self-contained language folders, one shared definition of behaviour. This is a library, so "independent like microservices" means each folder has its own build, tests, version and CI. Nothing is deployed as a service.

## Full tree
Chains of single folders are shown on one line. Large sets of similar files are summarised.

```
payvouch/
├── .github/   # CI per language, templates, dependency updates
│   ├── ISSUE_TEMPLATE/
│   │   └── bug.md
│   ├── workflows/
│   │   ├── dotnet.yml
│   │   ├── go.yml
│   │   ├── java.yml
│   │   ├── python.yml
│   │   └── typescript.yml
│   ├── dependabot.yml
│   └── pull_request_template.md
├── conformance/   # shared scenarios, vectors, provider facts
│   ├── provider-profiles/
│   │   ├── flutterwave/
│   │   │   └── profile.yaml
│   │   ├── paystack/
│   │   │   └── profile.yaml
│   │   └── profile.schema.json
│   ├── scenarios/   # C-001.yaml to C-016.yaml, scenario.schema.json
│   ├── vectors/
│   │   └── money-allocation.json
│   └── README.md
├── database/   # shared schema design and SQL migrations
│   ├── design/
│   │   ├── data-model-checks.sql
│   │   └── data-model.sql
│   ├── migrations/   # one migration set for all languages (P1.2-S2)
│   │   └── README.md
│   └── README.md
├── docs/   # plan, backlog, architecture, security
│   ├── architecture/
│   │   ├── decisions/
│   │   │   ├── 0000-template.md
│   │   │   └── 0001-monorepo-with-independent-language-folders.md
│   │   └── overview.md
│   ├── archive/   # superseded material
│   │   ├── PayVouch_AI_Implementation_Planning_Prompt.docx
│   │   ├── PayVouch_AI_Implementation_Planning_Prompt.md
│   │   └── README.md
│   ├── delivery/   # master plan, 85 sprint prompts, backlog, templates
│   │   ├── backlog/
│   │   │   ├── decisions.csv
│   │   │   ├── risks.csv
│   │   │   ├── sprints.csv
│   │   │   ├── tasks.csv
│   │   │   └── traceability.csv
│   │   ├── prompts/   # one file per sprint, folders P0 to P6
│   │   ├── templates/   # evidence, gates, ADR, findings, checklists
│   │   ├── tools/
│   │   │   └── validate_backlog.py
│   │   └── PayVouch_Master_Implementation_Plan.docx
│   ├── operations/
│   │   └── README.md
│   ├── product/
│   │   └── README.md
│   ├── proposal/   # business proposal (background)
│   │   ├── PayVouch_Unified_Payment_Library_Proposal_v2.docx
│   │   └── README.md
│   ├── reference/   # in-memory demonstration, not part of the codebase
│   │   ├── PayVouch-reference-core.zip
│   │   └── README.md
│   ├── research/
│   │   └── README.md
│   ├── security/
│   │   └── README.md
│   └── README.md
├── languages/   # five independent implementations
│   ├── dotnet/   # C# / .NET 10
│   │   ├── samples/SampleShop/
│   │   │   ├── Program.cs
│   │   │   └── SampleShop.csproj
│   │   ├── src/
│   │   │   ├── PayVouch.AspNetCore/   # web integration
│   │   │   │   ├── PayVouch.AspNetCore.csproj
│   │   │   │   └── README.md
│   │   │   ├── PayVouch.Core/   # core
│   │   │   │   ├── Ports/
│   │   │   │   │   └── IProviderAdapter.cs
│   │   │   │   ├── ExecutionState.cs
│   │   │   │   ├── PayVouch.Core.csproj
│   │   │   │   └── README.md
│   │   │   ├── PayVouch.Providers.Paystack/   # Paystack adapter
│   │   │   │   ├── PayVouch.Providers.Paystack.csproj
│   │   │   │   └── README.md
│   │   │   ├── PayVouch.Storage.PostgreSql/   # storage adapter
│   │   │   │   ├── PayVouch.Storage.PostgreSql.csproj
│   │   │   │   └── README.md
│   │   │   ├── PayVouch.Testing/   # fake provider, conformance runner
│   │   │   │   ├── PayVouch.Testing.csproj
│   │   │   │   └── README.md
│   │   │   └── PayVouch.Webhooks/   # webhook inbox
│   │   │       ├── PayVouch.Webhooks.csproj
│   │   │       └── README.md
│   │   ├── tests/PayVouch.Core.Tests/
│   │   │   ├── PayVouch.Core.Tests.csproj
│   │   │   └── SharedContractTests.cs
│   │   ├── Directory.Build.props
│   │   ├── Directory.Packages.props
│   │   ├── global.json
│   │   ├── Makefile
│   │   ├── PayVouch.slnx
│   │   └── README.md
│   ├── go/   # Go 1.24
│   │   ├── core/
│   │   │   ├── doc.go
│   │   │   ├── ports.go
│   │   │   ├── shared_contract_test.go
│   │   │   └── states.go
│   │   ├── examples/sampleshop/
│   │   │   └── README.md
│   │   ├── integrations/gin/
│   │   │   └── doc.go
│   │   ├── paytest/   # fake provider, conformance runner
│   │   │   └── doc.go
│   │   ├── providers/paystack/
│   │   │   └── doc.go
│   │   ├── storage/postgres/
│   │   │   └── doc.go
│   │   ├── webhooks/
│   │   │   └── doc.go
│   │   ├── go.mod
│   │   ├── Makefile
│   │   └── README.md
│   ├── java/   # Java 21, Maven
│   │   ├── examples/sample-shop/
│   │   │   └── README.md
│   │   ├── examples/third-party-adapter-example/
│   │   │   └── README.md
│   │   ├── payvouch-core/   # core
│   │   │   ├── src/
│   │   │   │   ├── main/java/dev/payvouch/core/
│   │   │   │   │   ├── ports/
│   │   │   │   │   │   ├── InitiateRequest.java
│   │   │   │   │   │   ├── ProviderAdapter.java
│   │   │   │   │   │   ├── ProviderResult.java
│   │   │   │   │   │   └── ProviderResultKind.java
│   │   │   │   │   ├── ExecutionState.java
│   │   │   │   │   └── package-info.java
│   │   │   │   └── test/java/dev/payvouch/core/
│   │   │   │       └── SharedContractTest.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── payvouch-provider-paystack/   # Paystack adapter
│   │   │   ├── src/main/java/dev/payvouch/providers/paystack/
│   │   │   │   └── package-info.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── payvouch-spring-boot-starter/   # web integration
│   │   │   ├── src/main/java/dev/payvouch/spring/
│   │   │   │   └── package-info.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── payvouch-storage-postgres/   # storage adapter
│   │   │   ├── src/main/java/dev/payvouch/storage/postgres/
│   │   │   │   └── package-info.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── payvouch-testing/   # fake provider, conformance runner
│   │   │   ├── src/main/java/dev/payvouch/testing/
│   │   │   │   └── package-info.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── payvouch-webhooks/   # webhook inbox
│   │   │   ├── src/main/java/dev/payvouch/webhooks/
│   │   │   │   └── package-info.java
│   │   │   ├── pom.xml
│   │   │   └── README.md
│   │   ├── Makefile
│   │   ├── pom.xml
│   │   └── README.md
│   ├── python/   # Python 3.11+
│   │   ├── examples/sample_shop/
│   │   │   └── README.md
│   │   ├── src/payvouch/
│   │   │   ├── core/
│   │   │   │   ├── __init__.py
│   │   │   │   ├── ports.py
│   │   │   │   └── states.py
│   │   │   ├── integrations/
│   │   │   │   ├── fastapi/   # web integration
│   │   │   │   │   └── __init__.py
│   │   │   │   └── __init__.py
│   │   │   ├── providers/
│   │   │   │   ├── paystack/
│   │   │   │   │   └── __init__.py
│   │   │   │   └── __init__.py
│   │   │   ├── storage/
│   │   │   │   ├── postgres/
│   │   │   │   │   └── __init__.py
│   │   │   │   └── __init__.py
│   │   │   ├── testing/
│   │   │   │   └── __init__.py
│   │   │   ├── webhooks/
│   │   │   │   └── __init__.py
│   │   │   ├── __init__.py
│   │   │   └── py.typed
│   │   ├── tests/
│   │   │   ├── integration/
│   │   │   │   └── README.md
│   │   │   └── unit/
│   │   │       └── test_shared_contract.py
│   │   ├── Makefile
│   │   ├── pyproject.toml
│   │   └── README.md
│   └── typescript/   # TypeScript, npm workspaces
│       ├── examples/sample-shop/
│       │   └── README.md
│       ├── packages/
│       │   ├── core/
│       │   │   ├── src/
│       │   │   │   ├── index.ts
│       │   │   │   ├── ports.ts
│       │   │   │   ├── shared-contract.test.ts
│       │   │   │   └── states.ts
│       │   │   ├── package.json
│       │   │   ├── README.md
│       │   │   └── tsconfig.json
│       │   ├── fastify/   # web integration
│       │   │   ├── src/
│       │   │   │   └── index.ts
│       │   │   ├── package.json
│       │   │   ├── README.md
│       │   │   └── tsconfig.json
│       │   ├── provider-paystack/
│       │   │   ├── src/
│       │   │   │   └── index.ts
│       │   │   ├── package.json
│       │   │   ├── README.md
│       │   │   └── tsconfig.json
│       │   ├── storage-postgres/
│       │   │   ├── src/
│       │   │   │   └── index.ts
│       │   │   ├── package.json
│       │   │   ├── README.md
│       │   │   └── tsconfig.json
│       │   ├── testing/
│       │   │   ├── src/
│       │   │   │   └── index.ts
│       │   │   ├── package.json
│       │   │   ├── README.md
│       │   │   └── tsconfig.json
│       │   └── webhooks/
│       │       ├── src/
│       │       │   └── index.ts
│       │       ├── package.json
│       │       ├── README.md
│       │       └── tsconfig.json
│       ├── Makefile
│       ├── package.json
│       ├── README.md
│       ├── tsconfig.base.json
│       └── tsconfig.json
├── scripts/   # repository helpers
│   └── README.md
├── specification/   # language-neutral behaviour (source of truth)
│   ├── errors.csv
│   ├── lifecycle-execution.csv
│   └── README.md
├── .editorconfig
├── .env.example   # local settings, no real secrets
├── .gitattributes
├── .gitignore
├── AGENTS.md   # rules for coding assistants and new developers
├── compose.yaml   # local PostgreSQL
├── CONTRIBUTING.md   # workflow, branches, review
├── LICENSE.md   # licence not yet chosen
├── Makefile   # common commands
├── README.md   # master README: start here
├── SECURITY.md   # vulnerability reporting
└── START_HERE.md   # first steps and document index
```

## Same module, five names
| Responsibility | .NET | Python (payvouch.) | Java | TypeScript (@payvouch/) | Go |
|---|---|---|---|---|---|
| Core | PayVouch.Core | core | payvouch-core | core | core |
| PostgreSQL | PayVouch.Storage.PostgreSql | storage.postgres | payvouch-storage-postgres | storage-postgres | storage/postgres |
| Fake provider, runner | PayVouch.Testing | testing | payvouch-testing | testing | paytest |
| Paystack | PayVouch.Providers.Paystack | providers.paystack | payvouch-provider-paystack | provider-paystack | providers/paystack |
| Webhooks | PayVouch.Webhooks | webhooks | payvouch-webhooks | webhooks | webhooks |
| Web integration | PayVouch.AspNetCore | integrations.fastapi | payvouch-spring-boot-starter | fastify | integrations/gin |

## Where later features go
Do not create these folders until their sprint. Names are given per language convention (for example PayVouch.Ledger, payvouch.ledger, payvouch-ledger).

| Feature area | Module | Sprint |
|---|---|---|
| Execution permit (IN-01) | core/permit | P2.2 |
| Resilience pipeline (PV-11) | core/resilience | P2.3 |
| Ledger, balances, invariants | ledger | P2.4 to P2.7 |
| Refunds (PV-16) | refunds | P2.6 |
| Reconciliation (PV-18) | reconciliation | P2.8 |
| Evidence log (PV-46) | evidence | P2.1 |
| Observability (PV-45) | observability | P2.8 |
| Fuse and budgets (IN-05, IN-06) | protection | P2.9 |
| Tenancy and permissions | tenancy | P3.1 |
| Keys and tokens | crypto, tokens | P3.2 |
| Second provider | providers/flutterwave | P3.3 |
| Routing, saga | routing, saga | P3.3 to P3.4 |
| Authorisation | authorization | P3.5 |
| Risk, policy, screening, cases | risk, policy, screening, cases | P4 |
| ISO 20022, FX | iso20022, fx | P4.1 |
| Mandates, billing | mandates, billing | P5 |
| Mobile, on-chain, custody | extensions/ | P6 |

## Dependency rules
1. Core imports nothing else from the repository, and no database driver, HTTP client or web framework.
2. Adapters depend on core, never the other way round.
3. No language folder imports from another.
4. Shared behaviour changes start in specification/ and conformance/.
