package dev.payvouch.spring;

import dev.payvouch.core.audit.ShadowAuditor;
import dev.payvouch.core.auth.IdentityProvider;
import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.crypto.CryptoProvider;
import dev.payvouch.core.custody.CustodyProvider;
import dev.payvouch.core.fx.RateSource;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.payee.NameEnquiryAdapter;
import dev.payvouch.core.pipeline.ChargePipeline;
import dev.payvouch.core.policy.JurisdictionProfile;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.risk.RiskEngine;
import dev.payvouch.core.screening.ScreeningAdapter;
import dev.payvouch.core.settlement.FinalityProfile;
import dev.payvouch.providers.RefundAdapter;
import java.util.UUID;

/**
 * Options for the extended PayVouch operations surface (PV-21..PV-53, IN-03..IN-08).
 * Every service is optional: an endpoint that needs a missing service returns 501.
 * Mirrors the C# PayVouchOpsOptions record.
 */
public record PayVouchOpsOptions(
        UUID tenantId,
        String connectionString,
        String apiKey,
        ChargePipeline pipeline,
        ShadowAuditor auditor,
        String evidenceReceiptSecret,
        RefundAdapter refundAdapter,
        ProviderProfile profile,
        FinalityProfile finalityProfile,
        CustodyProvider custodyProvider,
        CryptoProvider cryptoProvider,
        IdentityProvider identityProvider,
        ScreeningAdapter screeningAdapter,
        NameEnquiryAdapter nameEnquiryAdapter,
        RateSource rateSource,
        RiskEngine riskEngine,
        MoneyFlowFuse fuse,
        UncertaintyBudget budget,
        JurisdictionProfile jurisdiction,
        byte[] deviceAttestationKey,
        String custodyProviderName,
        ProviderAdapter adapter) {

    public PayVouchOpsOptions(UUID tenantId, String connectionString) {
        this(tenantId, connectionString, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
