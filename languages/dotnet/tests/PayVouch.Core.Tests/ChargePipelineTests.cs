using PayVouch.Core.Auth;
using PayVouch.Core.Budget;
using PayVouch.Core.Execution;
using PayVouch.Core.Fuse;
using PayVouch.Core.Mandates;
using PayVouch.Core.Methods;
using PayVouch.Core.Pipeline;
using PayVouch.Core.Risk;
using PayVouch.Core.Routing;
using PayVouch.Core.Screening;
using PayVouch.Core.Security;
using PayVouch.Core.Storage;
using Xunit;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Core.Tests;

/// <summary>ChargePipeline pre-dispatch checks (PV-21..PV-52, IN-05/06).</summary>
public class ChargePipelineTests
{
    private static readonly TenantContext Tenant = TenantContext.Create(Guid.NewGuid());
    private static readonly MoneyAmount Amount = MoneyAmount.Of(10000, "NGN");

    [Fact]
    public async Task Empty_context_passes()
    {
        var pipeline = new ChargePipeline();
        var result = await pipeline.EvaluateAsync(Tenant, Amount, new ChargeContext());
        Assert.NotNull(result);
    }

    [Fact]
    public async Task Authorization_denies_without_role()
    {
        var pipeline = new ChargePipeline();
        var ctx = new ChargeContext { Roles = new HashSet<Role> { Role.Auditor } };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("authorization", ex.Check);
    }

    [Fact]
    public async Task Authorization_allows_with_role()
    {
        var pipeline = new ChargePipeline();
        var ctx = new ChargeContext { Roles = new HashSet<Role> { Role.Initiator } };
        await pipeline.EvaluateAsync(Tenant, Amount, ctx);
    }

    [Fact]
    public async Task Device_session_must_match_device()
    {
        var pipeline = new ChargePipeline();
        var session = new DeviceSession("sess-1", "dev-1", "user-1",
            DateTimeOffset.UtcNow, DateTimeOffset.UtcNow.AddHours(1));
        var ctx = new ChargeContext { DeviceSession = session, DeviceId = "dev-2" };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("device", ex.Check);
    }

    [Fact]
    public async Task Mandate_over_limit_rejected()
    {
        var pipeline = new ChargePipeline();
        var mandate = new Mandate("m1", "principal", "agent", 5000, 50000, null, null,
            DateTimeOffset.UtcNow.AddDays(30), null, 0);
        var ctx = new ChargeContext { Mandate = mandate, MandatePeriodTotalMinor = 0 };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("mandate", ex.Check);
    }

    [Fact]
    public async Task Mandate_approval_required_above_threshold()
    {
        var pipeline = new ChargePipeline();
        var mandate = new Mandate("m1", "principal", "agent", 50000, 500000, null, null,
            DateTimeOffset.UtcNow.AddDays(30), null, 8000);
        var ctx = new ChargeContext { Mandate = mandate, MandatePeriodTotalMinor = 0 };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("mandate", ex.Check);
        Assert.Contains("approval", ex.Reason);
    }

    [Fact]
    public async Task Risk_block_rejected()
    {
        var pipeline = new ChargePipeline { RiskEngine = new RiskEngine() };
        var ctx = new ChargeContext();
        // 20,000 NGN major > 10,000 deterministic block limit.
        var big = MoneyAmount.Of(2_000_000, "NGN");
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, big, ctx));
        Assert.Equal("risk", ex.Check);
    }

    [Fact]
    public async Task Screening_hold_rejected()
    {
        var adapter = new FakeScreeningAdapter { Result = new ScreeningResult("party-1", "HOLD", "v1", DateTimeOffset.UtcNow, "sanctions hit") };
        var pipeline = new ChargePipeline { ScreeningAdapter = adapter };
        var ctx = new ChargeContext { ScreeningPartyRef = "party-1" };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("screening", ex.Check);
    }

    [Fact]
    public async Task Screening_clear_passes()
    {
        var adapter = new FakeScreeningAdapter { Result = new ScreeningResult("party-1", "CLEAR", "v1", DateTimeOffset.UtcNow) };
        var pipeline = new ChargePipeline { ScreeningAdapter = adapter };
        var ctx = new ChargeContext { ScreeningPartyRef = "party-1" };
        var result = await pipeline.EvaluateAsync(Tenant, Amount, ctx);
        Assert.NotNull(result.Screening);
    }

    [Fact]
    public async Task Method_validation_rejects_missing_reference()
    {
        var pipeline = new ChargePipeline();
        var ctx = new ChargeContext
        {
            MethodRequest = new PaymentMethodRequest(PaymentMethodFamily.Card),
        };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("method", ex.Check);
    }

    [Fact]
    public async Task Fuse_open_rejected()
    {
        var fuse = new MoneyFlowFuse(new FuseBounds(1_000_000, 1_000_000, 0.5, 5));
        fuse.Trip();
        var pipeline = new ChargePipeline { Fuse = fuse };
        var ctx = new ChargeContext();
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("fuse", ex.Check);
    }

    [Fact]
    public async Task Budget_exhausted_rejected()
    {
        var budget = new UncertaintyBudget();
        var mandate = new Mandate("m1", "p", "a", 50000, 500000, null, null,
            DateTimeOffset.UtcNow.AddDays(30), null, 50000);
        budget.BindBudget("m1", 50000);
        budget.Reserve("m1", 45000); // consume most of the budget
        var pipeline = new ChargePipeline { Budget = budget };
        var ctx = new ChargeContext { Mandate = mandate, MandatePeriodTotalMinor = 0 };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("budget", ex.Check);
    }

    [Fact]
    public async Task MultiParty_required_above_threshold()
    {
        var pipeline = new ChargePipeline { MultiPartyThresholdMinor = 5000 };
        var ctx = new ChargeContext(); // no approval
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("approval", ex.Check);
    }

    [Fact]
    public async Task MultiParty_quorum_met_passes()
    {
        var pipeline = new ChargePipeline { MultiPartyThresholdMinor = 5000 };
        var approval = new MultiPartyApproval("digest", "initiator", 2);
        approval.AddApproval("approver-1", DateTimeOffset.UtcNow, TimeSpan.FromMinutes(5));
        approval.AddApproval("approver-2", DateTimeOffset.UtcNow, TimeSpan.FromMinutes(5));
        var ctx = new ChargeContext { MultiPartyApproval = approval };
        await pipeline.EvaluateAsync(Tenant, Amount, ctx);
    }

    [Fact]
    public async Task Transaction_authorization_digest_mismatch_rejected()
    {
        var pipeline = new ChargePipeline();
        var binding = new AuthorizationBinding(Amount.MinorUnits, "NGN", "payee-1", "merchant-1", "op-1");
        var approval = new AuthorizationApproval("appr-1", "wrong-digest", "nonce-1",
            DateTimeOffset.UtcNow, DateTimeOffset.UtcNow.AddMinutes(5), false);
        var ctx = new ChargeContext { AuthorizationBinding = binding, AuthorizationApproval = approval };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("authorization", ex.Check);
    }

    [Fact]
    public async Task Routing_no_eligible_provider_rejected()
    {
        var pipeline = new ChargePipeline();
        var ctx = new ChargeContext
        {
            RoutingCandidates = new[]
            {
                new RoutingCandidate("p1", false, 0, 0, false),
                new RoutingCandidate("p2", true, 0, 0, false), // eligible but unhealthy
            },
        };
        var ex = await Assert.ThrowsAsync<PreflightRejectedException>(() =>
            pipeline.EvaluateAsync(Tenant, Amount, ctx));
        Assert.Equal("routing", ex.Check);
    }

    [Fact]
    public async Task RecordOutcome_never_throws()
    {
        var pipeline = new ChargePipeline { Fuse = new MoneyFlowFuse(new FuseBounds(1_000_000, 1_000_000, 0.5, 5)) };
        var ctx = new ChargeContext();
        pipeline.RecordOutcome(ctx, Amount, "payee-1", OutcomeKind.Succeeded, "pv-test", "prov-1", TimeSpan.FromMilliseconds(10));
        pipeline.RecordOutcome(ctx, Amount, "payee-1", OutcomeKind.Unknown, "pv-test", null, TimeSpan.FromMilliseconds(10));
    }

    private sealed class FakeScreeningAdapter : IScreeningAdapter
    {
        public ScreeningResult Result { get; set; } = new("party-1", "CLEAR", "v1", DateTimeOffset.UtcNow);
        public Task<ScreeningResult> ScreenAsync(string partyRef, CancellationToken cancellationToken = default)
            => Task.FromResult(Result);
    }
}
