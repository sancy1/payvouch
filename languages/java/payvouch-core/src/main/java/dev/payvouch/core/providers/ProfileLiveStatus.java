package dev.payvouch.core.providers;

/** Live profile status. Expired or drifted facts become unsafe. */
public enum ProfileLiveStatus { LIVE, EXPIRED, DRIFTED, UNVERIFIED }
