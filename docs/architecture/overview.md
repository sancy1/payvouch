# Architecture overview
Every language implements the same modules with the same meaning.

```
application -> integration (web framework)
                 -> core (money, intent, identity, idempotency, states, outcomes, ports)
storage-postgres ----^   providers (fake, paystack) ----^   webhooks ----^
testing/conformance -> reads ../../conformance and ../../specification
```
- Core defines ports (storage, provider, clock, secrets). Adapters implement them.
- Core imports no database driver, HTTP client or web framework.
- Only specification/, conformance/ and database/ are shared between languages.
