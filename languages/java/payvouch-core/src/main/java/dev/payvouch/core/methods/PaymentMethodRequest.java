package dev.payvouch.core.methods;

/** Typed payment method request. Inputs validated per family. */
public record PaymentMethodRequest(PaymentMethodFamily family, String reference, String accountNumber, String network) {

    public PaymentMethodRequest(PaymentMethodFamily family) {
        this(family, null, null, null);
    }
}
