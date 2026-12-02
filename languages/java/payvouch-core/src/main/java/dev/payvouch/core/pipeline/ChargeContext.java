package dev.payvouch.core.pipeline;

import dev.payvouch.core.auth.AuthResult;
import dev.payvouch.core.auth.AuthorizationApproval;
import dev.payvouch.core.auth.AuthorizationBinding;
import dev.payvouch.core.auth.MultiPartyApproval;
import dev.payvouch.core.chain.OnChainTransfer;
import dev.payvouch.core.fx.FxQuote;
import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.methods.PaymentMethodRequest;
import dev.payvouch.core.policy.JurisdictionProfile;
import dev.payvouch.core.routing.RoutingCandidate;
import dev.payvouch.core.risk.RiskSignal;
import dev.payvouch.core.security.DeviceSession;
import dev.payvouch.core.security.Role;
import dev.payvouch.core.stablecoin.PriceFeed;
import dev.payvouch.core.stablecoin.StatusFeed;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Everything a pre-dispatch check may need. Every field is optional: a check only
 * runs when its inputs are supplied. The host application populates the context
 * from the authenticated session, the request and its own data stores.
 */
public record ChargeContext(
        Set<Role> roles,
        String userRef,
        boolean isSensitiveOperation,
        AuthResult stepUpResult,
        DeviceSession deviceSession,
        String deviceId,
        Instant recoveryAt,
        Mandate mandate,
        long mandatePeriodTotalMinor,
        boolean mandateApprovalConfirmed,
        PaymentMethodRequest methodRequest,
        AuthorizationBinding authorizationBinding,
        AuthorizationApproval authorizationApproval,
        MultiPartyApproval multiPartyApproval,
        String screeningPartyRef,
        List<RiskSignal> riskSignals,
        boolean isHighValue,
        JurisdictionProfile jurisdiction,
        boolean policyApproved,
        String payeeRef,
        String payeeAccountNumber,
        String payeeBankCode,
        String expectedPayeeName,
        boolean payeeCloseAccepted,
        FxQuote fxQuote,
        String fxFromCurrency,
        String fxToCurrency,
        String stablecoinAsset,
        PriceFeed stablecoinPriceFeed,
        StatusFeed stablecoinStatusFeed,
        OnChainTransfer onChainTransfer,
        String onChainExpectedTo,
        List<RoutingCandidate> routingCandidates) {

    /** Empty context: no checks run. */
    public static ChargeContext empty() {
        return new ChargeContext(null, null, false, null, null, null, null,
                null, 0, false, null, null, null, null, null, null, false,
                null, false, null, null, null, null, false, null, null, null,
                null, null, null, null, null, null);
    }
}
