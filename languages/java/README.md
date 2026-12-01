# PayVouch for Java

Payment-safety core, provider adapters and Spring integration for Java 21 — for developers building payment flows who need idempotency, honest outcomes and crash recovery without rebuilding them per project.

> **Preview.** v0.1.x developer preview. 444 tests pass; Paystack and Privy verified against sandbox only. All phases (1–4, 6) are implemented and gated in `docs/delivery/gates/` — gates are self-reviewed, not independently audited. Do not use with live money until the [production-readiness checklist](../../../PRODUCTION_READINESS.md) is complete.

## Install

Not yet published to Maven Central. Build from source:

```bash
mvn -B verify
```

Requires JDK 21 and Maven 3.9+. Once published, the coordinates will be:

```xml
<dependency>
  <groupId>io.github.sancy1</groupId>
  <artifactId>payvouch-core</artifactId>
  <version>0.1.0</version>
</dependency>
```

Full service integration also needs `payvouch-storage-postgres`, `payvouch-spring-boot-starter` and `payvouch-webhooks`.

## Quick start

Test the safety contract with the fake provider — no credentials, no database:

```java
import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.testing.FakeProvider;

var provider = new FakeProvider();

var request = new InitiateRequest(
    "order-123",                          // providerRequestRef
    Money.of(10000, "NGN"),               // 100.00 NGN — integer minor units, never float
    "customer-1",                         // payerRef
    "merchant-1",                         // payeeRef
    "Invoice 123",                        // purpose
    java.util.List.of("card"),            // methods
    null);                                // expiresAt

var result = provider.initiate(request).join();
System.out.println("Accepted=" + result.accepted() + " Ref=" + result.providerRef());
```

For the full charge ? webhook ? ledger flow, run the sample:

```bash
java -cp "examples/sample-shop/target/classes;<module jars>" dev.payvouch.sample.SampleShop   # fake provider, zero credentials
```

Real Paystack sandbox: set `PAYSTACK_SECRET_KEY`, `PAYSTACK_PUBLIC_KEY`, `PAYSTACK_BASE_URL` and `PAYVOUCH_PAYSTACK_LIVE=false` (see `.env.example`).

## Testing with the fake provider

`payvouch-testing` lets you exercise the safety engine with zero credentials. Reference it from your **test** classpath only — core never references it, so it cannot be selected in production.

### Script dangerous outcomes

```java
var provider = new FakeProvider();

// First call for this reference: provider accepts but the response is lost.
// PayVouch must record UNKNOWN — never failure — and resolve via status query.
provider.script("order-123", FakeBehaviour.ACCEPT_THEN_LOSE_RESPONSE);

var result = provider.initiate(request).join();
assertEquals(ProviderErrorKind.TIMEOUT, result.error().kind());
assertEquals(1, provider.callCount());            // exactly one provider call
assertTrue(provider.calls().stream().allMatch(c -> c.reference().equals("order-123")));
```

Available behaviours: `ACCEPT`, `REJECT`, `DELAY`, `LOSE_RESPONSE`, `ACCEPT_THEN_LOSE_RESPONSE`, `NOT_FOUND`, `REDIRECT`. Set `provider.setDefaultBehaviour(...)` for unscripted references.

### Inject webhooks — duplicates, reordering, forgeries

```java
var webhooks = new FakeWebhookInbox();
webhooks.enqueue("charge.success", "{\"id\":\"evt_1\",\"data\":{\"reference\":\"order-123\"}}");
webhooks.enqueue("charge.success", "{\"id\":\"evt_1\",\"data\":{\"reference\":\"order-123\"}}"); // duplicate

var first = webhooks.dequeue();
var dup   = webhooks.dequeue(true);   // same event id — inbox must dedupe
webhooks.reorder();                   // out-of-order delivery must not move state backwards
```

### Replay conformance scenarios

```java
var scenarios = ScenarioLoader.loadDirectory("conformance/scenarios");
for (var s : scenarios) {
    var report = ScenarioRunner.run(s, engine).join();
    assertTrue(report.passed(), String.join("; ", report.failures()));
}
```

### Simulate a POS terminal

```java
var terminal = new PaystackTerminalSimulator();
terminal.start();
// terminal.baseUrl() is a local HTTP endpoint mimicking Paystack Terminal APIs
terminal.completePayment();  // or failPayment(), or setTerminalOnline(false)
```

## Handling outcomes

| Outcome | What it means | What your code should do |
|---|---|---|
| `ACCEPTED` / `SUCCEEDED` | The provider confirmed it | Deliver the order |
| `REJECTED` | The provider confirmed rejection | Show the reason to the customer |
| `ACTION_REQUIRED` | The customer must act (e.g. redirect to checkout) | Redirect the customer |
| `UNKNOWN` | Timeout, lost response or unclear reply — the result is **not** established | Do **not** charge again. Query status or wait for the webhook |

A cancelled `CancellationToken`/interrupted thread **after** the provider call was dispatched also means `UNKNOWN`, never cancelled.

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
| Public conformance suite (`dev.payvouch.providers.conformance`) | Available |
| Spring MVC endpoints + security filter | Available |
| Permit-gated retries (Phase 2) | Available — core engine |
| Refunds, disputes, reconciliation (Phase 2) | Available — core engine; no HTTP endpoints yet |
| Multi-tenant isolation, approvals, routing (Phase 3) | Available |
| Risk engine, cases, evidence export (Phase 4) | Available |
| Extensions: mobile/terminal, on-chain, stablecoin, custody (Phase 6) | Available |

## Configuration

Credentials are **always supplied by the integrating application** — PayVouch stores none.

| Setting | Default | Purpose |
|---|---|---|
| `PAYVOUCH_TENANT_ID` | new UUID | Tenant scope for every operation |
| `PAYVOUCH_CONN` | localhost dev string | PostgreSQL connection |
| `PAYVOUCH_API_KEY` | unset (warns) | Authenticates charge/status endpoints (`X-PayVouch-Key` header) |
| `PAYVOUCH_PROVIDER` | `fake` | `fake` or `paystack` |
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
| Any other gateway | Payment processor | Write an adapter: implement `ProviderAdapter`, declare `ProviderCapabilities`, pass the conformance suite |

See the [provider adapter guide](../../../docs/provider-adapter-guide.md) and the reference third-party adapter in `examples/third-party-adapter-example`.

## Limits

- **Preview, not production-certified** — sandbox-verified only; no live-money validation, no independent security review.
- **HTTP surface is charge/status/webhook only** — refund, retry and dispute flows exist in core and storage but are not exposed as endpoints yet.
- **Gates are self-reviewed** — see `docs/delivery/gates/` for evidence and `PRODUCTION_READINESS.md` for the 16-item production checklist (0/16 done).
- It is not a payment gateway and holds no funds. It never accepts card numbers, CVVs or PINs.

## Help and security

- Questions and bugs: https://github.com/sancy1/payvouch/issues
- Report vulnerabilities privately: https://github.com/sancy1/payvouch/security/advisories/new
- Production-readiness assessment: [PRODUCTION_READINESS.md](../../../PRODUCTION_READINESS.md)

## Licence

No licence has been chosen yet, so no rights are granted. See [LICENSE.md](../../../LICENSE.md).
