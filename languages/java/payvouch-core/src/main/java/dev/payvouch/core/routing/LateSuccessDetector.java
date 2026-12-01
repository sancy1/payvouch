package dev.payvouch.core.routing;

/**
 * Late success detector. If the first provider later succeeds after failover,
 * the second charge must be voided or refunded.
 */
public final class LateSuccessDetector {
    private LateSuccessDetector() { }

    /**
     * Returns true if the first provider's late success requires a void/refund of the second.
     */
    public static boolean requiresVoidOrRefund(boolean firstProviderLateSuccess, boolean secondProviderSucceeded) {
        // Only when the first provider late-succeeds AND the second already succeeded.
        return firstProviderLateSuccess && secondProviderSucceeded;
    }
}
