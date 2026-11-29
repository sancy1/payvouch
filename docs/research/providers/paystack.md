# Provider findings — Paystack

Sprint P0.2-S1, 2026-11-28. Sources: official Paystack documentation and OpenAPI spec only. No account, no probes. Third-party summaries were used only to locate official pages, never as evidence.

## Documentation register

| Page | URL | Accessed |
|---|---|---|
| Transactions API | https://paystack.com/docs/api/transaction/ | 2026-11-28 |
| Transaction errors | https://paystack.com/docs/api/errors/transaction/ | 2026-11-28 |
| Webhooks | https://paystack.com/docs/payments/webhooks/ | 2026-11-28 |
| Accept payments | https://paystack.com/docs/payments/accept-payments/ | 2026-11-28 |
| Transfers (single) | https://paystack.com/docs/v2/raw/disbursements/transfers/single-transfers.md | 2026-11-28 |
| OpenAPI spec | https://raw.githubusercontent.com/PaystackHQ/openapi/main/dist/paystack.yaml | 2026-11-28 |

## Facts

| Fact | Value | Label | Evidence |
|---|---|---|---|
| Transaction reference charset | `-`, `.`, `=`, alphanumeric | documented | transaction API + error docs |
| Transaction reference uniqueness | Reusing a reference returns "Duplicate Transaction Reference" — it is a uniqueness constraint, **not** a documented idempotency key (a duplicate is rejected, not answered with the original result) | documented | error docs |
| Idempotency-Key header | None exists anywhere in the published API/OpenAPI spec | documented absence (spec-level) | OpenAPI spec search: no idempotency header |
| Verify endpoint | `GET /transaction/verify/:reference` | documented | transaction API |
| "Reference not found" | A distinct error exists ("Transaction reference not found" / "Transaction not found") | documented | error docs |
| Not-found conclusiveness | Whether "not found" can ever prove non-execution: **unverified** — no documented time window | unverified | — |
| Transfer reference rules | 16–50 chars; lowercase letters, digits, `_`, `-`; retry an unclear transfer with the SAME reference | documented | transfers doc |
| Webhook signature | HMAC SHA-512 of raw request body, header `x-paystack-signature`, keyed with secret key | documented | webhooks doc |
| Webhook redelivery | Until HTTP 200; live: every 3 min ×4 then hourly ×72 h; test: hourly ×72 h | documented | webhooks doc |
| Webhook signed timestamp | No documented timestamp in signature | unverified | — |
| Initiate idempotency / concurrent same reference / status consistency delay / refund / rate limits | — | unverified | needs sandbox probes |

## Safety consequences (preliminary, pending probes)

- Charges are **not safely retryable**: no idempotency key; a duplicate reference is rejected rather than deduplicated. A retry after an unclear outcome must first verify via `GET /transaction/verify/:reference`.
- Transfers **are** retryable **only** with the same reference (documented).
- Until probes run, `safe_for_retry` and `safe_for_failover` remain `false` in the profile.
