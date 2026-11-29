# Paystack sandbox integration — session evidence
Date: 2026-11-29 / Scope: Milestone B item 1 (real provider adapter, sandbox-verified)

## Done

- `PaystackAdapter` implemented (`src/PayVouch.Providers.Paystack/PaystackAdapter.cs`):
  - Initiate → `POST /transaction/initialize` (returns authorization URL as redirect NextAction)
  - Status → `GET /transaction/verify/:reference`
  - Webhook → HMAC-SHA512 over raw body, `x-paystack-signature`, constant-time compare
  - Timeout → `Unknown` (never failure); secrets from env vars only
- `PaystackWebhookVerifier` (`IWebhookSignatureVerifier`) for the inbox pipeline.
- `WebhookInbox.ParseEvent` extended for Paystack shape (`event` + `data.id`/`data.reference`;
  Paystack sends no event id — dedup key is `event:transactionId`).
- SampleShop provider switch: `PayVouch__Provider=paystack` uses real adapter + profile.yaml;
  default remains fake.
- `.env` created at repo root (gitignored): Paystack test keys, base/callback/webhook URLs,
  payer email, `PAYVOUCH_PAYSTACK_LIVE=1`. Shared variable names for all languages.
- Local Postgres `payvouch` DB rebuilt: all 20 migrations applied (0001–0020).
- Public tunnel: localtunnel → `https://tricky-cars-cough.loca.lt` → `localhost:8080`
  (ephemeral; URL changes each run — update `.env` `PAYSTACK_WEBHOOK_URL` and Paystack dashboard).

## Live sandbox probe results (real api.paystack.co, test keys)

| Probe | Result |
|---|---|
| Initialize | ✅ `accepted=true`, real authorization URL `checkout.paystack.com/...` |
| Verify after initialize | ⚠️ `data.status="abandoned"` for unpaid transaction — adapter maps to `unknown`, NOT rejected (checkout may still be payable) |
| Verify unknown reference | ✅ HTTP 400, `code="transaction_not_found"` — mapped to `not_found` |
| Webhook signature | ✅ HMAC-SHA512 algorithm verified (unit + roundtrip) |
| Charge endpoint | ✅ `POST /payvouch/charge` → operation → real initialize → authorization URL returned |
| Webhook endpoint local | ✅ signed Paystack-shaped POST → 200, stored in `webhook_inbox` |
| Webhook endpoint via tunnel | ✅ `https://tricky-cars-cough.loca.lt/payvouch/webhooks/paystack` → 200 Stored |

## Provider profile updates (`conformance/provider-profiles/paystack/profile.yaml`)

- `status_query`: documented → **documented_and_probed**
- `not_found_conclusive`: unverified → **probed** (HTTP 400 + `transaction_not_found`; noted as NOT proof of non-execution)
- `webhook_signature`: documented → **documented_and_probed** (algorithm; real delivery pending)
- NEW fact `initialize_unpaid_status`: **probed** — unpaid initialized transaction verifies as `abandoned`

## Commands run

- `dotnet test PayVouch.slnx` — 397 passed, 0 failed (13 new Paystack tests)
- `dotnet build PayVouch.slnx` — 0 warnings, 0 errors
- Live probes via `PaystackSandboxProbeTests` (opt-in, `PAYVOUCH_PAYSTACK_LIVE=1`)
- psql: drop/recreate `payvouch` DB, apply migrations 0001–0020
- localtunnel `--port 8080` → public URL

## Real webhook delivery — ACHIEVED (final update)

- Tunnel switched to cloudflared quick tunnel: `https://test-impact-extra-view.trycloudflare.com`
  (stable, no interstitial; loca.lt kept dying).
- Paystack dashboard webhook URL set to `.../payvouch/webhooks/paystack` (test mode).
- Real test-card payment on reference `pv-82c97c50cdf966e59fa61eb46b648460`:
  - Paystack delivered `charge.success` (transaction id 6811695387) ~seconds after payment
  - Signature verified, stored in `webhook_inbox`, status **APPLIED**
  - Resolver confirmed via real verify API → operation `ACTION_REQUIRED → SUCCEEDED`
- profile.yaml: `webhook_delivery` fact added (probed); `webhook_signature` evidence updated.

## Critical bug found & fixed during live testing

`ExecutionEngine` mapped any accepted initiate to `confirmed_success` — for redirect-checkout
providers (Paystack initialize) that meant SUCCEEDED before payment. Fixed: Accepted+NextAction
now transitions `IN_FLIGHT → ACTION_REQUIRED` (provider_requires_action); `OutcomeResolver`
now resolves ACTION_REQUIRED ops via status query. Regression tests added; 399 tests pass.

## Gap fixes (second pass, same day)

- **Idempotent replay 422** — FIXED. `PayVouchFacade` fingerprinted `intent.ToCanonicalJson()` which
  includes the generated `intentId`; every HTTP resubmit mismatched. Now uses
  `IdempotencyFingerprint.ForIntent` covering only money-relevant fields (amount, currency, payer,
  payee, purpose, methods, tenant, op, idemKey). Regression test added.
- **action_expired** — IMPLEMENTED. `OutcomeResolver` moves ACTION_REQUIRED → UNKNOWN when the intent's
  `expires_at` has passed and status is inconclusive (expiry is not proof of non-payment). Regression test added.
- **Duplicate reference** — PROBED. Second initialize with same reference → HTTP 400
  `code=duplicate_reference`. Profile updated (concurrent case noted as untested).
- **Ephemeral tunnels** — documented limitation; production needs stable endpoint. App + tunnels shut down.
- Tests: 401 passed, 0 failed.

## Not done / outstanding

- `status_consistency_delay`, `webhook_signed_timestamp`, `webhook_redelivery`, `refund`, `rate_limits`
  facts still `unverified` (require longer observation windows / refund probing).
- Truly concurrent same-reference initialize not probed.
- `action_expired` uses `payment_intent.expires_at`; the charge endpoint does not yet set an intent
  expiry, so ACTION_REQUIRED ops without expiry stay until resolved (conservative, safe).

## PV-36 ML-DSA hybrid signatures (same day)

- Runtime probe: .NET 10 BCL `System.Security.Cryptography.MLDsa` works on this machine
  (ML-DSA-65: pub=1952B, priv=4032B, sig=3309B, verify OK). No BouncyCastle dependency needed.
- New `src/PayVouch.Core/Pq/HybridSigner.cs` (`HybridKeyPair`):
  - Hybrid = ECDSA P-256 (classical, IEEE P1363) + ML-DSA-65 (FIPS 204) — both must verify
  - Algorithm id `hybrid-ecdsa-p256-mldsa65-v1`; versioned public/private key encodings
  - `ExportPrivateKey` documented as caller-protects (no encryption here)
- `PqReadiness` HMAC placeholder REMOVED (CreateHybridSignature/VerifyHybridSignature deleted);
  inventory updated to honest library names; Measure() uses real FIPS 204 sizes.
- Tests rewritten: roundtrip, tampered message, tampered signature, wrong key, private-key
  export/import roundtrip, exact 3309-byte ML-DSA-65 signature size. 405 tests pass.
- PV-36 COMPLETED (second pass):
  - NIST official vectors: 15 ML-DSA-65 external-pure ACVP sigVer vectors (tgId=3) downloaded to
    conformance/nist-vectors/ and verified via BCL MLDsa.VerifyData with vector context. PASS.
    (BCL exposes context as 3rd parameter; internal VerifyMu is PlatformNotSupported on Windows.)
  - Private-key encryption-at-rest: HybridKeyVault (AES-256-GCM, versioned envelope, KEK supplied by caller).
  - ML-KEM-768: KemKeyPair (encapsulate/decapsulate, export/import). BCL ML-KEM is evaluation-only
    (SYSLIB5006) — isolated in one file with documented re-validation requirement.
  - Tests: 410 passed, 0 failed.
- PV-51 COMPLETED (third pass):
  - Privy policy probe: GET /v1/policies → empty; wallet policy_ids=[] — UNCONFIGURED.
    PayVouch-side PolicySatisfied is the only enforcement today.
  - Privy webhook verifier: PrivyWebhookVerifier (Svix/HMAC-SHA256, constant-time, 300s tolerance).
    6 tests pass. Signing secret requires dashboard config (PRIVY_WEBHOOK_SIGNING_SECRET).
  - Privy architecture researched: SSS key sharding + AWS Nitro TEE, NOT classic TSS/MPC.
    Key quorums (2-of-3, 3-of-5) available but need privy-authorization-signature (not implemented).
  - Production custodian decision doc: docs/delivery/decisions/custody-production-provider.md (OPEN).
  - Paystack Terminal client: PaystackTerminalClient (paymentrequest → presence → push → event status).
    5 tests pass. NOT live-tested (no physical terminal). Profile: conformance/provider-profiles/paystack-terminal/profile.md.
  - Tests: 429 passed, 0 failed.
- PV-51 quorum co-signing LIVE VERIFIED (fourth pass):
  - Privy webhook endpoint live: signed test events → HTTP 200 (signature verified).
  - Key quorum `ufjchzkjeura1wn2tyta4mxp` (owner "payvouch-server-signer") + wallet
    `bfp7jdyw1qc4nui3l3rawa75` configured in Privy Dashboard.
  - `PrivyAuthorizationSigner` (P-256/SHA256 DER, RFC 8785 canonical payload) implemented;
    `PRIVY_AUTH_PRIVATE_KEY_PKCS8` in .env. Sandbox_sign_probe PASSED with quorum signature.
  - PaystackTerminalSimulator added to PayVouch.Testing (fake terminal API, no hardware);
    5 end-to-end tests pass (create→presence→push→confirm, auto/manual pay, offline, bad ref).
  - Tests: 440 passed, 0 failed.
- No FIPS 140-3 certification claimed: FIPS 204/203 are algorithm standards; the BCL module is not
  FIPS 140-3 certified, and ML-KEM BCL API is evaluation-only.

## New risks

- Tunnel URL is ephemeral; Paystack dashboard webhook URL must be updated each session.
- `abandoned`-vs-`failed` semantics need a completed-payment probe to confirm mapping.
- SampleShop generates a random tenant id per run unless `PayVouch__TenantId` is set;
  tenant row must exist in DB before first charge (FK constraint).
