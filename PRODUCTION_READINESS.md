# PayVouch — Production Readiness Assessment

Date: 2026-11-29 · Status: **NOT production-ready for live money — sandbox-verified only**

This document states honestly what PayVouch can do today, the evidence behind it, and exactly
what remains before it should move real funds in production. Nothing here is a guarantee;
every claim links to code, tests, or recorded evidence.

---

## Part 1 — Why it CAN be used (with evidence)

### 1.1 Core payment invariants are implemented and tested (444 tests, 0 failures)

| Invariant | Implementation | Evidence |
|---|---|---|
| Money is exact integer minor units + currency, never float | `PayVouch.Core/Money/Money.cs` — `long` + ISO 4217, checked arithmetic, largest-remainder allocation | `MoneyTests`, `AllocationTests` |
| One operation identity per logical money movement, stored before provider call | `IdempotencyStore`, `OperationStore`, `ExecutionEngine` | `IdempotencyTests`, `ExecutionEngineTests`, `CrashRecoveryTests` |
| Timeout/lost connection = Unknown, never failure | `OutcomeResolver`, dispatch states | `OutcomeResolverTests`, `CrashRecoveryTests` |
| No second attempt without proof + single-use permit | `Permit`, `PermitPolicy` (Phase 2 gate) | `PermitTests`, `Phase2GateTests` |
| Tenant ID in every key and query | All `NpgsqlCommand` queries filter `tenant_id=@t` | `CrossTenantTests`, code review |
| Webhooks verified on raw bytes before parsing; provider confirmed before money state changes | `WebhookInbox.ReceiveAsync` / `ProcessAsync` | `WebhookInboxTests` |
| Ledger and evidence append-only | `Ledger`, `EvidenceLog` | `LedgerTests`, `EvidenceLogTests` |
| No card number/CVV/PIN accepted, stored or logged | `PaymentIntent.ScreenForSensitiveData`, `LogRedactor`, `SecretGuard` | `SecurityTests` |
| No home-made crypto | CSPRNG (`RandomNumberGenerator`), HMAC-SHA256/512, ECDSA P-256 via BCL | `SecurityTests`, `PrivyAuthorizationSignerTests` |

### 1.2 Real provider integrations — live-verified in sandbox

- **Paystack** (2026-11-29): initialize → verify → webhook signature (HMAC-SHA512,
  constant-time) → status resolution. Sandbox evidence:
  `docs/delivery/evidence/paystack-sandbox-2026-11-29.md`.
- **Privy custody** (2026-11-29): `eth_signTransaction` signing on Sepolia **with quorum
  co-signing** (key quorum `ufjchzkjeura1wn2tyta4mxp`, wallet `bfp7jdyw1qc4nui3l3rawa75`)
  — two-party control verified live. Svix webhook signature verification live (HTTP 200
  on signed test events). Architecture: SSS key sharding + AWS Nitro TEE (researched,
  documented in `conformance/provider-profiles/privy/profile.md`).
- **Paystack Terminal**: `PaystackTerminalClient` (paymentrequest → presence → push →
  event status) + `PaystackTerminalSimulator` for hardware-free development. 5
  end-to-end tests pass.

### 1.3 HTTP surface hardened (security audit 2026-11-29, all findings fixed)

- Optional API-key auth on charge/status (`X-PayVouch-Key`, constant-time compare)
- Rate limiting (60 req/min fixed window) on all PayVouch endpoints
- Webhook body-size cap (64 KB) on both generic and Privy webhook endpoints
- Webhook `providerId` validated against configured profile
- Non-positive amounts rejected at intent creation
- `PayVouchSecurityMiddleware` available: CSP, nosniff, frame-deny, velocity limit, body cap
- Full audit report findings F1–F6 remediated; 444 tests green

### 1.4 Supply chain and packaging

- 8 NuGet packages build cleanly (`dotnet pack` verified, v0.1.0)
- Central package management (`Directory.Packages.props`), deterministic builds
- CI workflow: test → pack → publish on `dotnet-v*` tags (`.github/workflows/dotnet.yml`)
- `.gitleaks.toml` present; `.env` gitignored; secrets never in code

### 1.5 Honest limitations already designed-in

- "Unknown" is a first-class outcome — the system never guesses payment state
- Provider profiles gate retry/failover on *reviewed, probed* facts only
- No unsafe mode exists in the facade: no refund/retry/state-setter methods exposed

---

## Part 2 — What is LEFT before production (the gap list)

### Tier 1 — Must do before ANY live money

| # | Gap | Why it matters | Effort |
|---|---|---|---|
| 1 | **Live-key verification** | All Paystack testing used `sk_test_*`. Live keys, live settlement, live webhook signatures are unverified. | 1 live transaction + webhook check |
| 2 | **Privy mainnet wallet** | Signing verified on Sepolia testnet only. Mainnet wallet + production app credentials needed. | Dashboard config + 1 signed tx |
| 3 | **Privy webhook → operation correlation** | Webhooks verify signatures but do not yet resolve to operations (code comment: "future work"). Custody events won't update operation state. | ~1 sprint |
| 4 | **Refund / capture / void flows** | Phase 1 implements charge + status only. Real merchants need refunds and dispute handling. | Per provider profile |
| 5 | **Authentication enforced by host** | `PayVouch:ApiKey` is opt-in. Every deployment MUST set it and place endpoints behind TLS + host auth. | Config + docs |
| 6 | **Secrets management** | `.env` is dev-only. Production needs a secrets manager (Azure Key Vault, AWS SM, etc.), rotation policy, no secrets in CI logs. | Infra task |

### Tier 2 — Should do before scaling

| # | Gap | Why it matters |
|---|---|---|
| 7 | **Load / soak testing** | No evidence of behaviour under concurrent charges, webhook bursts, or DB failover. |
| 8 | **Monitoring & alerting** | No metrics, dashboards, or alert rules defined for stuck UNKNOWN operations, webhook dead-letters, provider error rates. |
| 9 | **Disaster recovery drill** | Backup/restore of PostgreSQL (operations, idempotency, ledger, webhook inbox) untested. |
| 10 | **Multi-tenant hardening** | Phase 1 is single-tenant per deployment. Multi-tenant needs per-request tenant resolution + isolation tests at scale. |
| 11 | **Dependency CVE scanning** | Dependabot config exists; no recorded scan results. Run SCA before release. |
| 12 | **Penetration test / external review** | Internal audit done; no independent review. Required for payment systems handling real money. |

### Tier 3 — Compliance & operations

| # | Gap | Why it matters |
|---|---|---|
| 13 | **PCI DSS scope decision** | Using hosted checkout (Paystack) keeps card data off your servers — document SAQ-A eligibility; never handle PAN directly. |
| 14 | **NDPR/GDPR data mapping** | Payer/payee refs, ledger records — define retention, deletion, and export policy. |
| 15 | **Incident response runbook** | No documented procedure for stuck operations, provider outage, suspected fraud, key compromise. |
| 16 | **Provider contract drift monitoring** | Paystack/Privy API changes could break adapters; profiles have `ExpiresAt`/`Drifted` fields — wire alerts. |
| 17 | **Terminal hardware validation** | Paystack Terminal tested against simulator only; real device (PAX/A920 etc.) untested. |

---

## Part 3 — Production readiness checklist

```
[ ] Live Paystack transaction succeeds end-to-end (charge → webhook → ledger)
[ ] Live Paystack webhook signature verified in production
[ ] Privy mainnet wallet signs + quorum co-signs a real transaction
[ ] Privy webhook events resolve to operations
[ ] Refund flow tested live (full and partial)
[ ] PayVouch:ApiKey set; endpoints behind TLS; host auth in place
[ ] Secrets in managed store; rotation policy documented
[ ] Load test: N concurrent charges, webhook burst, DB failover — results recorded
[ ] Monitoring: alerts on UNKNOWN ops > threshold, DEAD webhooks, provider 5xx rate
[ ] DR drill: restore from backup, verify ledger integrity
[ ] SCA scan clean; actions pinned to SHAs
[ ] External security review completed
[ ] PCI SAQ-A scope documented; no PAN/CVV anywhere in logs/storage
[ ] Incident runbook written and rehearsed
[ ] Terminal device tested with real hardware (if POS needed)
```

**Current status: 0 of 16 checked.** The library is a strong *foundation* — the hard
invariants are built and tested — but "production-ready" is a claim that requires the
evidence above, not before.

---

## Part 4 — What you CAN do today with v0.1.0

- Integrate PayVouch into your payment app against **Paystack sandbox** — full flow works
- Develop **terminal/POS features** with `PaystackTerminalSimulator` — no hardware needed
- Test **custody signing** with Privy sandbox + quorum — real cryptography, testnet only
- Build and test your **entire checkout, webhook, and reconciliation logic** — swap to live
  keys later without code changes (adapter pattern)
- Publish the NuGet packages for your team/clients to integrate against
