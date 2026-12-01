package dev.payvouch.storage.postgres;

/** Kind of idempotency reservation result. */
public enum ReservationKind { Created, Replay, Mismatch }
