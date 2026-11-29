# ADR-0009: Evidence hash chain with external checkpoints
Status: accepted
Context: PV-46. A hash chain alone cannot detect total replacement.
Decision: operation_event gains prev_hash/entry_hash in a Phase 2 migration; periodic signed checkpoints are anchored outside the database. Receipts (IN-03) are signed subsets verifiable offline.
Consequences: edit/delete/reorder and whole-chain replacement are both detectable.
