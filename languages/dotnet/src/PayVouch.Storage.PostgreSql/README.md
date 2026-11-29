# PayVouch.Storage.PostgreSql

PostgreSQL implementation of the PayVouch storage ports — intents, operations, idempotency, ledger, balances, budgets, permits, outbox, evidence and more. Applies `database/migrations` on startup.

## Install

```bash
dotnet add package PayVouch.Storage.PostgreSql
```

## What's inside

- `PostgresIntentStore`, `OperationStore`, `IdempotencyStore`, `LedgerStore`, `BalanceStore`, `PermitStore`, `OutboxRelay`, `EvidenceLog`, `InvariantVerifier` and the rest of the storage surface
- `PostgresMigrator` — ordered, checksum-verified migrations
- Every query carries the tenant ID; ledger and evidence are append-only

## Status

Developer preview `0.1.0`. Requires PostgreSQL 14+. 445 tests including real-Postgres constraint, concurrency and cross-tenant isolation suites.

## Links

- Repository: https://github.com/sancy1/payvouch
- Connection string via `PAYVOUCH_TEST_DB` in tests; configure your own in production
