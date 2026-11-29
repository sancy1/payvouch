# ADR-0002: Provider-neutral core; real providers are optional adapters
Status: accepted (owner decision, 2026-11-28)

Context: the delivery kit assumed Paystack as the first provider and Flutterwave as a conditional second. That would require provider accounts before any code could be proven, and it would make the library look tied to two companies. The owner directed that PayVouch must be open to all providers and buildable and testable without any provider account.

Decision:
- No provider is required. The conformance suite and the failure laboratory run against the fake provider in PayVouch.Testing (and equivalents in other languages).
- Every real provider is an optional adapter in providers/<name>/, gated by its own reviewed profile in conformance/provider-profiles/<name>/.
- A profile's unverified facts keep their unsafe values; an adapter without a reviewed profile must not enable retry or failover.
- Sprint P1.6-S2 proves the adapter contract end-to-end against the fake provider over HTTP instead of a real provider. Real-provider adapter sprints are added on demand, per provider, after Phase 3 begins.
- Release 1 (preview) therefore contains no real provider adapter and says so.

Consequences:
- Phase 0 verifies a method, not a vendor. Paystack and Flutterwave profiles remain as examples.
- "Provider neutrality" is proven by the contract suite and scenarios, not by shipping many adapters.
- Anyone can contribute an adapter for any provider by supplying documentation evidence and, where possible, sandbox probes.
