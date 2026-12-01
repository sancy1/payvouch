package dev.payvouch.core.money;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Exact money: signed 64-bit integer minor units plus an ISO 4217 currency.
 * Never floating point. Arithmetic is checked; allocation uses largest remainder.
 */
public final class Money implements Comparable<Money> {
    private final long minorUnits;
    private final Currency currency;

    public Money(long minorUnits, Currency currency) {
        this.minorUnits = minorUnits;
        this.currency = currency;
    }

    public long minorUnits() { return minorUnits; }
    public Currency currency() { return currency; }

    public static Money of(long minorUnits, String currencyCode) {
        return new Money(minorUnits, Currency.fromCode(currencyCode));
    }

    public Money add(Money other) {
        ensureSameCurrency(other);
        return new Money(Math.addExact(minorUnits, other.minorUnits), currency);
    }

    public Money subtract(Money other) {
        ensureSameCurrency(other);
        return new Money(Math.subtractExact(minorUnits, other.minorUnits), currency);
    }

    public Money multiply(int factor) {
        return new Money(Math.multiplyExact(minorUnits, factor), currency);
    }

    @Override
    public int compareTo(Money other) {
        ensureSameCurrency(other);
        return Long.compare(minorUnits, other.minorUnits);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Money other && minorUnits == other.minorUnits && currency.equals(other.currency);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(minorUnits) * 31 + currency.hashCode();
    }

    @Override
    public String toString() {
        return currency.code() + " " + formatMajor();
    }

    /** Major units with the currency's exponent decimals (presentation only; stored form is minor units). */
    public String formatMajor() {
        int exp = currency.exponent();
        boolean negative = minorUnits < 0;
        BigInteger abs = BigInteger.valueOf(negative ? -minorUnits : minorUnits);
        BigInteger pow = BigInteger.TEN.pow(exp);
        BigInteger major = abs.divide(pow);
        BigInteger frac = abs.remainder(pow);
        String fracStr = String.format("%0" + exp + "d", frac);
        return (negative ? "-" : "") + major + (exp > 0 ? "." + fracStr : "");
    }

    /**
     * Largest-remainder allocation: splits a non-negative amount into parts proportional to
     * positive integer weights. Parts always sum exactly to the amount; ties go to the earliest part.
     */
    public static List<Money> allocate(Money amount, List<Long> weights) {
        if (amount.minorUnits < 0) throw new IllegalArgumentException("Allocation requires a non-negative amount.");
        if (weights.isEmpty()) throw new IllegalArgumentException("At least one weight is required.");
        if (weights.stream().anyMatch(w -> w <= 0)) throw new IllegalArgumentException("Weights must be positive.");

        BigInteger totalWeight = weights.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
        BigInteger amountBig = BigInteger.valueOf(amount.minorUnits);
        long[] floors = new long[weights.size()];
        BigInteger[] remainders = new BigInteger[weights.size()];
        BigInteger assigned = BigInteger.ZERO;

        for (int i = 0; i < weights.size(); i++) {
            BigInteger numerator = amountBig.multiply(BigInteger.valueOf(weights.get(i)));
            BigInteger[] divRem = numerator.divideAndRemainder(totalWeight);
            floors[i] = divRem[0].longValueExact();
            remainders[i] = divRem[1];
            assigned = assigned.add(divRem[0]);
        }

        int leftover = amountBig.subtract(assigned).intValueExact();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < weights.size(); i++) order.add(i);
        order.sort((a, b) -> {
            int cmp = remainders[b].compareTo(remainders[a]);
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });
        for (int i = 0; i < leftover; i++) floors[order.get(i)] = Math.addExact(floors[order.get(i)], 1);

        List<Money> result = new ArrayList<>(weights.size());
        for (long f : floors) result.add(new Money(f, amount.currency));
        return result;
    }

    private void ensureSameCurrency(Money other) {
        if (!currency.equals(other.currency))
            throw new IllegalStateException("Currency mismatch: " + currency.code() + " vs " + other.currency.code() + ".");
    }
}
