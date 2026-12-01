package dev.payvouch.core.chain;

/** An on-chain transfer. */
public record OnChainTransfer(
        String txHash,
        String chain,
        String asset,
        String from,
        String to,
        long amountMinor,
        int confirmations,
        boolean reorged) {

    public OnChainTransfer(String txHash, String chain, String asset, String from, String to,
                           long amountMinor, int confirmations) {
        this(txHash, chain, asset, from, to, amountMinor, confirmations, false);
    }
}
