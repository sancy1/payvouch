# PayVouch.Providers.Privy

Privy custody adapter for PayVouch (PV-51, ADR-016).

## Contents

- `PrivyCustodyProvider` — `ICustodyProvider` implementation; signs Ethereum transactions via Privy `eth_signTransaction`
- `PrivyAuthorizationSigner` — ECDSA P-256/SHA256 authorization signatures for key quorums (`privy-authorization-signature` header)
- `CanonicalJson` — RFC 8785 JSON canonicalization for signature payloads
- `PrivyWebhookVerifier` — Svix (Standard Webhooks) signature verification for Privy webhooks
- `PrivyOptions` — configuration from environment variables

## Usage

```csharp
var options = PrivyOptions.FromEnvironment(); // PRIVY_APP_ID, PRIVY_APP_SECRET, PRIVY_WALLET_ID
var signers = PrivyAuthorizationSigner.FromEnvironment(); // PRIVY_AUTH_PRIVATE_KEY_PKCS8 (optional, quorum)
var provider = new PrivyCustodyProvider(options, authorizationSigners: signers);
var result = await provider.SignAsync(signingRequest, ct);
```

## Security notes

- The library never holds wallet private keys — Privy holds key material.
- Authorization private keys (P-256) are loaded from env vars only, never code.
- Webhook verification uses raw bytes + constant-time comparison + timestamp tolerance.

## Status

Pre-1.0. Sandbox-verified (Sepolia signing + quorum co-signing + webhook signature verification, 2026-11-29). Production custodian decision: Privy selected.
