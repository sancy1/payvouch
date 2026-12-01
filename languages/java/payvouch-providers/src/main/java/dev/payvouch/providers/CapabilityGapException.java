package dev.payvouch.providers;

/** Thrown when a provider does not declare a capability (void, dispute, refund). */
public class CapabilityGapException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public CapabilityGapException(String capability, String provider) {
        super("provider '" + provider + "' does not declare capability '" + capability + "'");
    }
}
