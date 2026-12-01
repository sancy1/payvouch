package dev.payvouch.core.providers;

import dev.payvouch.core.money.Money;

public record OperationResult(boolean success, ProviderError error) {

    public static OperationResult ok() {
        return new OperationResult(true, null);
    }

    public static OperationResult fail(ProviderError error) {
        return new OperationResult(false, error);
    }
}
