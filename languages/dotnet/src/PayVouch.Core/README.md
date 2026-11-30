# PayVouch.Core

**The foundational domain and contract layer of PayVouch.**

PayVouch.Core defines the fundamental payment concepts, domain rules, lifecycle contracts, operation identity and provider abstractions used throughout the PayVouch ecosystem. It establishes a provider-independent foundation for representing and managing payment operations consistently, regardless of the payment gateway, infrastructure or integration technology used by an application.

The package contains the core abstractions and specifications that other PayVouch packages build upon.

**Zero external dependencies.** No HTTP clients, payment gateway SDKs, database drivers or application frameworks are required.

## Installation

```bash
dotnet add package PayVouch.Core
```

Or using the Package Manager Console:

```powershell
Install-Package PayVouch.Core
```

## Responsibilities

PayVouch.Core establishes the common domain language and contracts for payment processing. Its primary responsibilities include:

- Defining monetary values and currency representation
- Establishing canonical payment operation identity
- Defining payment intent structures and lifecycle rules
- Providing deterministic serialization and specification-vector digest contracts
- Establishing provider-independent adapter interfaces
- Defining idempotency and operation consistency contracts
- Providing ledger, custody, permit and outcome abstractions
- Supplying embedded specification data required by the core domain

## Core components

### 1. Monetary representation — `Money`

A currency-aware monetary representation using integer minor units rather than floating-point arithmetic, avoiding floating-point precision problems when representing monetary values.

Key characteristics:

- Integer-based monetary representation (`long` minor units)
- Explicit `Currency` identification (ISO 4217)
- Currency-aware validation and minor-unit conventions
- Checked arithmetic — `Add`, `Subtract`, `Multiply` cannot silently overflow
- No floating-point monetary calculations anywhere

### 2. Payment intents and lifecycle — `PaymentIntent`

The canonical representation of a payment operation and its associated intent. Lifecycle contracts establish the permitted progression of payment operations and provide a consistent foundation for payment state management across different providers.

This includes:

- Payment intent representation
- Lifecycle state definitions (`LifecycleTables`)
- State transition rules
- Canonical JSON representation (`CanonicalJson`)
- Specification-vector digest support
- Consistent operation identity

### 3. Provider abstraction — `IProviderAdapter`

The provider-independent contract that payment provider adapters implement. It separates the core payment domain from individual gateway implementations: provider-specific packages implement this contract without introducing provider-specific dependencies into PayVouch.Core.

This separation allows PayVouch to support different payment providers while maintaining a consistent core contract.

### 4. Idempotency and operation identity

Contracts responsible for identifying payment operations and maintaining consistent operation semantics — the foundation for handling repeated requests, operation identity and idempotency across payment integrations.

### 5. Ledger and custody contracts

Foundational abstractions for ledger-related operations and custody responsibilities. These contracts establish shared domain boundaries without imposing a specific database, storage implementation or custody infrastructure.

### 6. Permits and outcomes

Contracts used to represent payment permissions, operation authorization boundaries and payment outcomes — allowing higher-level packages to implement consistent operation handling without coupling the core domain to a particular execution environment.

### 7. Embedded specifications

Specification data required by the core domain, including currency definitions, lifecycle reference tables and other embedded domain specification resources. These provide consistent reference data for implementations built on top of the core package.

## Architecture and dependencies

PayVouch.Core occupies the foundational position in the PayVouch architecture:

```text
                 PayVouch.Core
                      |
        +-------------+-------------+
        |             |             |
   Provider      Runtime       Storage /
   Adapters      Packages      Persistence
        |             |             |
        +-------------+-------------+
                      |
               PayVouch Ecosystem
```

The Core package does not depend on provider implementations or infrastructure packages. Instead, higher-level packages consume its domain types and contracts. This dependency direction keeps the core payment domain independent of external technologies and allows individual integrations to evolve without requiring provider-specific dependencies in the foundation.

## Design principles

| Principle | Description |
|---|---|
| Provider independence | Core payment concepts are independent of individual payment gateways |
| Infrastructure independence | No database, HTTP client or framework dependency |
| Deterministic representation | Canonical representations support consistent operation identity and verification |
| Monetary precision | Integer minor units are used instead of floating-point monetary values |
| Contract-driven architecture | Shared interfaces establish boundaries between domain and implementations |
| Explicit lifecycle | Payment operation states and permitted transitions are defined consistently |
| Extensibility | Higher-level packages can implement the core contracts without modifying the foundation |

## Package status

| Property | Value |
|---|---|
| Package | PayVouch.Core |
| Version | 0.1.2 |
| Release stage | Developer Preview |
| External dependencies | Zero |
| Test coverage | 445 tests in the solution suite |
| Conformance | Specification vectors verified |
| Production status | **Not production-ready** |

> [!IMPORTANT]
> This package is currently a developer preview. It is suitable for integration development, experimentation and evaluation, but should not be considered production-ready. Review the production readiness documentation before using it in a live payment environment.

## Documentation

| Resource | Description |
|---|---|
| [PayVouch repository](https://github.com/sancy1/payvouch) | Main source repository |
| [`specification/`](https://github.com/sancy1/payvouch/tree/main/specification) | PayVouch specifications and domain references |
| [Provider adapter guide](https://github.com/sancy1/payvouch/blob/main/docs/provider-adapter-guide.md) | Guidance for implementing provider adapters |
| [PRODUCTION_READINESS.md](https://github.com/sancy1/payvouch/blob/main/PRODUCTION_READINESS.md) | Current production readiness assessment |

---

**PayVouch.Core — the provider-independent foundation of PayVouch.**