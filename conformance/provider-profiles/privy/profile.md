# Privy provider profile (PV-51 custody signing, development/sandbox)

Decision: ADR-016 — Privy selected as DEVELOPMENT/SANDBOX custody provider only.
Not a production custodian. Production selection remains open (Phase 6).

## Access

- Developer portal: https://docs.privy.io
- API base: https://api.privy.io
- Auth: HTTP Basic `base64(app_id:app_secret)` + `privy-app-id` header
- Credentials: `PRIVY_APP_ID`, `PRIVY_APP_SECRET`, `PRIVY_WALLET_ID` env vars (never committed)
- Sandbox wallet: `payvouch-custody-dev` (Ethereum, address 0x60F…D903), created 2026-11-29

## Capabilities (documented)

| Capability | Status | Evidence |
|---|---|---|
| Server wallet creation (self-service) | established | Dashboard, 2026-11-29 |
| `eth_signTransaction` (Ethereum) | established | https://docs.privy.io/api-reference/wallets/ethereum/eth-sign-transaction (read 2026-11-29) |
| `signTransaction` (Solana) | established | https://docs.privy.io/api-reference/wallets/solana/sign-transaction (read 2026-11-29) |
| `signAndSendTransaction` (Solana) | established | https://docs.privy.io/api-reference/wallets/solana/sign-and-send-transaction (read 2026-11-29) |
| Synchronous RPC endpoint | established | docs: "synchronous endpoint; success = broadcasted" |
| Idempotency on errors | documented | 4xx/5xx cached and replayed for same key; new key to retry |
| Webhooks for transactions | documented | transaction webhook payloads include reference_id |
| Policy engine / approval rules | probed 2026-11-29 | `GET /v1/policies` → empty; wallet `policy_ids: []`, `additional_signers: []` — UNCONFIGURED. Any request with valid app credentials signs immediately. PayVouch's own `CustodyAdapter.PolicySatisfied` check is the only enforcement today. |
| MPC / threshold signing depth | documented | See "Architecture" below. Not classic TSS/MPC. |
| FIPS certification | unverified | no claim made |

## Live probe evidence (2026-11-29)

- `PrivySandboxProbeTests.Sandbox_sign_probe` PASSED against real sandbox:
  POST /v1/wallets/{wallet_id}/rpc with `eth_signTransaction` on Sepolia (chain_id 11155111)
  returned a signed RLP transaction. Auth (Basic + privy-app-id) accepted.
- Content-Type must be exactly `application/json` (charset suffix rejected with HTTP 415).

## Architecture (researched 2026-11-29)

Source: https://docs.privy.io/security/wallet-infrastructure/architecture and
https://blog.privy.io/blog/embedded-wallet-architecture-breakdown

- **Not classic TSS/MPC.** Privy uses Shamir's Secret Sharing (SSS) key sharding +
  Trusted Execution Environments (AWS Nitro Enclaves), NOT threshold signature schemes.
  Privy's own blog states they chose SSS over TSS.
- **2-of-2 share model**: enclave share (TEE-only) + auth share (Privy-held, requires app
  credentials). Both required to temporarily reconstruct the key inside the enclave.
  Neither share alone reveals the key.
- **Key quorums available**: 2-of-3, 3-of-5 etc. with server authorization keys (P-256)
  as co-signers — enforced at key layer. Requires `privy-authorization-signature` header.
- **Quorum signing IMPLEMENTED 2026-11-29**: `PrivyAuthorizationSigner` (ECDSA P-256/SHA256,
  DER, base64) over RFC 8785-canonicalized payload `{version:1, method, url, body, headers}`.
  `CanonicalJson` implements RFC 8785 subset. `PrivyCustodyProvider` accepts optional
  signers and sends comma-delimited signatures. Env loader: `PRIVY_AUTH_PRIVATE_KEY_PKCS8`
  (comma-separated base64 PKCS8 keys). 6 tests pass. NOT yet live-tested — requires
  authorization key + key quorum created in Privy Dashboard and wallet owner set to quorum.
- **Implication for PayVouch**: Privy can provide quorum-based co-signing, but our current
  adapter uses single-signer server wallets. Production custody decision must weigh this.

## Webhook verification (implemented 2026-11-29)

- Privy webhooks use Svix (Standard Webhooks). `PrivyWebhookVerifier` implements manual
  HMAC-SHA256 verification: `base64(HMAC(key=base64decode(secret after "whsec_"),
  msg="{svix-id}.{svix-timestamp}.{rawBody}"))`, constant-time compare, 300s timestamp tolerance.
- 6 tests pass (valid, tampered body, wrong secret, stale timestamp, multi-sig, missing headers).
- Webhook signing secret configured in Privy Dashboard → Webhooks; stored as
  `PRIVY_WEBHOOK_SIGNING_SECRET` env var.
- LIVE VERIFIED 2026-11-29: endpoint `POST /payvouch/webhooks/privy` received multiple
  Privy-signed test events via Cloudflare quick tunnel; all returned HTTP 200
  (signature verification passed). Unsigned requests correctly rejected with 400.

## Limitations

- No official C# SDK; REST API used directly (same approach as Fireblocks would require).
- `ICustodyProvider.SignAsync` is synchronous; Privy RPC is synchronous for signing, so the
  mapping is direct. Asynchronous transaction confirmation is out of scope for PV-51 adapter.
- Transport errors are returned as `transport_error` (UNKNOWN semantics); callers must not
  treat them as rejection.
- Policy/approval configuration in Privy Dashboard not yet probed.
