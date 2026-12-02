package dev.payvouch.core.pipeline;

/** Thrown when a pre-dispatch check refuses the payment. */
public final class PreflightRejectedException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String check;
    private final String reason;

    public PreflightRejectedException(String check, String reason) {
        super("preflight rejected by " + check + ": " + reason);
        this.check = check;
        this.reason = reason;
    }

    /** Short check identifier (e.g. "risk", "screening", "policy"). */
    public String check() { return check; }

    /** Human-readable refusal reason. */
    public String reason() { return reason; }
}
