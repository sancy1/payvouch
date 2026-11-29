# PayVouch.Providers.Paystack

Paystack adapter for PayVouch — charges, status lookups, transfers and webhook verification against the Paystack API.

## Install

```bash
dotnet add package PayVouch.Providers.Paystack
```

## What's inside

- `PaystackAdapter` — `IProviderAdapter` implementation (initiate, status, capabilities)
- `PaystackWebhookVerifier` — signature verification on raw bytes before parsing
- `PaystackTerminalClient` — terminal/inline payment flows

## Status

Developer preview `0.1.0`. Sandbox-verified against Paystack test mode. Capability profile: `conformance/provider-profiles/paystack`. Test mode only — no live keys.

## Links

- Repository: https://github.com/sancy1/payvouch
- Requires `PayVouch.Providers` and `PayVouch.Core`
