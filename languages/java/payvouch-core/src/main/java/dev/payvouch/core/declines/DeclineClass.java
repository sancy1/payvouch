package dev.payvouch.core.declines;

/** Decline classes (PV-12). Unknown is NOT a soft decline. */
public enum DeclineClass { HARD, SOFT, AUTHENTICATION_REQUIRED, UNKNOWN }
