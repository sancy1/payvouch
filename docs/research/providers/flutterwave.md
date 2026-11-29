# Provider findings — Flutterwave

Sprint P0.2-S1, 2026-11-28. Sources: official Flutterwave documentation only. No account, no probes.

## Documentation register

| Page | URL | Accessed |
|---|---|---|
| Webhooks (v4) | https://developer.flutterwave.com/v4/docs/webhooks | 2026-11-28 |
| Webhooks (v3) | https://developer.flutterwave.com/docs/webhooks | 2026-11-28 |
| Best practices | https://developer.flutterwave.com/docs/best-practices | 2026-11-28 |
| Environments | https://developer.flutterwave.com/docs/environments | 2026-11-28 (from kit Appendix B) |

## Facts

| Fact | Value | Label | Evidence |
|---|---|---|---|
| Webhook signature (v4) | `flutterwave-signature` header = **base64 HMAC-SHA256 of the raw body**, keyed with the dashboard secret hash | documented | v4 webhooks doc, "Verifying Webhook Signatures" |
| Webhook signature (v3) | `verif-hash` header = the secret hash itself (plain comparison) | documented | v3 webhooks doc |
| **Documentation trap** | The v4 page's *Examples* section shows a plain `signature === secretHash` compare — that is the v3 check written against the v4 header name and will reject real v4 events. The HMAC sample in the same page's verification section is correct. | documented | v4 webhooks doc (internal inconsistency) |
| Webhook timeout | 60 s; endpoint must return 200 | documented | v4 webhooks doc |
| Webhook retries | If enabled: 3 retries at 30-minute intervals after failure | documented | v4 webhooks doc |
| Sandbox environment | Documented (test keys `FLWSECK_TEST-...`) | documented | environments doc |
| Idempotency header / retention window | — | unverified | not found in reviewed pages; needs deeper doc review + probes |
| Transaction reference rules | — | unverified | — |
| Not-found conclusiveness | — | unverified | — |
| Refund behaviour | — | unverified | — |
| Rate limits | — | unverified | — |

## Safety consequences (preliminary)

- Two signature schemes exist (v3 `verif-hash`, v4 `flutterwave-signature`); an adapter must detect which arrived and verify accordingly — never accept the plain-compare path for v4.
- Everything about retry/failover safety is unverified; profile stays `safe_for_retry: false`, `safe_for_failover: false`.
