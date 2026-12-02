using PayVouch.Core.Audit;
using PayVouch.Core.Auth;
using PayVouch.Core.Budget;
using PayVouch.Core.Chain;
using PayVouch.Core.Execution;
using PayVouch.Core.Fuse;
using PayVouch.Core.Fx;
using PayVouch.Core.Mandates;
using PayVouch.Core.Methods;
using PayVouch.Core.Observability;
using PayVouch.Core.Payee;
using PayVouch.Core.Policy;
using PayVouch.Core.Routing;
using PayVouch.Core.Risk;
using PayVouch.Core.Screening;
using PayVouch.Core.Security;
using PayVouch.Core.Stablecoin;
using PayVouch.Core.Storage;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Core.Pipeline;

/// <summary>
/// Everything a pre-dispatch check may need. Every field is optional: a check only
/// runs when its inputs are supplied. The host application populates the context
/// from the authenticated session, the request and its own data stores.
/// </summary>
public sealed record ChargeContext
{
    /// <summary>Caller roles for PV-29 authorization (payment.initiate).</summary>
    public IReadOnlySet<Role>? Roles { get; init; }

    /// <summary>Acting user for step-up authentication (PV-27).</summary>
    public string? UserRef { get; init; }

    /// <summary>True when the operation is sensitive (forces step-up).</summary>
    public bool IsSensitiveOperation { get; init; }

    /// <summary>Pre-completed step-up evidence; when present and successful, a
    /// RiskEngine Challenge is treated as satisfied.</summary>
    public AuthResult? StepUpResult { get; init; }

    /// <summary>Device-bound session for PV-32 validation.</summary>
    public DeviceSession? DeviceSession { get; init; }

    /// <summary>Device id the session must be bound to.</summary>
    public string? DeviceId { get; init; }

    /// <summary>Last recovery timestamp for the cooling-period check (PV-32).</summary>
    public DateTimeOffset? RecoveryAt { get; init; }

    /// <summary>Mandate under which a delegated/agent/device payment runs (PV-31).</summary>
    public Mandate? Mandate { get; init; }

    /// <summary>Total already spent in the current mandate period (minor units).</summary>
    public long MandatePeriodTotalMinor { get; init; }

    /// <summary>Evidence that human approval was obtained when the mandate requires it.</summary>
    public bool MandateApprovalConfirmed { get; init; }

    /// <summary>Typed method request for PV-23 family validation.</summary>
    public PaymentMethodRequest? MethodRequest { get; init; }

    /// <summary>Transaction authorisation binding (PV-28).</summary>
    public AuthorizationBinding? AuthorizationBinding { get; init; }

    /// <summary>Approval presented for the binding; verified before dispatch.</summary>
    public AuthorizationApproval? AuthorizationApproval { get; init; }

    /// <summary>Multi-party approval quorum object (PV-30).</summary>
    public MultiPartyApproval? MultiPartyApproval { get; init; }

    /// <summary>Party reference to screen (sanctions/PEP/KYC) — PV-42.</summary>
    public string? ScreeningPartyRef { get; init; }

    /// <summary>Risk signals for PV-40 evaluation.</summary>
    public IReadOnlyList<RiskSignal>? RiskSignals { get; init; }

    /// <summary>Whether the payment is high-value (forces challenge, PV-40).</summary>
    public bool IsHighValue { get; init; }

    /// <summary>Jurisdiction profile whose active rules must be acknowledged (PV-43).</summary>
    public JurisdictionProfile? Jurisdiction { get; init; }

    /// <summary>Host attests that its own policy evaluation passed for the active rules.</summary>
    public bool PolicyApproved { get; init; }

    /// <summary>Payee reference for mandate allow-lists, fuse bounds and routing.</summary>
    public string? PayeeRef { get; init; }

    /// <summary>Payee account number for name enquiry (PV-41).</summary>
    public string? PayeeAccountNumber { get; init; }

    /// <summary>Payee bank code for name enquiry (PV-41).</summary>
    public string? PayeeBankCode { get; init; }

    /// <summary>Expected payee account name (PV-41).</summary>
    public string? ExpectedPayeeName { get; init; }

    /// <summary>Host accepts a "close" payee name match (PV-41).</summary>
    public bool PayeeCloseAccepted { get; init; }

    /// <summary>FX quote presented by the caller for validation (PV-17).</summary>
    public FxQuote? FxQuote { get; init; }

    /// <summary>Source currency when an FX quote is required.</summary>
    public string? FxFromCurrency { get; init; }

    /// <summary>Target currency when an FX quote is required.</summary>
    public string? FxToCurrency { get; init; }

    /// <summary>Stablecoin asset being paid in, when applicable (PV-52).</summary>
    public string? StablecoinAsset { get; init; }

    /// <summary>Price feed for the stablecoin asset (PV-52).</summary>
    public PriceFeed? StablecoinPriceFeed { get; init; }

    /// <summary>Status feed for the stablecoin asset (PV-52).</summary>
    public StatusFeed? StablecoinStatusFeed { get; init; }

    /// <summary>On-chain transfer to verify (PV-50).</summary>
    public OnChainTransfer? OnChainTransfer { get; init; }

    /// <summary>Expected recipient for on-chain verification (PV-50).</summary>
    public string? OnChainExpectedTo { get; init; }

    /// <summary>Routing candidates for provider selection (PV-21).</summary>
    public IReadOnlyList<RoutingCandidate>? RoutingCandidates { get; init; }
}

/// <summary>Thrown when a pre-dispatch check refuses the payment.</summary>
public sealed class PreflightRejectedException : Exception
{
    /// <summary>Short check identifier (e.g. "risk", "screening", "policy").</summary>
    public string Check { get; }

    /// <summary>Human-readable refusal reason.</summary>
    public string Reason { get; }

    public PreflightRejectedException(string check, string reason)
        : base($"preflight rejected by {check}: {reason}")
    {
        Check = check;
        Reason = reason;
    }
}

/// <summary>Evidence produced by the checks that ran (for hosts and receipts).</summary>
public sealed record PreflightResult(
    RiskDecision? Risk,
    ScreeningResult? Screening,
    PayeeVerification? Payee,
    AuthResult? StepUp,
    RouteDecision? Route,
    FxQuote? FxQuote);

/// <summary>
/// Pre-dispatch check pipeline. Runs every configured check in a fixed order and
/// throws <see cref="PreflightRejectedException"/> on the first refusal. A check
/// only runs when its service is configured AND the context supplies its inputs —
/// an unconfigured check is skipped, never silently passed.
/// </summary>
public sealed class ChargePipeline
{
    /// <summary>Amount above which multi-party approval is required (PV-30). 0 = never required.</summary>
    public long MultiPartyThresholdMinor { get; init; }

    /// <summary>Identity provider for step-up authentication (PV-27).</summary>
    public IIdentityProvider? IdentityProvider { get; init; }

    /// <summary>Screening adapter for sanctions/PEP/KYC (PV-42).</summary>
    public IScreeningAdapter? ScreeningAdapter { get; init; }

    /// <summary>Name-enquiry adapter for payee verification (PV-41).</summary>
    public INameEnquiryAdapter? NameEnquiryAdapter { get; init; }

    /// <summary>Rate source for FX quotes (PV-17).</summary>
    public IRateSource? RateSource { get; init; }

    /// <summary>Risk engine (PV-40).</summary>
    public RiskEngine? RiskEngine { get; init; }

    /// <summary>Money-flow fuse (IN-05).</summary>
    public MoneyFlowFuse? Fuse { get; init; }

    /// <summary>Uncertainty-aware budget (IN-06).</summary>
    public UncertaintyBudget? Budget { get; init; }

    /// <summary>HMAC key for FX quote tamper checks (PV-17). Null = unkeyed checksum.</summary>
    public byte[]? FxTamperKey { get; init; }

    /// <summary>FX quote TTL when the pipeline creates one (PV-17).</summary>
    public TimeSpan FxQuoteTtl { get; init; } = TimeSpan.FromMinutes(5);

    /// <summary>Stablecoin allow-list override; null = <see cref="StablecoinPolicy.DefaultAllowList"/>.</summary>
    public IReadOnlyList<StablecoinEntry>? StablecoinAllowList { get; init; }

    /// <summary>On-chain allow-list override; null = <see cref="OnChainVerification.DefaultAllowList"/>.</summary>
    public IReadOnlyList<ChainToken>? OnChainAllowList { get; init; }

    /// <summary>On-chain finality policies override; null = <see cref="OnChainVerification.DefaultFinalityPolicies"/>.</summary>
    public IReadOnlyList<FinalityPolicy>? OnChainPolicies { get; init; }

    /// <summary>
    /// Runs all configured checks in order. Returns the evidence produced.
    /// Throws <see cref="PreflightRejectedException"/> on the first refusal.
    /// </summary>
    public async Task<PreflightResult> EvaluateAsync(TenantContext tenant, MoneyAmount amount,
        ChargeContext context, CancellationToken cancellationToken = default)
    {
        var now = DateTimeOffset.UtcNow;
        RiskDecision? risk = null;
        ScreeningResult? screening = null;
        PayeeVerification? payee = null;
        AuthResult? stepUp = null;
        RouteDecision? route = null;
        FxQuote? fxQuote = context.FxQuote;

        // 1. PV-29: role authorization (deny by default).
        if (context.Roles is not null)
        {
            var decision = AuthorizationPolicy.Authorize("payment.initiate", tenant, context.Roles);
            if (!decision.Allowed)
                throw new PreflightRejectedException("authorization", decision.Reason);
        }

        // 2. PV-32: device binding and recovery cooling period.
        if (context.DeviceSession is not null && context.DeviceId is not null &&
            !DeviceBinding.IsValidForDevice(context.DeviceSession, context.DeviceId, now))
            throw new PreflightRejectedException("device", "session not valid for device or expired");
        if (context.RecoveryAt is not null &&
            !RecoveryPolicy.IsAllowedDuringCooling(amount.MinorUnits, context.RecoveryAt.Value, now))
            throw new PreflightRejectedException("recovery", "cooling-period limit exceeded");

        // 3. PV-31: mandate limits; approval evidence when above threshold.
        if (context.Mandate is not null)
        {
            var request = new MandateRequest(context.Mandate.MandateId, amount.MinorUnits, context.PayeeRef ?? "", null, context.DeviceId, now);
            if (!MandateService.IsWithinLimits(context.Mandate, request, context.MandatePeriodTotalMinor))
                throw new PreflightRejectedException("mandate", "outside mandate limits");
            if (MandateService.RequiresApproval(context.Mandate, request) && !context.MandateApprovalConfirmed)
                throw new PreflightRejectedException("mandate", "human approval required by mandate");
        }

        // 4. IN-06: uncertainty-aware budget (Unknown consumes budget).
        if (Budget is not null && context.Mandate is not null)
        {
            var request = new MandateRequest(context.Mandate.MandateId, amount.MinorUnits, context.PayeeRef ?? "", null, context.DeviceId, now);
            if (!Budget.CanProceed(context.Mandate, request, context.MandatePeriodTotalMinor))
                throw new PreflightRejectedException("budget", "uncertainty budget exhausted");
        }

        // 5. PV-23: payment method family validation.
        if (context.MethodRequest is not null)
        {
            var error = MethodFamilyValidator.Validate(context.MethodRequest);
            if (error is not null)
                throw new PreflightRejectedException("method", error);
        }

        // 6. PV-40: risk engine. Block/Review always deny; Challenge needs step-up evidence.
        if (RiskEngine is not null)
        {
            risk = RiskEngine.Evaluate(amount.MinorUnits, context.RiskSignals ?? Array.Empty<RiskSignal>(),
                context.IsHighValue, amount.Currency.Code);
            switch (risk.Kind)
            {
                case RiskDecisionKind.Block:
                    throw new PreflightRejectedException("risk", string.Join("; ", risk.Reasons));
                case RiskDecisionKind.Review:
                    throw new PreflightRejectedException("risk", "manual review required: " + string.Join("; ", risk.Reasons));
                case RiskDecisionKind.Challenge:
                    if (context.StepUpResult?.Success != true)
                        throw new PreflightRejectedException("risk", "challenge required: " + string.Join("; ", risk.Reasons));
                    break;
            }
        }

        // 7. PV-42: sanctions/PEP/KYC screening. No outbound payment while pending.
        if (ScreeningAdapter is not null && context.ScreeningPartyRef is not null)
        {
            var service = new ScreeningService(ScreeningAdapter);
            screening = await service.ScreenAsync(context.ScreeningPartyRef, cancellationToken).ConfigureAwait(false);
            if (!ScreeningService.CanProceed(context.ScreeningPartyRef, screening))
                throw new PreflightRejectedException("screening", $"screening {screening.Status}: {screening.Reason ?? "pending"}");
        }

        // 8. PV-43: jurisdiction policy. Active rules require host policy approval.
        if (context.Jurisdiction is not null)
        {
            var active = PolicyEngine.GetActiveRules(context.Jurisdiction, now);
            if (active.Count > 0 && !context.PolicyApproved)
                throw new PreflightRejectedException("policy",
                    $"{active.Count} active policy rule(s) require approval (jurisdiction {context.Jurisdiction.Jurisdiction} v{context.Jurisdiction.ProfileVersion})");
        }

        // 9. PV-41: payee name verification. Unavailable is not a match.
        if (NameEnquiryAdapter is not null && context.PayeeAccountNumber is not null && context.ExpectedPayeeName is not null)
        {
            payee = await PayeeVerifier.VerifyAsync(NameEnquiryAdapter, context.PayeeAccountNumber,
                context.PayeeBankCode, context.ExpectedPayeeName, cancellationToken).ConfigureAwait(false);
            switch (payee.Kind)
            {
                case PayeeVerificationKind.NoMatch:
                    throw new PreflightRejectedException("payee", payee.Reason ?? "payee name mismatch");
                case PayeeVerificationKind.Unavailable:
                    throw new PreflightRejectedException("payee", payee.Reason ?? "name enquiry unavailable");
                case PayeeVerificationKind.Close when !context.PayeeCloseAccepted:
                    throw new PreflightRejectedException("payee", "close name match requires acceptance");
            }
        }

        // 10. PV-28: transaction-bound authorisation. Recomputed before dispatch.
        if (context.AuthorizationBinding is not null)
        {
            if (context.AuthorizationApproval is null)
                throw new PreflightRejectedException("authorization", "transaction authorisation approval required");
            if (!TransactionAuthorization.VerifyBeforeExecution(context.AuthorizationApproval,
                    context.AuthorizationBinding, now))
                throw new PreflightRejectedException("authorization", "approval digest mismatch, expired or already used");
        }

        // 11. PV-27: step-up authentication. Failed challenge never reaches the provider.
        if (IdentityProvider is not null && context.UserRef is not null)
        {
            stepUp = context.StepUpResult ?? await StepUpPolicy.OrchestrateStepUpAsync(
                IdentityProvider, context.UserRef, amount.MinorUnits, context.IsSensitiveOperation,
                amount.Currency.Code, cancellationToken).ConfigureAwait(false);
            if (!stepUp.Success)
                throw new PreflightRejectedException("stepup", stepUp.FailureReason ?? "step-up authentication failed");
        }

        // 12. PV-30: multi-party approval quorum for large/sensitive actions.
        if (MultiPartyThresholdMinor > 0 && amount.MinorUnits > MultiPartyThresholdMinor)
        {
            if (context.MultiPartyApproval is null || !context.MultiPartyApproval.IsQuorumMet(now))
                throw new PreflightRejectedException("approval", "multi-party quorum not met");
        }

        // 13. IN-05: money-flow fuse. Pauses payouts outside declared bounds.
        if (Fuse is not null && !Fuse.CanPayout(context.PayeeRef ?? "", amount.MinorUnits, now))
            throw new PreflightRejectedException("fuse", "money-flow fuse is open");

        // 14. PV-17: FX quote validation. Expired or tampered quotes refuse.
        if (RateSource is not null && context.FxFromCurrency is not null && context.FxToCurrency is not null)
        {
            var rate = await RateSource.GetRateAsync(context.FxFromCurrency, context.FxToCurrency, cancellationToken).ConfigureAwait(false);
            fxQuote = FxQuoteService.CreateQuote(rate, FxQuoteTtl, FxTamperKey);
            if (!FxQuoteService.IsValid(fxQuote, now, FxTamperKey))
                throw new PreflightRejectedException("fx", "fx quote expired or tampered");
        }
        else if (context.FxQuote is not null && !FxQuoteService.IsValid(context.FxQuote, now, FxTamperKey))
        {
            throw new PreflightRejectedException("fx", "fx quote expired or tampered");
        }

        // 15. PV-52: stablecoin policy (allow-list, peg, status feeds).
        if (context.StablecoinAsset is not null)
        {
            var entry = (StablecoinAllowList ?? StablecoinPolicy.DefaultAllowList)
                .FirstOrDefault(e => string.Equals(e.Asset, context.StablecoinAsset, StringComparison.OrdinalIgnoreCase));
            if (!StablecoinPolicy.IsAllowed(context.StablecoinAsset, entry,
                    context.StablecoinPriceFeed, context.StablecoinStatusFeed, now))
                throw new PreflightRejectedException("stablecoin", "stablecoin not allowed by policy");
        }

        // 16. PV-50: on-chain transfer verification (allow-list, recipient, amount, finality).
        if (context.OnChainTransfer is not null)
        {
            if (context.OnChainExpectedTo is null ||
                !OnChainVerification.Verify(context.OnChainTransfer, context.OnChainExpectedTo,
                    amount.MinorUnits, OnChainAllowList, OnChainPolicies))
                throw new PreflightRejectedException("chain", "on-chain transfer failed verification");
        }

        // 17. PV-21: routing. No eligible provider refuses before dispatch.
        if (context.RoutingCandidates is not null)
        {
            route = RoutingPolicy.SelectProvider(context.RoutingCandidates);
            if (route is null)
                throw new PreflightRejectedException("routing", "no eligible provider");
        }

        return new PreflightResult(risk, screening, payee, stepUp, route, fxQuote);
    }

    /// <summary>
    /// Post-dispatch bookkeeping: fuse transaction record, budget state, telemetry and
    /// shadow-audit observation. Best-effort — never throws into the payment path.
    /// </summary>
    public void RecordOutcome(ChargeContext context, MoneyAmount amount, string payeeRef,
        OutcomeKind outcome, string publicRef, string? providerRef, TimeSpan duration,
        ShadowAuditor? auditor = null)
    {
        try
        {
            var now = DateTimeOffset.UtcNow;
            PaymentTelemetry.RecordOperation("charge", outcome.ToString(),
                providerRef, null, publicRef);
            PaymentTelemetry.RecordDuration(duration.TotalSeconds, "charge", providerRef);

            auditor?.ObserveRequest(publicRef, now);
            auditor?.ObserveTransition(publicRef, "CREATED", outcome.ToString(), now);

            if (Fuse is not null)
            {
                if (outcome == OutcomeKind.Unknown) Fuse.RecordUnknownOutcome();
                else if (outcome == OutcomeKind.Succeeded) Fuse.RecordTransaction(payeeRef, amount.MinorUnits, now);
            }

            if (Budget is not null && context.Mandate is not null)
            {
                switch (outcome)
                {
                    case OutcomeKind.Succeeded: Budget.MarkSpent(context.Mandate.MandateId, amount.MinorUnits); break;
                    case OutcomeKind.Unknown: Budget.MarkUnresolved(context.Mandate.MandateId, amount.MinorUnits); break;
                    case OutcomeKind.Rejected: Budget.MarkFailed(context.Mandate.MandateId, amount.MinorUnits); break;
                }
            }
        }
        catch
        {
            // Post-flight bookkeeping must never fail a payment.
        }
    }
}
