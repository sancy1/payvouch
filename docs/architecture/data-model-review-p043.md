# P0.4-S3 review: Phase 1 data model vs permit, ledger, evidence outlines

Date: 2026-11-28. Reviewer: Cascade (AI assistant); owner review pending.

Reviewed `database/design/data-model.sql` against specification/{permit,ledger,evidence}.md.

## Findings

| Outline need | Phase 1 schema | Verdict |
|---|---|---|
| Permit: single-use, bound, expiring | `execution_permit` table present (marked "Added in Phase 2") with partial unique index `one_open_permit` | OK — table exists in the design sketch; Phase 2 migration creates it |
| Permit: consumption + new attempt in one transaction | `attempt` table with fencing token and lease; consumption transaction designed in P2.2-S1 | OK — no schema change needed |
| Ledger: append-only journal | No journal tables yet | OK — Phase 2 migrations add them; runtime role grants already deny UPDATE on event/intent tables |
| Evidence: hash chain on events | `operation_event` has seq, event_type, schema_version, occurred_at, recorded_at, redacted_payload — **no prev_hash/entry_hash** | OK with note: Phase 2 migration adds the two columns; existing rows get a genesis hash. No Phase 1 change required |
| Evidence: external checkpoint | Not in schema (by design — anchoring is outside the database) | OK |
| Tenant in every key | All tables carry tenant_id in PK/FK | OK |

## Conclusion

The Phase 1 data model does not block Phase 2. Two additive changes are scheduled for Phase 2 migrations: journal tables and evidence hash-chain columns. No Phase 1 table needs alteration.
