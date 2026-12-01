package dev.payvouch.testing;

/** What the fake provider does with a call. */
public enum FakeBehaviour {
    Accept,
    Reject,
    Delay,
    LoseResponse,
    AcceptThenLoseResponse,
    NotFound,
    Redirect,
}
