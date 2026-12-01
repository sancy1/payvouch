package dev.payvouch.core.iso20022;

/** ISO 20022 payment intent message (PV-25). */
public record Iso20022Message(
        String messageId,
        String endToEndId,
        long amountMinor,
        String currency,
        String debtorName,
        String creditorName,
        String debtorAccount,
        String creditorAccount,
        String remittanceInfo) {

    public Iso20022Message(String messageId, String endToEndId, long amountMinor, String currency,
                           String debtorName, String creditorName, String debtorAccount,
                           String creditorAccount) {
        this(messageId, endToEndId, amountMinor, currency, debtorName, creditorName,
                debtorAccount, creditorAccount, null);
    }
}
