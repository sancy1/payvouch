# Paystack Terminal profile (PV-XX, in-person payments)

Status: adapter implemented, NOT live-tested (no physical terminal available).
Requires Registered Business (Nigeria) + physical device (Morefun M960 or compatible).

## API flow (documented 2026-11-29)

Source: https://paystack.com/docs/terminal/push-payment-requests/ and
https://paystack.com/docs/api/terminal/

1. `POST /paymentrequest` — create invoice (customer, amount, description or line_items)
   → returns `id` + `offline_reference` (both required for push)
2. `GET /terminal/{id}/presence` — check `online` + `available` before pushing
3. `POST /terminal/{id}/event` — push `{type:"invoice", action:"process", data:{id, reference:offline_reference}}`
   → returns event `id`
4. `GET /terminal/{id}/event/{event_id}` — confirm delivery (within 48h window)
5. Webhooks: `charge.success` (payment), `paymentrequest.success/pending`, `invoice.payment_failed`

## Implementation

- `src/PayVouch.Providers.Paystack/PaystackTerminalClient.cs`
- Methods: `CreatePaymentRequestAsync`, `CheckPresenceAsync`, `PushToTerminalAsync`, `CheckEventStatusAsync`
- Uses same `PaystackOptions` (secret key, base URL) as online adapter
- 5 unit tests with fake HTTP (no network)

## Limitations

- No physical terminal = cannot live-test the push→tap→webhook flow
- Terminal ID must be configured (env var `PAYSTACK_TERMINAL_ID` — not yet set)
- Customer must exist in Paystack first (`POST /customer` → `customer_code`)
- Webhook events for terminal payments reuse the same webhook endpoint as online
- `charge.success` is the transaction success signal; `paymentrequest.success` is invoice confirmation

## What is needed to go live

1. Registered Business Paystack account (not Starter)
2. Physical terminal device (request via dashboard after business activation)
3. `PAYSTACK_TERMINAL_ID` env var
4. Live webhook endpoint configured in Paystack dashboard
5. Integration test: create payment request → push → customer taps card → webhook received
