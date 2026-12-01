package dev.payvouch.core.methods;

/**
 * Payment method families (PV-23). Models cards, wallets, bank transfer, direct debit,
 * instant rails, bank redirect, mobile money, USSD, QR and vouchers with their own inputs,
 * timings and failure modes. Validates inputs per family.
 */
public final class MethodFamilyValidator {
    private MethodFamilyValidator() { }

    /** Validates a payment method request for its family. Returns error or null. */
    public static String validate(PaymentMethodRequest request) {
        return switch (request.family()) {
            case CARD -> validateCard(request);
            case BANK_TRANSFER -> validateBankTransfer(request);
            case USSD -> validateUssd(request);
            case WALLET -> validateWallet(request);
            case BANK_REDIRECT -> validateBankRedirect(request);
            case MOBILE_MONEY -> validateMobileMoney(request);
            case DIRECT_DEBIT -> validateDirectDebit(request);
            case INSTANT_RAIL -> validateInstantRail(request);
            case QR -> validateQr(request);
            case VOUCHER -> validateVoucher(request);
        };
    }

    private static String validateCard(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "card token reference required" : null;
    }

    private static String validateBankTransfer(PaymentMethodRequest r) {
        return r.accountNumber() == null || r.accountNumber().isEmpty() ? "account number required" : null;
    }

    private static String validateUssd(PaymentMethodRequest r) {
        return r.network() == null || r.network().isEmpty() ? "USSD network required" : null;
    }

    private static String validateWallet(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "wallet reference required" : null;
    }

    private static String validateBankRedirect(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "bank reference required" : null;
    }

    private static String validateMobileMoney(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "mobile money reference required" : null;
    }

    private static String validateDirectDebit(PaymentMethodRequest r) {
        return r.accountNumber() == null || r.accountNumber().isEmpty() ? "account number required" : null;
    }

    private static String validateInstantRail(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "instant rail reference required" : null;
    }

    private static String validateQr(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "QR payload required" : null;
    }

    private static String validateVoucher(PaymentMethodRequest r) {
        return r.reference() == null || r.reference().isEmpty() ? "voucher code required" : null;
    }
}
