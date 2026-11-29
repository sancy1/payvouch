# Writing a PayVouch Provider Adapter

PayVouch supports **any** payment gateway — including ones the core team has never heard of —
through a single public contract. You do not modify PayVouch Core; you ship your own NuGet
package that implements the contract and passes the conformance suite.

## The contract

`PayVouch.Core.Providers.IProviderAdapter` is the one interface every adapter implements:

```csharp
public interface IProviderAdapter
{
    string ProviderId { get; }
    ProviderCapabilities Capabilities { get; }

    Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken ct = default);
    Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken ct = default);
    Task<WebhookVerification> VerifyWebhookAsync(
        ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers,
        CancellationToken ct = default);

    // Optional operations — default implementations throw NotSupportedException
    // BEFORE any network call. Override only what the provider truly supports.
    Task<OperationResult> CaptureAsync(string providerRef, MoneyAmount amount, CancellationToken ct = default);
    Task<OperationResult> RefundAsync(string providerRef, MoneyAmount amount, CancellationToken ct = default);
    Task<OperationResult> AuthorizeAsync(InitiateRequest request, CancellationToken ct = default);
    Task<OperationResult> VoidAsync(string providerRef, CancellationToken ct = default);
}
```

## Rules every adapter MUST follow

1. **Never retry a financial write.** `InitiateAsync` is called once. If the outcome is not
   established (timeout, lost response, ambiguous reply), report `Unknown` — never guess.
2. **Verify webhooks on raw bytes** before parsing. Use constant-time comparison
   (`CryptographicOperations.FixedTimeEquals`). Return `WebhookVerification.Fail` on mismatch.
3. **Map provider errors into `ProviderErrorKind`** — the shared taxonomy
   (`InvalidRequest, Authentication, RateLimited, ProviderUnavailable, Timeout, Rejected,
   NotFound, Unknown`). Keep the provider's own code in `ProviderCode` as evidence.
4. **Declare capabilities honestly** in `ProviderCapabilities`. An unsupported operation must
   throw before any network call — never silently approximate.
5. **No provider types in the core.** All provider-specific DTOs, auth, and mapping live
   inside your adapter package.
6. **Credentials are injected, never stored.** Accept keys via constructor/options
   (`SecretString` recommended). Never log them; `LogRedactor`/`SecretGuard` will catch leaks.
7. **Money is `MoneyAmount` (long minor units + currency)** — never floating point, never
   provider-native decimals without conversion at the adapter boundary.

## Trust ladder — how adapters earn safety rights

A `ProviderProfile` records verified facts. Until a profile says otherwise, the core treats
the provider conservatively:

| Status | Meaning | Retry/failover allowed? |
|---|---|---|
| `unverified` | Code exists, nothing proven | No |
| `documented` | Behaviour matches official docs | No |
| `probed` | Sandbox-tested | Only if `safe_for_retry` fact is probed |
| `documented_and_probed` | Docs + live sandbox evidence | Per profile facts |

An adapter that cannot prove "not found means not executed" must never enable cross-provider
failover or automatic retry — this is the IN-01 execution-permit rule.

## Conformance

Run the shared contract tests against your adapter (see `ProviderContractTests` and
`FakeProviderAdapterTests` for the scenario list): duplicate requests, idempotency-key
conflicts, timeouts, lost responses, duplicate/invalid/delayed webhooks, crash recovery,
unsupported operations. Your adapter must pass the same scenarios as Paystack.

## Registration

```csharp
services.AddPayVouch(new PayVouchOptions(tenantId, connString, profile),
    new NovaPayAdapter(novaPayOptions), new NovaPayWebhookVerifier(novaPayOptions));
```

## Real examples in this repo

- `PayVouch.Providers.Paystack` — full payment processor adapter (sandbox-verified)
- `PayVouch.Providers.Privy` — wallet/custody adapter (different family, separate contract:
  `ICustodyProvider` — do not force wallet providers into `IProviderAdapter`)
- `PayVouch.Testing.FakeProviderAdapter` — reference implementation for tests
