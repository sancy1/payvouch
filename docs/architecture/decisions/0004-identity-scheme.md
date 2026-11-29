# ADR-0004: UUIDv7 internal IDs and pv- public references
Status: accepted
Context: P0.4-S1. Operations need time-ordered internal IDs and provider-safe public references.
Decision: `operationId` = UUIDv7; `publicRef` = `pv-` + 32 lowercase hex (128 bits). publicRef is not a security token; tenant checks always apply.
Consequences: publicRef fits provider reference charsets (verified against Paystack rules); database CHECK enforces the format.
