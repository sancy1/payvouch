# PayVouch.Conformance

Public conformance suite for third-party provider adapters.

Any developer building a `PayVouch.Providers.*` adapter can run the same safety-contract
checks against their adapter — no PayVouch internals required.

```csharp
var report = await ProviderConformanceSuite.RunAsync(() => new MyProviderAdapter(sandboxConfig));
Assert.True(report.Passed, report.ToString());
```

Checks: provider identity, declared capabilities, fail-fast unsupported operations,
typed initiate results, status vocabulary, webhook forgery rejection.

See `docs/provider-adapter-guide.md` for the full adapter authoring guide.
