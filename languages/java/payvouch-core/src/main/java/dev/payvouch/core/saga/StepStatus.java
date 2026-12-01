package dev.payvouch.core.saga;

/** Step status. Unknown pauses the saga; never compensated. */
public enum StepStatus { PENDING, RUNNING, SUCCEEDED, FAILED, UNKNOWN, COMPENSATED }
