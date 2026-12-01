package dev.payvouch.core.chain;

import java.util.List;

/**
 * On-chain verification and finality (PV-50). Verifies inclusion, recipient, asset
 * and amount, and applies network-specific finality, including reorganisation.
 * Verification only.
 */
public final class OnChainVerification {
    private OnChainVerification() { }

    /** Default allow-list. */
    public static List<ChainToken> defaultAllowList() {
        return List.of(
                new ChainToken("ethereum", "USDC", true),
                new ChainToken("ethereum", "USDT", true),
                new ChainToken("polygon", "USDC", true),
                new ChainToken("ethereum", "FAKE", false)); // look-alike asset
    }

    /** Default finality policies. */
    public static List<FinalityPolicy> defaultFinalityPolicies() {
        return List.of(
                new FinalityPolicy("ethereum", 12, true),
                new FinalityPolicy("polygon", 128, true));
    }

    /** Verifies a transfer: chain/token allowed, recipient matches, amount matches, finality met. */
    public static boolean verify(OnChainTransfer transfer, String expectedTo, long expectedAmountMinor) {
        return verify(transfer, expectedTo, expectedAmountMinor, defaultAllowList(), defaultFinalityPolicies());
    }

    public static boolean verify(OnChainTransfer transfer, String expectedTo, long expectedAmountMinor,
                                 List<ChainToken> allowList, List<FinalityPolicy> policies) {
        // Check allow-list.
        boolean allowed = allowList.stream()
                .anyMatch(c -> c.chain().equals(transfer.chain()) && c.asset().equals(transfer.asset()) && c.allowed());
        if (!allowed) return false;

        // Check recipient and amount.
        if (!transfer.to().equals(expectedTo)) return false;
        if (transfer.amountMinor() != expectedAmountMinor) return false;

        // Check finality.
        FinalityPolicy policy = policies.stream()
                .filter(p -> p.chain().equals(transfer.chain())).findFirst().orElse(null);
        if (policy == null) return false;
        if (transfer.confirmations() < policy.confirmationsRequired()) return false;

        // Check reorg.
        if (transfer.reorged()) return false;

        return true;
    }
}
