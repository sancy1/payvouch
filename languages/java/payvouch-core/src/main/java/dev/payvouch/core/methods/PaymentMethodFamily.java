package dev.payvouch.core.methods;

/** Payment method families (PV-23). Ship only families with evidence. */
public enum PaymentMethodFamily {
    CARD, BANK_TRANSFER, USSD, WALLET, BANK_REDIRECT, MOBILE_MONEY, DIRECT_DEBIT, INSTANT_RAIL, QR, VOUCHER
}
