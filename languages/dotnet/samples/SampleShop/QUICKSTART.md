# PayVouch quick start (C# / ASP.NET Core)

PayVouch is an embedded payment-safety library. It holds no funds. Phase 1 is a preview: single-tenant, not independently reviewed.

## Run the sample shop

```bash
docker compose up -d postgres          # PostgreSQL on localhost:5433
dotnet run --project samples/SampleShop
```

The sample uses the **fake provider** (labelled fake) served over HTTP. It is not a real provider and is not verified.

## Charge

```bash
curl -X POST localhost:5000/payvouch/charge -H "Content-Type: application/json" -d '{
  "idemKey": "order-1001", "amountMinor": 10000, "currency": "NGN",
  "payerRef": "payer-1", "payeeRef": "shop-1", "purpose": "order-1001", "methods": ["card"]
}'
```

Response: `{ "publicRef": "pv-...", "outcome": "Succeeded", "nextAction": null }`.

- Repeating the same `idemKey` with the same intent replays the same `publicRef` (no second charge).
- Reusing `idemKey` with a different amount returns `422 idempotency_mismatch`.
- Missing `idemKey` returns `400 missing_idempotency_key`.

## Status

```bash
curl localhost:5000/payvouch/operations/pv-...
```

## Webhooks

`POST /payvouch/webhooks/{providerId}` verifies the signature over raw bytes, deduplicates, stores before processing, and confirms with the provider before changing state. Forged, duplicate, truncated and reordered deliveries leave state correct.

## Failure guide

| Symptom | Meaning | Action |
|---|---|---|
| `outcome: Unknown` | Timeout, lost connection or unclear answer. Never a failure. | Run the resolver (`ResolveAsync`) or wait for the webhook. Do not retry. |
| `QUARANTINED` | Conflicting evidence or amount/currency/reference mismatch. | Operator review via `ResolveManuallyAsync` with identity and reason. |
| `NOT_EXECUTED` | Provider proved the call never happened (profile-dependent). | Safe to create a new operation with a new idempotency key. |
| `409` | Operation already in progress. | Poll status; do not resubmit. |

## Rules that may never be broken

1. Money is integer minor units with a currency code. Never floating point.
2. One logical money movement has one operation identity, created before any provider call.
3. A timeout, lost connection or unclear answer is Unknown, never failure.
4. No second attempt without proof the first cannot succeed (Phase 2 Execution Permit).
5. No card number, CVV or PIN is accepted, stored or logged.
6. Webhooks are verified on raw bytes before parsing; state changes only after provider confirmation.
7. Ledger and evidence records are append-only.
