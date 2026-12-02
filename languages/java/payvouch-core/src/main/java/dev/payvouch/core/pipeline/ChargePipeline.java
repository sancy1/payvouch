package dev.payvouch.core.pipeline;

import dev.payvouch.core.audit.ShadowAuditor;
import dev.payvouch.core.auth.AuthResult;
import dev.payvouch.core.auth.IdentityProvider;
import dev.payvouch.core.auth.StepUpPolicy;
import dev.payvouch.core.auth.TransactionAuthorization;
import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.chain.ChainToken;
import dev.payvouch.core.chain.FinalityPolicy;
import dev.payvouch.core.chain.OnChainVerification;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.fx.FxQuote;
import dev.payvouch.core.fx.FxQuoteService;
import dev.payvouch.core.fx.RateSource;
import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import dev.payvouch.core.mandates.MandateService;
import dev.payvouch.core.methods.MethodFamilyValidator;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.observability.PaymentTelemetry;
import dev.payvouch.core.payee.NameEnquiryAdapter;
import dev.payvouch.core.payee.PayeeVerification;
import dev.payvouch.core.payee.PayeeVerificationKind;
import dev.payvouch.core.payee.PayeeVerifier;
import dev.payvouch.core.policy.PolicyEngine;
import dev.payvouch.core.routing.RouteDecision;
import dev.payvouch.core.routing.RoutingPolicy;
import dev.payvouch.core.risk.RiskDecision;
import dev.payvouch.core.risk.RiskDecisionKind;
import dev.payvouch.core.risk.RiskEngine;
import dev.payvouch.core.risk.RiskSignal;
import dev.payvouch.core.screening.ScreeningAdapter;
import dev.payvouch.core.screening.ScreeningResult;
import dev.payvouch.core.screening.ScreeningService;
import dev.payvouch.core.security.AuthorizationPolicy;
import dev.payvouch.core.security.DeviceBinding;
import dev.payvouch.core.security.RecoveryPolicy;
import dev.payvouch.core.stablecoin.PriceFeed;
import dev.payvouch.core.stablecoin.StablecoinEntry;
import dev.payvouch.core.stablecoin.StablecoinPolicy;
import dev.payvouch.core.stablecoin.StatusFeed;
import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Pre-dispatch check pipeline. Runs every configured check in a fixed order and
 * throws {@link PreflightRejectedException} on the first refusal. A check only runs
 * when its service is configured AND the context supplies its inputs — an
 * unconfigured check is skipped, never silently passed.
 */
public final class ChargePipeline {

    private final long multiPartyThresholdMinor;
    private final IdentityProvider identityProvider;
    private final ScreeningAdapter screeningAdapter;
    private final NameEnquiryAdapter nameEnquiryAdapter;
    private final RateSource rateSource;
    private final RiskEngine riskEngine;
    private final MoneyFlowFuse fuse;
    private final UncertaintyBudget budget;
    private final Duration fxQuoteTtl;
    private final List<StablecoinEntry> stablecoinAllowList;
    private final List<ChainToken> onChainAllowList;
    private final List<FinalityPolicy> onChainPolicies;

    private ChargePipeline(Builder b) {
        this.multiPartyThresholdMinor = b.multiPartyThresholdMinor;
        this.identityProvider = b.identityProvider;
        this.screeningAdapter = b.screeningAdapter;
        this.nameEnquiryAdapter = b.nameEnquiryAdapter;
        this.rateSource = b.rateSource;
        this.riskEngine = b.riskEngine;
        this.fuse = b.fuse;
        this.budget = b.budget;
        this.fxQuoteTtl = b.fxQuoteTtl;
        this.stablecoinAllowList = b.stablecoinAllowList;
        this.onChainAllowList = b.onChainAllowList;
        this.onChainPolicies = b.onChainPolicies;
    }

    public static Builder builder() { return new Builder(); }

    /**
     * Runs all configured checks in order. Returns the evidence produced.
     * Throws {@link PreflightRejectedException} on the first refusal.
     */
    public CompletableFuture<PreflightResult> evaluate(TenantContext tenant, Money amount,
                                                       ChargeContext context) {
        Instant now = Instant.now();
        RiskDecision[] risk = new RiskDecision[1];
        ScreeningResult[] screening = new ScreeningResult[1];
        PayeeVerification[] payee = new PayeeVerification[1];
        AuthResult[] stepUp = new AuthResult[1];
        RouteDecision[] route = new RouteDecision[1];
        FxQuote[] fxQuote = new FxQuote[] { context.fxQuote() };

        // 1. PV-29: role authorization (deny by default).
        if (context.roles() != null) {
            var decision = AuthorizationPolicy.authorize("payment.initiate", tenant, context.roles());
            if (!decision.allowed())
                return CompletableFuture.failedFuture(
                        new PreflightRejectedException("authorization", decision.reason()));
        }

        // 2. PV-32: device binding and recovery cooling period.
        if (context.deviceSession() != null && context.deviceId() != null &&
                !DeviceBinding.isValidForDevice(context.deviceSession(), context.deviceId(), now))
            return reject("device", "session not valid for device or expired");
        if (context.recoveryAt() != null &&
                !RecoveryPolicy.isAllowedDuringCooling(amount.minorUnits(), context.recoveryAt(), now))
            return reject("recovery", "cooling-period limit exceeded");

        // 3. PV-31: mandate limits; approval evidence when above threshold.
        if (context.mandate() != null) {
            Mandate mandate = context.mandate();
            MandateRequest request = new MandateRequest(mandate.mandateId(), amount.minorUnits(),
                    context.payeeRef() != null ? context.payeeRef() : "", null, context.deviceId(), now);
            if (!MandateService.isWithinLimits(mandate, request, context.mandatePeriodTotalMinor()))
                return reject("mandate", "outside mandate limits");
            if (MandateService.requiresApproval(mandate, request) && !context.mandateApprovalConfirmed())
                return reject("mandate", "human approval required by mandate");
        }

        // 4. IN-06: uncertainty-aware budget (Unknown consumes budget).
        if (budget != null && context.mandate() != null) {
            Mandate mandate = context.mandate();
            MandateRequest request = new MandateRequest(mandate.mandateId(), amount.minorUnits(),
                    context.payeeRef() != null ? context.payeeRef() : "", null, context.deviceId(), now);
            if (!budget.canProceed(mandate, request, context.mandatePeriodTotalMinor()))
                return reject("budget", "uncertainty budget exhausted");
        }

        // 5. PV-23: payment method family validation.
        if (context.methodRequest() != null) {
            String error = MethodFamilyValidator.validate(context.methodRequest());
            if (error != null)
                return reject("method", error);
        }

        // 6. PV-40: risk engine. Block/Review always deny; Challenge needs step-up evidence.
        if (riskEngine != null) {
            risk[0] = riskEngine.evaluate(amount.minorUnits(),
                    context.riskSignals() != null ? context.riskSignals() : List.of(),
                    context.isHighValue());
            switch (risk[0].kind()) {
                case BLOCK:
                    return reject("risk", String.join("; ", risk[0].reasons()));
                case REVIEW:
                    return reject("risk", "manual review required: " + String.join("; ", risk[0].reasons()));
                case CHALLENGE:
                    if (context.stepUpResult() == null || !context.stepUpResult().success())
                        return reject("risk", "challenge required: " + String.join("; ", risk[0].reasons()));
                    break;
                default:
                    break;
            }
        }

        // 7. PV-42: sanctions/PEP/KYC screening. No outbound payment while pending.
        CompletableFuture<Void> screeningStep = CompletableFuture.completedFuture(null);
        if (screeningAdapter != null && context.screeningPartyRef() != null) {
            ScreeningService service = new ScreeningService(screeningAdapter);
            screeningStep = service.screen(context.screeningPartyRef()).thenAccept(r -> {
                screening[0] = r;
                if (!ScreeningService.canProceed(context.screeningPartyRef(), r))
                    throw new PreflightRejectedException("screening",
                            "screening " + r.status() + ": " + (r.reason() != null ? r.reason() : "pending"));
            });
        }

        return screeningStep.thenCompose(v -> {
            // 8. PV-43: jurisdiction policy. Active rules require host policy approval.
            if (context.jurisdiction() != null) {
                var active = PolicyEngine.getActiveRules(context.jurisdiction(), now);
                if (!active.isEmpty() && !context.policyApproved())
                    return reject("policy", active.size() + " active policy rule(s) require approval (jurisdiction "
                            + context.jurisdiction().jurisdiction() + " v" + context.jurisdiction().profileVersion() + ")");
            }

            // 9. PV-41: payee name verification. Unavailable is not a match.
            CompletableFuture<Void> payeeStep = CompletableFuture.completedFuture(null);
            if (nameEnquiryAdapter != null && context.payeeAccountNumber() != null
                    && context.expectedPayeeName() != null) {
                payeeStep = PayeeVerifier.verify(nameEnquiryAdapter, context.payeeAccountNumber(),
                        context.payeeBankCode(), context.expectedPayeeName()).thenAccept(p -> {
                    payee[0] = p;
                    switch (p.kind()) {
                        case NO_MATCH:
                            throw new PreflightRejectedException("payee",
                                    p.reason() != null ? p.reason() : "payee name mismatch");
                        case UNAVAILABLE:
                            throw new PreflightRejectedException("payee",
                                    p.reason() != null ? p.reason() : "name enquiry unavailable");
                        case CLOSE:
                            if (!context.payeeCloseAccepted())
                                throw new PreflightRejectedException("payee", "close name match requires acceptance");
                            break;
                        default:
                            break;
                    }
                });
            }

            return payeeStep.thenCompose(v2 -> {
                // 10. PV-28: transaction-bound authorisation. Recomputed before dispatch.
                if (context.authorizationBinding() != null) {
                    if (context.authorizationApproval() == null)
                        return reject("authorization", "transaction authorisation approval required");
                    if (!TransactionAuthorization.verifyBeforeExecution(context.authorizationApproval(),
                            context.authorizationBinding(), now))
                        return reject("authorization", "approval digest mismatch, expired or already used");
                }

                // 11. PV-27: step-up authentication. Failed challenge never reaches the provider.
                CompletableFuture<AuthResult> stepUpFuture;
                if (identityProvider != null && context.userRef() != null) {
                    stepUpFuture = context.stepUpResult() != null
                            ? CompletableFuture.completedFuture(context.stepUpResult())
                            : StepUpPolicy.orchestrateStepUp(identityProvider, context.userRef(),
                                    amount.minorUnits(), context.isSensitiveOperation());
                } else {
                    stepUpFuture = CompletableFuture.completedFuture(null);
                }

                return stepUpFuture.thenCompose(su -> {
                    stepUp[0] = su;
                    if (su != null && !su.success())
                        return reject("stepup", su.failureReason() != null ? su.failureReason() : "step-up authentication failed");

                    // 12. PV-30: multi-party approval quorum for large/sensitive actions.
                    if (multiPartyThresholdMinor > 0 && amount.minorUnits() > multiPartyThresholdMinor) {
                        if (context.multiPartyApproval() == null
                                || !context.multiPartyApproval().isQuorumMet(now))
                            return reject("approval", "multi-party quorum not met");
                    }

                    // 13. IN-05: money-flow fuse. Pauses payouts outside declared bounds.
                    if (fuse != null && !fuse.canPayout(
                            context.payeeRef() != null ? context.payeeRef() : "", amount.minorUnits(), now))
                        return reject("fuse", "money-flow fuse is open");

                    // 14. PV-17: FX quote validation. Expired or tampered quotes refuse.
                    CompletableFuture<Void> fxStep;
                    if (rateSource != null && context.fxFromCurrency() != null
                            && context.fxToCurrency() != null) {
                        fxStep = rateSource.getRate(context.fxFromCurrency(), context.fxToCurrency())
                                .thenAccept(rate -> {
                                    fxQuote[0] = FxQuoteService.createQuote(rate, fxQuoteTtl);
                                    if (!FxQuoteService.isValid(fxQuote[0], now))
                                        throw new PreflightRejectedException("fx", "fx quote expired or tampered");
                                });
                    } else if (context.fxQuote() != null) {
                        if (!FxQuoteService.isValid(context.fxQuote(), now))
                            return reject("fx", "fx quote expired or tampered");
                        fxStep = CompletableFuture.completedFuture(null);
                    } else {
                        fxStep = CompletableFuture.completedFuture(null);
                    }

                    return fxStep.thenCompose(v3 -> {
                        // 15. PV-52: stablecoin policy (allow-list, peg, status feeds).
                        if (context.stablecoinAsset() != null) {
                            StablecoinEntry entry = null;
                            List<StablecoinEntry> list = stablecoinAllowList != null
                                    ? stablecoinAllowList : StablecoinPolicy.defaultAllowList();
                            for (StablecoinEntry e : list) {
                                if (e.asset().equalsIgnoreCase(context.stablecoinAsset())) { entry = e; break; }
                            }
                            if (!StablecoinPolicy.isAllowed(context.stablecoinAsset(), entry,
                                    context.stablecoinPriceFeed(), context.stablecoinStatusFeed(), now))
                                return reject("stablecoin", "stablecoin not allowed by policy");
                        }

                        // 16. PV-50: on-chain transfer verification.
                        if (context.onChainTransfer() != null) {
                            boolean ok = context.onChainExpectedTo() != null
                                    && OnChainVerification.verify(context.onChainTransfer(),
                                            context.onChainExpectedTo(), amount.minorUnits(),
                                            onChainAllowList, onChainPolicies);
                            if (!ok)
                                return reject("chain", "on-chain transfer failed verification");
                        }

                        // 17. PV-21: routing. No eligible provider refuses before dispatch.
                        if (context.routingCandidates() != null) {
                            route[0] = RoutingPolicy.selectProvider(context.routingCandidates());
                            if (route[0] == null)
                                return reject("routing", "no eligible provider");
                        }

                        return CompletableFuture.completedFuture(new PreflightResult(
                                risk[0], screening[0], payee[0], stepUp[0], route[0], fxQuote[0]));
                    });
                });
            });
        });
    }

    private static <T> CompletableFuture<T> reject(String check, String reason) {
        return CompletableFuture.failedFuture(new PreflightRejectedException(check, reason));
    }

    /**
     * Post-dispatch bookkeeping: fuse transaction record, budget state, telemetry and
     * shadow-audit observation. Best-effort — never throws into the payment path.
     */
    public void recordOutcome(ChargeContext context, Money amount, String payeeRef,
                              OutcomeKind outcome, String publicRef, String providerRef,
                              Duration duration, ShadowAuditor auditor) {
        try {
            Instant now = Instant.now();
            PaymentTelemetry.recordOperation("charge", outcome.name(), providerRef, null, publicRef);
            PaymentTelemetry.recordDuration(duration.toMillis() / 1000.0, "charge", providerRef);

            if (auditor != null) {
                auditor.observeRequest(publicRef, now);
                auditor.observeTransition(publicRef, "CREATED", outcome.name(), now);
            }

            if (fuse != null) {
                if (outcome == OutcomeKind.UNKNOWN) fuse.recordUnknownOutcome();
                else if (outcome == OutcomeKind.SUCCEEDED) fuse.recordTransaction(payeeRef, amount.minorUnits(), now);
            }

            if (budget != null && context.mandate() != null) {
                switch (outcome) {
                    case SUCCEEDED -> budget.markSpent(context.mandate().mandateId(), amount.minorUnits());
                    case UNKNOWN -> budget.markUnresolved(context.mandate().mandateId(), amount.minorUnits());
                    case REJECTED -> budget.markFailed(context.mandate().mandateId(), amount.minorUnits());
                    default -> { }
                }
            }
        } catch (Throwable ignored) {
            // Post-flight bookkeeping must never fail a payment.
        }
    }

    /** Builder for {@link ChargePipeline}. */
    public static final class Builder {
        private long multiPartyThresholdMinor;
        private IdentityProvider identityProvider;
        private ScreeningAdapter screeningAdapter;
        private NameEnquiryAdapter nameEnquiryAdapter;
        private RateSource rateSource;
        private RiskEngine riskEngine;
        private MoneyFlowFuse fuse;
        private UncertaintyBudget budget;
        private Duration fxQuoteTtl = Duration.ofMinutes(5);
        private List<StablecoinEntry> stablecoinAllowList;
        private List<ChainToken> onChainAllowList;
        private List<FinalityPolicy> onChainPolicies;

        public Builder multiPartyThresholdMinor(long v) { this.multiPartyThresholdMinor = v; return this; }
        public Builder identityProvider(IdentityProvider v) { this.identityProvider = v; return this; }
        public Builder screeningAdapter(ScreeningAdapter v) { this.screeningAdapter = v; return this; }
        public Builder nameEnquiryAdapter(NameEnquiryAdapter v) { this.nameEnquiryAdapter = v; return this; }
        public Builder rateSource(RateSource v) { this.rateSource = v; return this; }
        public Builder riskEngine(RiskEngine v) { this.riskEngine = v; return this; }
        public Builder fuse(MoneyFlowFuse v) { this.fuse = v; return this; }
        public Builder budget(UncertaintyBudget v) { this.budget = v; return this; }
        public Builder fxQuoteTtl(Duration v) { this.fxQuoteTtl = v; return this; }
        public Builder stablecoinAllowList(List<StablecoinEntry> v) { this.stablecoinAllowList = v; return this; }
        public Builder onChainAllowList(List<ChainToken> v) { this.onChainAllowList = v; return this; }
        public Builder onChainPolicies(List<FinalityPolicy> v) { this.onChainPolicies = v; return this; }

        public ChargePipeline build() { return new ChargePipeline(this); }
    }
}
