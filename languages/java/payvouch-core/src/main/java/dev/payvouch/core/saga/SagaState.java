package dev.payvouch.core.saga;

/** Saga state. Ends balanced or parked. */
public enum SagaState { RUNNING, PAUSED, BALANCED, PARKED, FAILED }
