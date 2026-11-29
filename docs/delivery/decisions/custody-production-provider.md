# Production custody provider decision

Status: DECIDED 2026-11-29 — **Privy** selected for production custody.
Rationale: Fireblocks requires a corporate email (unavailable to solo developer);
Privy account was successfully opened and sandbox signing verified end-to-end.

## Pre-production hardening required (before real funds)

1. Configure Privy policies in Dashboard (currently empty — single signer).
2. Implement 2-of-2 key quorum with server authorization key
   (`privy-authorization-signature` header) — minimum viable co-signing.
3. Set `PRIVY_WEBHOOK_SIGNING_SECRET` and wire webhook receiver.
4. Re-evaluate Turnkey/Fireblocks when company is registered.

## Options evaluated

| Provider | Model | C# SDK | Self-service signup | Notes |
|---|---|---|---|---|
| **Privy** | SSS key sharding + AWS Nitro TEE; key quorums (2-of-3, 3-of-5) with server co-signers | No (REST only) | Yes (done) | Sandbox working. Not classic TSS/MPC. Quorum co-signing needs `privy-authorization-signature` (not yet implemented). |
| **Fireblocks** | MPC/TSS, enterprise custody | No (REST only) | No — corporate email required; solo developer blocked | Production-grade but inaccessible without a company. |
| **Turnkey** | TSS/MPC, non-custodial | No (REST + TS SDK) | Yes | Strong candidate; needs evaluation. |
| **Portal/Cobo/Hexagate** | MPC custody | Varies | Varies | Not evaluated. |

## What PayVouch needs from a custodian

1. API-driven signing (no manual dashboard steps per transaction)
2. Policy/approval enforcement (amount limits, whitelists, multi-party approval)
3. Audit trail of signing requests
4. Webhook or polling for async confirmation
5. No private key export (or export only under quorum)
6. Reasonable pricing for a Nigerian startup

## Current state

- Privy sandbox adapter works end-to-end (signed Sepolia tx, 2026-11-29).
- Privy policy engine UNCONFIGURED (empty policies, single signer).
- Privy webhook verifier implemented (Svix/HMAC); signing secret not yet set.
- Privy quorum co-signing NOT implemented (needs server auth key + signature header).

## Decision (resolved 2026-11-29)

**Privy selected.** Fireblocks inaccessible (corporate email required). Privy sandbox
verified end-to-end. Hardening steps above must complete before real funds move.
