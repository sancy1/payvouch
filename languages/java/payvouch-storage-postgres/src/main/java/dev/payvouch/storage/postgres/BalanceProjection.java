package dev.payvouch.storage.postgres;

/** Balance projection: settled, pending, reserved. available = settled - pending - reserved. */
public record BalanceProjection(long settled, long pending, long reserved) {
    public long available() {
        return settled - pending - reserved;
    }
}
