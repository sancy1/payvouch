# Third-party adapter example (NovaPay)

Reference adapter for the fictional "NovaPay" gateway, ported from
`languages/dotnet/samples/ThirdPartyAdapterExample`.

Demonstrates the PayVouch extensibility contract: a new provider is added
entirely in its own package — `payvouch-core` is never modified.

`NovaPayAdapter` is **simulated**: it models NovaPay's API surface (charge,
status, HMAC-SHA256 webhook) without network calls, so the conformance suite
can run without credentials. A real adapter replaces the simulated transport
with `HttpClient` calls to the provider's API.

## Run the conformance suite against it

```java
var report = await ProviderConformanceSuite.run(() -> new NovaPayAdapter("test-webhook-secret"));
assertTrue(report.passed(), report.toString());
```

## Rules the example follows

- Secrets come from the constructor (merchant-supplied), never stored by PayVouch.
- Webhook signature verified on **raw bytes** before parsing, constant-time compare.
- `not_found` is only returned when the provider profile says it is conclusive.
- On timeout/lost response a real adapter must return `TIMEOUT`/`UNKNOWN` — never retry, never guess.
