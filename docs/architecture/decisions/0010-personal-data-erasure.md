# ADR-0010: Personal data minimisation against append-only records
Status: accepted
Context: Risk R8. Append-only history conflicts with privacy erasure duties.
Decision: Personal data is kept out of append-only records or in separately erasable columns/tables; erasure is a recorded tombstone event, not a delete of history. Legal review in P0.5.
Consequences: receipts and logs carry salted hashes, not raw personal data.
