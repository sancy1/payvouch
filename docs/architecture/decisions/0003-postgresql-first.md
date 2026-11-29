# ADR-0003: PostgreSQL first, behind a storage interface
Status: accepted
Context: D7. The library needs durable, transactional storage; the application owns its database.
Decision: PostgreSQL is the first and reference storage; all access goes through a storage port so other databases can be added later. Migrations are a single shared SQL set.
Consequences: integration tests run against real PostgreSQL in Docker; no in-memory substitute for integration tests.
