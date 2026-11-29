# PayVouch.Testing

Test toolkit for PayVouch — scripted fake provider, scenario runner, failure injection and webhook simulation. **Never usable in production configuration.**

## Install

```bash
dotnet add package PayVouch.Testing
```

## What's inside

- `FakeProvider` — scriptable `IProviderAdapter` (success, decline, timeout, lost response)
- `FakeProviderServer` / `WebhookQueue` — HTTP-level simulation
- `ScenarioLoader` / `ScenarioRunner` — replay conformance scenarios
- `PaystackTerminalSimulator` — Paystack terminal flow simulation
- `FakeClock`, `StaticSecretSource` — deterministic time and secrets

## Status

Developer preview `0.1.0`. Used by the 445-test suite; safe to reference from your own test projects.

## Links

- Repository: https://github.com/sancy1/payvouch
- Conformance suite: `PayVouch.Conformance`
