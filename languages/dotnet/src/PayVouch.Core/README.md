# PayVouch.Core

Money, intents, operation identity, idempotency, lifecycle, outcomes and provider ports. **Zero dependencies** — no driver, HTTP client or framework. This is the heart of PayVouch: every other package builds on it.

## Install

```bash
dotnet add package PayVouch.Core
```

## What's inside

- `MoneyAmount` — integer minor units + currency code; never floating point
- `PaymentIntent` / lifecycle state machine — canonical JSON, spec-vector digests
- `IProviderAdapter` port — the contract every provider adapter implements
- Idempotency, ledger, custody, permit and outcome contracts
- Embedded specification data (currencies, lifecycle tables)

## Status

Developer preview `0.1.0`. 445 tests, conformance vectors verified. Not production-ready — see `PRODUCTION_READINESS.md`.

## Links

- Repository: https://github.com/sancy1/payvouch
- Specification: `specification/` in the repo
- Provider adapter guide: `docs/provider-adapter-guide.md`
