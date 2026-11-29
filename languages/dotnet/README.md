# PayVouch for C# / .NET

Payment-safety core, provider adapters and ASP.NET Core integration for .NET 10 — for developers building payment flows who need idempotency, honest outcomes and crash recovery without rebuilding them per project.

> **Preview.** v0.1.0 developer preview. 445 tests pass; Paystack and Privy verified against sandbox only. Not independently security-reviewed. Do not use with live money until the [production-readiness checklist](../../../PRODUCTION_READINESS.md) is complete.

## Install

```bash
dotnet add package PayVouch.Core
dotnet add package PayVouch.Providers.Paystack   # or PayVouch.Providers.Privy, PayVouch.Testing
```

Requires .NET 10 SDK. Full service integration also needs `PayVouch.Storage.PostgreSql`, `PayVouch.AspNetCore` and `PayVouch.Webhooks`.

## Quick start

Test the safety contract with the fake provider — no credentials, no database:

```csharp
using PayVouch.Core.Money;
using PayVouch.Core.Providers;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;

var provider = new FakeProvider();

var request = new InitiateRequest(
    ProviderRequestRef: "order-123",
    Amount: MoneyAmount.Of(10000, "NGN"),   // 100.00 NGN — integer minor units, never float
    PayerRef: "customer-1",
    PayeeRef: "merchant-1",
    Purpose: "Invoice 123",
    Methods: ["card"],
    ExpiresAt: null);

var result = await provider.InitiateAsync(request);
Console.WriteLine($"Accepted={result.Accepted} Ref={result.ProviderRef}");
```

For the full charge → webhook → ledger flow, run the sample:

```bash
dotnet run --project samples/SampleShop   # fake provider, zero credentials
```

Real Paystack sandbox: set `PAYSTACK_SECRET_KEY`, `PAYSTACK_PUBLIC_KEY`, `PAYSTACK_BASE_URL` and `PAYVOUCH_PAYSTACK_LIVE=false` (see `.env.example`).

## Handling outcomes

| Outcome | What it means | What your code should do |
|---|---|---|
| `Accepted` / `Succeeded` | The provider confirmed it | Deliver the order |
| `Rejected` | The provider confirmed rejection | Show the reason to the customer |
| `ActionRequired` | The customer must act (e.g. redirect to checkout) | Redirect the customer |
| `Unknown` | Timeout, lost response or unclear reply — the result is **not** established | Do **not** charge again. Query status or wait for the webhook |

A cancelled `CancellationToken` **after** the provider call was dispatched also means `Unknown`, never cancelled.

## Features

| Feature | Status |
|---|---|
| Exact money (`long` minor units + ISO 4217 currency) | Available |
| Durable idempotency (PostgreSQL, tenant-scoped) | Available |
| Operation lifecycle + typed outcomes | Available |
| Unknown-outcome resolution and crash recovery | Available |
| Webhook verification on raw bytes + dedup inbox | Available |
| Append-only ledger | Available |
| Tenant isolation (tenant ID in every key and query) | Available |
| Paystack adapter (charge, verify, webhook) | Available — sandbox-verified |
| Privy custody adapter (signing, quorum co-signing) | Available — sandbox-verified |
| Paystack Terminal client + simulator | Available — simulator-verified |
| Fake provider, failure simulator, webhook queue | Available |
| Public conformance suite (`PayVouch.Conformance`) | Available |
| ASP.NET Core minimal-API endpoints + security middleware | Available |
| Refunds, captures, voids, disputes | Planned (Phase 2) |
| Permit-gated retries, multi-tenant, routing | Planned (Phase 3) |

## Configuration

Credentials are **always supplied by the integrating application** — PayVouch stores none.

| Setting | Default | Purpose |
|---|---|---|
| `PayVouch:TenantId` | new GUID | Tenant scope for every operation |
| `ConnectionStrings:PayVouch` | localhost dev string | PostgreSQL connection |
| `PayVouch:ApiKey` | unset (warns) | Authenticates charge/status endpoints |
| `PayVouch:Provider` | `fake` | `fake` or `paystack` |
| `PAYSTACK_SECRET_KEY` / `PAYSTACK_PUBLIC_KEY` | unset | Merchant's own Paystack keys (`sk_test_*`/`sk_live_*`) |
| `PAYVOUCH_PAYSTACK_LIVE` | `false` | Live vs sandbox base URL |
| `PRIVY_APP_ID` / `PRIVY_APP_SECRET` / `PRIVY_WALLET_ID` | unset | Merchant's own Privy credentials |

## Providers

PayVouch owns the adapter code; merchants supply their own provider credentials at runtime.

| Provider | Family | Support level |
|---|---|---|
| Paystack | Payment processor | Sandbox-verified (2026-11-29); live pending merchant keys |
| Privy | Wallet / custody | Sandbox-verified (Sepolia); mainnet pending |
| Paystack Terminal | POS terminal | Simulator-verified; hardware pending |
| Fake provider | Testing | Always available — never for real money |
| Any other gateway | Payment processor | Write an adapter: implement `IProviderAdapter`, declare `ProviderCapabilities`, pass `PayVouch.Conformance` |

See the [provider adapter guide](../../../docs/provider-adapter-guide.md) and the reference third-party adapter in `samples/ThirdPartyAdapterExample`.

## Limits

- **Single tenant per deployment** in this version.
- **No automated financial-write retries** — Phase 2 execution permits are not implemented.
- **No live-money validation yet** — sandbox-verified only.
- Refunds, captures, voids and disputes are declared in the contract but throw `NotSupportedException` until Phase 2.
- It is not a payment gateway and holds no funds. It never accepts card numbers, CVVs or PINs.

## Help and security

- Questions and bugs: https://github.com/sancy1/payvouch/issues
- Report vulnerabilities privately: https://github.com/sancy1/payvouch/security/advisories/new
- Production-readiness assessment: [PRODUCTION_READINESS.md](../../../PRODUCTION_READINESS.md)

## Licence

No licence has been chosen yet, so no rights are granted. See [LICENSE.md](../../../LICENSE.md).
