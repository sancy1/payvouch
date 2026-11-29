# PayVouch.Webhooks

Webhook intake for PayVouch — verify raw bytes, deduplicate, confirm with the provider, then change state. Never trust a webhook body before signature verification.

## Install

```bash
dotnet add package PayVouch.Webhooks
```

## What's inside

- `WebhookInbox` — receive, verify, dedupe and process provider webhooks
- `WebhookReceiptKind` — accepted / duplicate / rejected outcomes
- Ordering guarantees: out-of-order and replayed webhooks cannot move state backwards

## Status

Developer preview `0.1.0`. Forgery, replay, out-of-order and oversized-body cases covered by tests.

## Links

- Repository: https://github.com/sancy1/payvouch
- Provider-specific verifiers live in `PayVouch.Providers.*` packages
