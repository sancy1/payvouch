# Execution Permit — full detail (IN-01)

Status: full detail for P2.1-S1. Language-neutral. Supersedes the P0.4-S3 outline.

## Idea

A second attempt at a money movement is impossible without a single-use permit, issued only when recorded evidence shows the earlier attempt cannot succeed.

## Evidence rules (per provider profile)

A permit may be issued only when one of these is recorded:

1. Confirmed rejection by the provider.
2. Proven never dispatched (crash before send, fencing proof).
3. Confirmed cancellation/void.
4. Conclusive absence — **only** when the provider's reviewed profile says when "not found" is final. Unverified profile → no permit, ever.

## Binding

A permit binds to: operation, intent digest, amount, currency, provider, expiry. Any change voids it.

## Consumption

- At most one unconsumed permit per operation (partial unique index).
- Consumption and the new attempt row commit in **one transaction**.
- A permit is single-use: consumed, expired or revoked permits never dispatch.
- Crash between consume and dispatch → the attempt is Unknown, never retried without a new permit.

## Issuance

- Issuance requires a recorded evidence reference (the proof that the earlier attempt cannot succeed).
- Issuance is audited (append-only audit event).
- An unverified provider profile yields no permit, ever.

## Test vectors

- V-PM-1: permit issued after confirmed rejection; consumed once; second consume rejected.
- V-PM-2: permit with mismatched intent digest is rejected.
- V-PM-3: expired permit is rejected.
- V-PM-4: unverified profile → no permit issued.
- V-PM-5: 100 concurrent consume attempts → exactly one succeeds.
