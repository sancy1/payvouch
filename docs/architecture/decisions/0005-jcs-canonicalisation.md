# ADR-0005: RFC 8785 canonical JSON and SHA-256 digests
Status: accepted
Context: P0.4-S1. Intent digests and idempotency fingerprints must be identical across five languages.
Decision: Canonical form = RFC 8785 (JCS) with amounts as strings; digest = lowercase hex SHA-256; canonVersion recorded; canonicalisation changes require a new version.
Consequences: vectors in conformance/vectors/intent-digest.json were produced by two independent implementations (Python hashlib, PowerShell SHA256) and must be reproduced by every language.
