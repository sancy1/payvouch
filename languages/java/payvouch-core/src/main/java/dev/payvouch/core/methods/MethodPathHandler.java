package dev.payvouch.core.methods;

/**
 * Handles delayed, abandoned, wrong-amount and returned paths per family.
 */
public final class MethodPathHandler {
    private MethodPathHandler() { }

    /** Determines the path outcome for a family given provider status. */
    public static PathOutcome classify(PaymentMethodFamily family, String providerStatus,
                                       Long expectedAmount, Long actualAmount) {
        if (actualAmount != null && expectedAmount != null && !actualAmount.equals(expectedAmount))
            return PathOutcome.WRONG_AMOUNT;
        return switch (providerStatus) {
            case "accepted", "succeeded" -> PathOutcome.SUCCEEDED;
            case "pending", "processing" -> PathOutcome.DELAYED;
            case "abandoned", "expired" -> PathOutcome.ABANDONED;
            case "returned", "reversed" -> PathOutcome.RETURNED;
            case "rejected", "failed" -> PathOutcome.FAILED;
            default -> PathOutcome.DELAYED;
        };
    }
}
