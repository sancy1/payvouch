# Webhook rules (PV-22)

Status: draft for approval (P0.4-S2). Language-neutral.

## Ingestion order (strict)

1. Read the **raw body bytes** before any parsing.
2. Verify the signature on those exact bytes with a **constant-time** comparison. Failure → 401, nothing stored.
3. Derive the dedupe `event_key` per the provider profile (never the raw signature alone).
4. Store the inbox row (`RECEIVED`) — storage before processing.
5. Confirm with the provider's API before changing money state.
6. Apply the state change; mark `APPLIED`. Duplicates → 200, no second effect.

## Replay defence

- Dedupe key: `(tenant, provider, event_key)` unique; replays are ignored.
- **Do not rely on a signed timestamp the provider does not send** (sprint security check). Paystack's signature has no timestamp; Flutterwave v4 has none either. Replay defence = dedupe + server-side confirmation, not timestamps.
- Body size limits; truncated or reordered deliveries leave state correct.

## Status mapping

- Unmapped provider status → `QUARANTINED` + case. Never counted as success.
- Amount or currency mismatch on confirmation → hold + case.
- Webhook is a hint, not proof: the provider's API is the source of truth.

## Provider schemes (from P0.2 profiles)

| Provider | Scheme | Status |
|---|---|---|
| Paystack | HMAC SHA-512 of raw body, header `x-paystack-signature` | documented |
| Flutterwave v4 | base64 HMAC-SHA256 of raw body, header `flutterwave-signature` | documented |
| Flutterwave v3 | `verif-hash` = secret hash (plain compare) | documented |
| Fake provider | test scheme defined by PayVouch.Testing | ours |
