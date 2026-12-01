package dev.payvouch.core.iso20022;

/** ISO 20022 validator: checks required fields per corridor. */
public final class Iso20022Validator {
    private Iso20022Validator() { }

    /** Validates a message for a corridor. Returns error or null. */
    public static String validate(Iso20022Message message, String corridor) {
        if (message.messageId() == null || message.messageId().isEmpty()) return "message id required";
        if (message.endToEndId() == null || message.endToEndId().isEmpty()) return "end-to-end id required";
        if (message.amountMinor() <= 0) return "amount must be positive";
        if (message.currency() == null || message.currency().isEmpty()) return "currency required";
        if (message.debtorName() == null || message.debtorName().isEmpty()) return "debtor name required";
        if (message.creditorName() == null || message.creditorName().isEmpty()) return "creditor name required";
        if (message.debtorAccount() == null || message.debtorAccount().isEmpty()) return "debtor account required";
        if (message.creditorAccount() == null || message.creditorAccount().isEmpty()) return "creditor account required";
        // Corridor-specific: SEPA requires IBAN.
        if ("SEPA".equals(corridor)
                && !message.creditorAccount().startsWith("DE")
                && message.creditorAccount().length() < 15)
            return "SEPA requires valid IBAN";
        return null;
    }
}
