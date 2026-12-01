# Sample shop

Spring example, sprint P1.6-S4 — port of `languages/dotnet/samples/SampleShop`.

`SampleShop` wires PayVouch exactly like the .NET `Program.cs`:

- `PAYVOUCH_PROVIDER=paystack` → real `PaystackAdapter` + `PaystackWebhookVerifier` +
  provider profile loaded from `conformance/provider-profiles/paystack/profile.yaml`
  (sandbox keys from `PAYSTACK_*` env vars, never hardcoded).
- default `fake` → labelled `FakeProviderServer` + `ReferenceProviderAdapter` +
  `FakeWebhookVerifier`.
- Warns when `PAYVOUCH_API_KEY` is unset (endpoints unauthenticated).
- Serves `/payvouch/charge`, `/payvouch/operations/{ref}`, `/payvouch/webhooks/{providerId}`,
  `/health`, `/payment-success` via the real `PayVouchController`.

The sample uses a minimal JDK HTTP server so it runs with the modules' existing
dependencies. In a servlet deployment, `PayVouchAutoConfiguration` +
`PayVouchSecurityFilter` provide the same wiring declaratively.

## Run

```powershell
mvn -pl examples/sample-shop -am package
java -cp "examples/sample-shop/target/classes;<module jars>" dev.payvouch.sample.SampleShop
```

Requires the PayVouch PostgreSQL schema (`database/`) reachable via `PAYVOUCH_CONN`.
