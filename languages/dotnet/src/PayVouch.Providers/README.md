# PayVouch.Providers

Provider contracts and shared provider infrastructure for PayVouch.

## Contents

- `IProviderAdapter` — the provider contract (initiate, status, webhook verification)
- `ProviderProfile` / `ProviderProfileLoader` — reviewed provider capability profiles (YAML)
- Retry and rate-limit policies (Polly-based)
- Error taxonomy mapping

## Usage

```csharp
IProviderAdapter adapter = new PaystackAdapter(options); // or FakeProvider, PrivyCustodyProvider
```

Provider-specific adapters live in their own packages: `PayVouch.Providers.Paystack`, `PayVouch.Providers.Privy`.

## Status

Pre-1.0. API may change. See `conformance/provider-profiles/` for verified provider capabilities.
