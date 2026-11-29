# Fuse — full detail (PV-11)

Status: full detail for P2.1-S1. Language-neutral.

## Idea

A fuse is a circuit breaker that stops a provider or operation class from being called when error rates exceed a threshold, preventing retry storms and protecting the provider and the customer.

## States

- `closed` (normal), `open` (failing fast), `half_open` (probing).

## Rules

- A fuse is per `(tenant_id, provider_id, operation_class)`.
- Transition to `open` when the failure rate over a sliding window exceeds the threshold.
- While `open`, calls fail fast with `FUSE_OPEN` (no provider call, no money movement).
- After the cooldown, the fuse moves to `half_open`; a single probe call decides `closed` or back to `open`.
- A fuse never blocks a read (status, resolve); it blocks only writes (initiate, capture, refund).
- Fuse state is recorded in the evidence log (append-only).

## Test vectors

- V-FU-1: below threshold → closed, calls proceed.
- V-FU-2: above threshold → open, calls fail fast with FUSE_OPEN, no provider call.
- V-FU-3: after cooldown → half_open, probe succeeds → closed.
- V-FU-4: probe fails → open again.
- V-FU-5: reads are never blocked by an open fuse.
