using System.Text.Json;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Routing;
using Microsoft.Extensions.DependencyInjection;
using PayVouch.Core.Actions;
using PayVouch.Core.Audit;
using PayVouch.Core.Auth;
using PayVouch.Core.Billing;
using PayVouch.Core.Budget;
using PayVouch.Core.Cases;
using PayVouch.Core.Chain;
using PayVouch.Core.Conformance;
using PayVouch.Core.Crypto;
using PayVouch.Core.Custody;
using PayVouch.Core.Devices;
using PayVouch.Core.Evidence;
using PayVouch.Core.Fuse;
using PayVouch.Core.Fx;
using PayVouch.Core.Iso20022;
using PayVouch.Core.Intents;
using PayVouch.Core.Mandates;
using PayVouch.Core.Methods;
using PayVouch.Core.Money;
using PayVouch.Core.Payee;
using PayVouch.Core.Pipeline;
using PayVouch.Core.Policy;
using PayVouch.Core.Pq;
using PayVouch.Core.Providers;
using PayVouch.Core.Reconciliation;
using PayVouch.Core.Recovery;
using PayVouch.Core.Replay;
using PayVouch.Core.Risk;
using PayVouch.Core.Routing;
using PayVouch.Core.Screening;
using PayVouch.Core.Security;
using PayVouch.Core.Settlement;
using PayVouch.Core.Stablecoin;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;

namespace PayVouch.AspNetCore;

/// <summary>
/// Options for the extended PayVouch operations surface (PV-21..PV-53, IN-03..IN-08).
/// Every service is optional: an endpoint that needs a missing service returns 501.
/// </summary>
public sealed record PayVouchOpsOptions(
    Guid TenantId,
    string ConnectionString,
    string? ApiKey = null,
    ChargePipeline? Pipeline = null,
    ShadowAuditor? Auditor = null,
    string? EvidenceReceiptSecret = null,
    IRefundAdapter? RefundAdapter = null,
    ProviderProfile? ProviderProfile = null,
    FinalityProfile? FinalityProfile = null,
    ICustodyProvider? CustodyProvider = null,
    ICryptoProvider? CryptoProvider = null,
    IIdentityProvider? IdentityProvider = null,
    IScreeningAdapter? ScreeningAdapter = null,
    INameEnquiryAdapter? NameEnquiryAdapter = null,
    IRateSource? RateSource = null,
    RiskEngine? RiskEngine = null,
    MoneyFlowFuse? Fuse = null,
    UncertaintyBudget? Budget = null,
    JurisdictionProfile? Jurisdiction = null,
    byte[]? DeviceAttestationKey = null,
    string? CustodyProviderName = null);

/// <summary>Registers the extended PayVouch operations services.</summary>
public static class PayVouchOpsServiceCollectionExtensions
{
    public static IServiceCollection AddPayVouchOps(this IServiceCollection services, PayVouchOpsOptions options)
    {
        services.AddSingleton(options);
        services.AddSingleton(new PayVouchFacade(options.ConnectionString,
            new FacadeConfig(options.Pipeline, options.Auditor, options.EvidenceReceiptSecret)));
        var operationStore = new OperationStore(options.ConnectionString);
        services.AddSingleton(operationStore);
        services.AddSingleton(new OutcomeResolver(operationStore, options.ConnectionString));
        services.AddSingleton(new CrashRecoverySweeper(operationStore, options.ConnectionString));
        services.AddSingleton(new WebhookInbox(options.ConnectionString, new OperationStore(options.ConnectionString)));
        services.AddSingleton(new RefundStore(options.ConnectionString));
        services.AddSingleton(new CaseStore(options.ConnectionString));
        services.AddSingleton(new BillingStore(options.ConnectionString));
        services.AddSingleton(new TimelineStore(options.ConnectionString));
        services.AddSingleton(new ReconStore(options.ConnectionString));
        services.AddSingleton(new OutboxDispatcher(options.ConnectionString));
        services.AddSingleton(new OperationalSignalSource(options.ConnectionString));
        if (options.CryptoProvider is not null)
            services.AddSingleton(new MethodReferenceStore(options.ConnectionString, options.CryptoProvider));
        return services;
    }
}

/// <summary>
/// Maps the extended PayVouch endpoints: refunds, cases, billing, method references,
/// ISO 20022, chain verification, custody, stablecoin, PQ, replay, recovery,
/// devices, actions, evidence receipts, conformance, risk/screening/payee/policy
/// helpers, mandate/budget/fuse/routing/settlement helpers, auth helpers, recon,
/// operations admin and operational signals.
/// </summary>
public static class PayVouchOpsEndpointRouteBuilderExtensions
{
    private static readonly JsonSerializerOptions JsonOpts = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };
    private static readonly string[] DefaultBillingMethods = { "card" };

    public static IEndpointRouteBuilder MapPayVouchOps(this IEndpointRouteBuilder app)
    {
        // ---------- Operations admin ----------

        app.MapGet("/payvouch/operations/unresolved", async (HttpContext ctx, OutcomeResolver resolver, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var ops = await resolver.UnresolvedAsync(o.TenantId, ctx.RequestAborted);
            return Results.Ok(ops.Select(u => new { u.OperationId, u.PublicRef, u.AmountMinor, u.Currency, u.Age, u.CreatedAt }));
        });

        app.MapPost("/payvouch/operations/{operationId:guid}/resolve", async (Guid operationId, ResolveBody body, HttpContext ctx,
            OutcomeResolver resolver, IProviderAdapter adapter, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.ProviderProfile is null) return Results.Problem("no provider profile configured", statusCode: 501);
            var result = await resolver.ResolveManuallyAsync(TenantContext.Create(o.TenantId), operationId,
                body.OperatorId, body.Reason, body.TargetState, ctx.RequestAborted);
            return Results.Ok(new { result });
        });

        app.MapPost("/payvouch/operations/{publicRef}/confirm", async (string publicRef, ConfirmBody body, HttpContext ctx,
            PayVouchFacade facade, IProviderAdapter adapter, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.ProviderProfile is null) return Results.Problem("no provider profile configured", statusCode: 501);
            var tenant = TenantContext.Create(o.TenantId);
            var op = await facade.GetStatusAsync(tenant, publicRef, ctx.RequestAborted);
            if (op is null) return Results.NotFound();
            var confirmer = new PaymentConfirmer(new OperationStore(o.ConnectionString), o.ConnectionString);
            var result = await confirmer.ConfirmAsync(tenant, op.OperationId, adapter,
                o.ProviderProfile, Money.Of(body.AmountMinor, body.Currency), ctx.RequestAborted);
            return Results.Ok(new { result });
        });

        app.MapPost("/payvouch/webhooks/replay", async (HttpContext ctx, WebhookInbox inbox,
            IProviderAdapter adapter, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.ProviderProfile is null) return Results.Problem("no provider profile configured", statusCode: 501);
            var providerId = o.ProviderProfile.Provider;
            var count = await inbox.ReplayDeadAsync(TenantContext.Create(o.TenantId), providerId, adapter,
                o.ProviderProfile, ctx.RequestAborted);
            return Results.Ok(new { replayed = count });
        });

        app.MapPost("/payvouch/ops/sweep", async (HttpContext ctx, CrashRecoverySweeper sweeper, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var count = await sweeper.SweepAsync(o.TenantId, ctx.RequestAborted);
            return Results.Ok(new { swept = count });
        });

        app.MapGet("/payvouch/operations/{publicRef}/timeline", async (string publicRef, HttpContext ctx,
            PayVouchFacade facade, TimelineStore timeline, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var op = await facade.GetStatusAsync(TenantContext.Create(o.TenantId), publicRef, ctx.RequestAborted);
            if (op is null) return Results.NotFound();
            var events = await timeline.GetTimelineAsync(TenantContext.Create(o.TenantId), op.OperationId, ctx.RequestAborted);
            return Results.Ok(events.Select(e => new { e.At, e.Source, e.EventType, e.Summary }));
        });

        app.MapGet("/payvouch/ops/signals", async (HttpContext ctx, OperationalSignalSource signals, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var s = await signals.GetAsync(ctx.RequestAborted);
            return Results.Ok(new { s.OldestUnknownAge, s.DuplicateWebhookCount, s.WebhookLag });
        });

        // ---------- Refunds and disputes (PV-16) ----------

        app.MapPost("/payvouch/refunds", async (RefundBody body, HttpContext ctx,
            RefundStore refunds, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.RefundAdapter is null) return Results.Problem("no refund adapter configured", statusCode: 501);
            if (o.ProviderProfile is not null)
                ProviderCapabilityChecks.RequireRefund(o.ProviderProfile);

            var tenant = TenantContext.Create(o.TenantId);
            // Finality gate (PV-19): a refund is a reversal — the provider profile must
            // declare reversal capability. Window checks need settlement timestamps the
            // operation record does not carry; hosts with settlement data enforce those.
            if (o.FinalityProfile is not null && !o.FinalityProfile.CanReverse)
                return Results.UnprocessableEntity(new { error = "provider cannot reverse" });

            var refundOperationId = Guid.NewGuid();
            var refundId = await refunds.ReserveAsync(tenant, refundOperationId, body.OperationId,
                body.AmountMinor, body.Currency, ctx.RequestAborted);
            if (refundId is null) return Results.UnprocessableEntity(new { error = "insufficient refundable amount" });

            var result = await o.RefundAdapter.RefundAsync(refundId.Value, body.OperationId,
                body.AmountMinor, body.Currency, ctx.RequestAborted);
            var state = result.Unknown ? "UNKNOWN" : result.Success ? "SUCCEEDED" : "FAILED";
            await refunds.MarkAsync(tenant, refundId.Value, state, result.ProviderRef, ctx.RequestAborted);
            return Results.Ok(new { refundId, state, result.ProviderRef });
        });

        app.MapGet("/payvouch/refunds/{refundId:guid}", async (Guid refundId, HttpContext ctx, RefundStore refunds, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var refund = await refunds.GetAsync(TenantContext.Create(o.TenantId), refundId, ctx.RequestAborted);
            return refund is null ? Results.NotFound() : Results.Ok(refund);
        });

        app.MapPost("/payvouch/disputes", async (DisputeBody body, HttpContext ctx, RefundStore refunds, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var disputeId = await refunds.RecordDisputeAsync(TenantContext.Create(o.TenantId), Guid.NewGuid(),
                body.OperationId, body.ProviderId, body.AmountMinor, body.Currency, body.Reason, body.Deadline, ctx.RequestAborted);
            return Results.Ok(new { disputeId });
        });

        // ---------- Cases (PV-44) ----------

        app.MapPost("/payvouch/cases", async (OpenCaseBody body, HttpContext ctx, CaseStore cases, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var caseId = await cases.OpenAsync(TenantContext.Create(o.TenantId), body.OperationId,
                body.CaseType, body.Deadline, DateTimeOffset.UtcNow, ctx.RequestAborted);
            return Results.Ok(new { caseId });
        });

        app.MapGet("/payvouch/cases/{caseId:guid}", async (Guid caseId, HttpContext ctx, CaseStore cases, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var c = await cases.GetAsync(TenantContext.Create(o.TenantId), caseId, ctx.RequestAborted);
            if (c is null) return Results.NotFound();
            var events = await cases.GetEventsAsync(TenantContext.Create(o.TenantId), caseId, ctx.RequestAborted);
            return Results.Ok(new { c.CaseId, c.OperationId, c.CaseType, c.Status, c.Deadline, c.OpenedAt,
                timeline = events.Select(e => new { e.Seq, e.EventType, e.Detail, e.OccurredAt }) });
        });

        app.MapPost("/payvouch/cases/{caseId:guid}/close", async (Guid caseId, HttpContext ctx, CaseStore cases, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var closed = await cases.CloseAsync(TenantContext.Create(o.TenantId), caseId, ctx.RequestAborted);
            return closed ? Results.Ok(new { closed = true }) : Results.NotFound();
        });

        app.MapGet("/payvouch/cases/{caseId:guid}/export", async (Guid caseId, string format, HttpContext ctx,
            CaseStore cases, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var c = await cases.GetAsync(TenantContext.Create(o.TenantId), caseId, ctx.RequestAborted);
            if (c is null) return Results.NotFound();
            var events = await cases.GetEventsAsync(TenantContext.Create(o.TenantId), caseId, ctx.RequestAborted);
            var record = new CaseRecord($"case_{c.CaseId:N}", c.OperationId?.ToString() ?? "", c.CaseType,
                c.OpenedAt, c.Deadline, c.Status);
            var timeline = events.Select(e => new TimelineEntry(e.OccurredAt, e.EventType, e.Detail)).ToList();
            var content = format.Equals("csv", StringComparison.OrdinalIgnoreCase)
                ? CaseExport.ExportCsv(record, timeline)
                : CaseExport.ExportJson(record, timeline);
            var contentType = format.Equals("csv", StringComparison.OrdinalIgnoreCase) ? "text/csv" : "application/json";
            return Results.Text(content, contentType);
        });

        // ---------- Billing (PV-53) ----------

        app.MapPost("/payvouch/billing/schedules", async (BillingScheduleBody body, HttpContext ctx, BillingStore billing, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var scheduleId = await billing.CreateAsync(TenantContext.Create(o.TenantId), body.CustomerRef, body.PayeeRef,
                body.AmountMinor, body.Currency, body.Frequency, body.StartDate, body.ConsentRef, ctx.RequestAborted);
            return Results.Ok(new { scheduleId });
        });

        app.MapGet("/payvouch/billing/schedules", async (HttpContext ctx, BillingStore billing, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var list = await billing.ListAsync(TenantContext.Create(o.TenantId), ctx.RequestAborted);
            return Results.Ok(list);
        });

        app.MapPost("/payvouch/billing/schedules/{scheduleId:guid}/status", async (Guid scheduleId, BillingStatusBody body, HttpContext ctx,
            BillingStore billing, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var ok = await billing.SetStatusAsync(TenantContext.Create(o.TenantId), scheduleId, body.Status, ctx.RequestAborted);
            return ok ? Results.Ok(new { status = body.Status }) : Results.NotFound();
        });

        app.MapPost("/payvouch/billing/invoices", async (InvoiceBody body, HttpContext ctx,
            BillingStore billing, PayVouchFacade facade, IProviderAdapter adapter, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var tenant = TenantContext.Create(o.TenantId);
            var schedule = await billing.GetAsync(tenant, body.ScheduleId, ctx.RequestAborted);
            if (schedule is null) return Results.NotFound();
            if (schedule.Status != "ACTIVE") return Results.UnprocessableEntity(new { error = "schedule not active" });

            var billingSchedule = new BillingSchedule(schedule.ScheduleId.ToString("N"), schedule.CustomerRef,
                schedule.PayeeRef, schedule.AmountMinor, schedule.Currency, schedule.Frequency,
                schedule.StartDate.ToDateTime(TimeOnly.MinValue, DateTimeKind.Utc), schedule.ConsentRef);
            if (!RecurringBilling.HasValidConsent(billingSchedule, body.ConsentRef))
                return Results.UnprocessableEntity(new { error = "consent required" });

            var invoice = RecurringBilling.GenerateInvoice(billingSchedule, body.Period);
            var dunning = RecurringBilling.GetDunningStage(body.FailureCount);

            // Charge through the facade with the invoice identity as idempotency key.
            var intent = PaymentIntent.Create(o.TenantId, Money.Of(schedule.AmountMinor, schedule.Currency),
                schedule.CustomerRef, schedule.PayeeRef, $"invoice {body.Period}", DefaultBillingMethods);
            var charge = await facade.ChargeAsync(tenant, invoice.InvoiceId, intent, adapter, ctx.RequestAborted);
            return Results.Ok(new { invoice, dunning = dunning.ToString(), charge = new { charge.PublicRef, charge.Outcome } });
        });

        // ---------- Method references / tokenisation (PV-34) ----------

        app.MapPost("/payvouch/methods", async (MethodBody body, HttpContext ctx, MethodReferenceStore methods, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var referenceId = await methods.CreateAsync(TenantContext.Create(o.TenantId), body.Provider, body.ProviderToken, ctx.RequestAborted);
            return Results.Ok(new { referenceId });
        });

        app.MapPost("/payvouch/methods/{referenceId}/resolve", async (string referenceId, HttpContext ctx, MethodReferenceStore methods, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var resolved = await methods.ResolveAsync(TenantContext.Create(o.TenantId), referenceId, ctx.RequestAborted);
            return resolved is null ? Results.NotFound() : Results.Ok(new { resolved.Value.Provider, resolved.Value.Token });
        });

        app.MapPost("/payvouch/methods/{referenceId}/revoke", async (string referenceId, HttpContext ctx, MethodReferenceStore methods, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var ok = await methods.RevokeAsync(TenantContext.Create(o.TenantId), referenceId, ctx.RequestAborted);
            return ok ? Results.Ok(new { revoked = true }) : Results.NotFound();
        });

        app.MapDelete("/payvouch/methods/{referenceId}", async (string referenceId, HttpContext ctx, MethodReferenceStore methods, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var ok = await methods.DeleteAsync(TenantContext.Create(o.TenantId), referenceId, ctx.RequestAborted);
            return ok ? Results.Ok(new { deleted = true }) : Results.NotFound();
        });

        app.MapGet("/payvouch/methods/hosted-fields/{provider}", (string provider, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            try
            {
                var config = new DefaultHostedFields().GetConfig(provider);
                return Results.Ok(config);
            }
            catch (InvalidOperationException ex) { return Results.UnprocessableEntity(new { error = ex.Message }); }
        });

        // ---------- ISO 20022 (PV-25) ----------

        app.MapPost("/payvouch/iso20022/messages", (IsoMessageBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var message = Iso20022Mapper.FromIntent(body.MessageId, body.EndToEndId, body.AmountMinor, body.Currency,
                body.DebtorName, body.CreditorName, body.DebtorAccount, body.CreditorAccount, body.RemittanceInfo);
            return Results.Ok(new { xml = Iso20022Mapper.ToXml(message) });
        });

        app.MapPost("/payvouch/iso20022/validate", (IsoValidateBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var message = new Iso20022Message(body.MessageId, body.EndToEndId, body.AmountMinor, body.Currency,
                body.DebtorName, body.CreditorName, body.DebtorAccount, body.CreditorAccount, body.RemittanceInfo);
            var error = Iso20022Validator.Validate(message, body.Corridor);
            return error is null ? Results.Ok(new { valid = true }) : Results.UnprocessableEntity(new { error });
        });

        app.MapPost("/payvouch/iso20022/parse", async (HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            using var reader = new StreamReader(ctx.Request.Body);
            var xml = await reader.ReadToEndAsync(ctx.RequestAborted);
            var message = Iso20022Mapper.FromXml(xml);
            return message is null ? Results.BadRequest(new { error = "invalid_message" }) : Results.Ok(message);
        });

        // ---------- On-chain verification (PV-50) ----------

        app.MapPost("/payvouch/chain/verify", (ChainVerifyBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var transfer = new OnChainTransfer(body.TxHash, body.Chain, body.Asset, body.From, body.To,
                body.AmountMinor, body.Confirmations, body.Reorged);
            var ok = OnChainVerification.Verify(transfer, body.ExpectedTo, body.ExpectedAmountMinor);
            return Results.Ok(new { verified = ok });
        });

        // ---------- Custody (PV-51) ----------

        app.MapPost("/payvouch/custody/sign", async (CustodySignBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.CustodyProvider is null) return Results.Problem("no custody provider configured", statusCode: 501);
            var request = CustodyAdapter.CreateRequest(body.IntentDigest, body.Payload,
                o.CustodyProviderName ?? "default", DateTimeOffset.UtcNow);
            var response = await CustodyAdapter.RequestSignatureAsync(o.CustodyProvider, request,
                body.ApprovedDigest, body.MultiPartyApproved, ctx.RequestAborted);
            return response is null
                ? Results.UnprocessableEntity(new { error = "policy not satisfied" })
                : Results.Ok(response);
        });

        // ---------- Stablecoin (PV-52) ----------

        app.MapPost("/payvouch/stablecoin/check", (StablecoinBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var entry = StablecoinPolicy.DefaultAllowList.FirstOrDefault(e =>
                string.Equals(e.Asset, body.Asset, StringComparison.OrdinalIgnoreCase));
            var allowed = StablecoinPolicy.IsAllowed(body.Asset, entry, body.PriceFeed, body.StatusFeed, DateTimeOffset.UtcNow);
            var pause = StablecoinPolicy.ShouldPause(body.Asset, body.PriceFeed, body.StatusFeed, DateTimeOffset.UtcNow);
            return Results.Ok(new { allowed, pause });
        });

        // ---------- Post-quantum (PV-36) ----------

        app.MapGet("/payvouch/pq/inventory", (HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            return Results.Ok(new { inventory = PqReadiness.Inventory, measurements = PqReadiness.Measure() });
        });

        app.MapPost("/payvouch/pq/sign", (PqSignBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            using var keyPair = HybridKeyPair.Generate();
            var data = System.Text.Encoding.UTF8.GetBytes(body.Data);
            var signature = keyPair.Sign(data);
            return Results.Ok(new { signature, publicKey = Convert.ToBase64String(keyPair.ExportPublicKey()) });
        });

        app.MapPost("/payvouch/pq/verify", (PqVerifyBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var data = System.Text.Encoding.UTF8.GetBytes(body.Data);
            var signature = new HybridSignature(body.ClassicalSignature, body.PqSignature, HybridKeyPair.AlgorithmId);
            var ok = HybridKeyPair.Verify(data, signature, Convert.FromBase64String(body.PublicKey));
            return Results.Ok(new { verified = ok });
        });

        // ---------- Incident replay (IN-08) ----------

        app.MapPost("/payvouch/replay/export", async (ReplayBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var events = body.Events.Select(e => new TimelineEvent(e.At, e.Type, e.Data)).ToList();
            var redacted = IncidentReplay.ExportRedactedTimeline(events);
            var scenario = IncidentReplay.CreateScenario(redacted, body.Reviewed);
            return Results.Ok(new { scenario, events = IncidentReplay.Replay(scenario) });
        });

        // ---------- Recovery blueprint (PV-49) ----------

        app.MapGet("/payvouch/recovery/blueprint", (HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var rules = RecoveryBlueprint.DefaultRules;
            return Results.Ok(new { rules.BackupInterval, rules.RestoreTestInterval, rules.AutomaticFailover });
        });

        // ---------- Devices (PV-26) ----------

        app.MapPost("/payvouch/devices/intent", (DeviceIntentBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var intent = DeviceIntegration.CreateIntent(body.DeviceId, body.AmountMinor, body.Currency,
                body.PayeeRef, body.SessionId, DateTimeOffset.UtcNow);
            return Results.Ok(intent);
        });

        app.MapPost("/payvouch/devices/attest", (DeviceAttestBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.DeviceAttestationKey is null or { Length: 0 })
                return Results.Problem("no attestation key configured", statusCode: 501);
            var result = DeviceIntegration.VerifyAttestation(body.DeviceId, body.Platform, body.AttestationToken, o.DeviceAttestationKey);
            return Results.Ok(result);
        });

        app.MapPost("/payvouch/devices/confirm", (DeviceConfirmBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var intent = new DeviceIntent(body.IntentId, body.DeviceId, body.AmountMinor, body.Currency,
                body.PayeeRef, body.SessionId, body.CreatedAt, body.Attested);
            var ok = DeviceIntegration.ConfirmAmount(intent, body.ConfirmedAmountMinor);
            return Results.Ok(new { confirmed = ok });
        });

        // ---------- Customer actions (PV-24) ----------

        app.MapPost("/payvouch/actions", (ActionBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            try
            {
                var action = ActionOrchestrator.CreateAction(body.Kind, body.Url, body.OperationRef,
                    body.Ttl, body.AllowedHosts);
                return Results.Ok(action);
            }
            catch (ArgumentException ex) { return Results.BadRequest(new { error = ex.Message }); }
        });

        app.MapPost("/payvouch/actions/return", (ActionReturnBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var action = new CustomerAction(body.ActionId, body.Kind, body.Url, body.ExpiresAt,
                body.ResumptionCode, body.OperationRef);
            var ok = ActionOrchestrator.ValidateReturn(action, body.ResumptionCode, DateTimeOffset.UtcNow);
            return Results.Ok(new { valid = ok });
        });

        // ---------- Evidence receipts (IN-03) ----------

        app.MapPost("/payvouch/evidence/receipts", (ReceiptBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.EvidenceReceiptSecret is null) return Results.Problem("no receipt secret configured", statusCode: 501);
            var records = body.Records.Select(r => new EvidenceRecord(r.Type, r.Id, r.Data)).ToList();
            var receipt = EvidenceReceiptService.Create(records, o.EvidenceReceiptSecret);
            return Results.Ok(receipt);
        });

        app.MapPost("/payvouch/evidence/receipts/verify", (ReceiptVerifyBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.EvidenceReceiptSecret is null) return Results.Problem("no receipt secret configured", statusCode: 501);
            var receipt = new EvidenceReceipt(body.ReceiptId, body.Records.Select(r => new EvidenceRecord(r.Type, r.Id, r.Data)).ToList(),
                body.Signature, body.Salt);
            var ok = EvidenceReceiptService.Verify(receipt, o.EvidenceReceiptSecret);
            return Results.Ok(new { verified = ok });
        });

        // ---------- Conformance check (IN-04) ----------

        app.MapPost("/payvouch/conformance/check", (ConformanceBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var stage = Enum.Parse<CheckStage>(body.Stage, ignoreCase: true);
            var expected = body.ExpectedDifferences?.Select(d => new ExpectedDifference(d.Field, d.ExpectedValue, d.Reason)).ToList()
                ?? new List<ExpectedDifference>();
            var result = IntentToSettlementCheck.Check(stage, body.ApprovedAmount, body.ApprovedCurrency,
                body.ObservedAmount, body.ObservedCurrency, expected);
            return Results.Ok(result);
        });

        // ---------- Risk / screening / payee / policy helpers ----------

        app.MapPost("/payvouch/risk/evaluate", (RiskBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.RiskEngine is null) return Results.Problem("no risk engine configured", statusCode: 501);
            var signals = body.Signals?.Select(s => new RiskSignal(s.Name, s.Source, s.Value, s.Age)).ToList()
                ?? new List<RiskSignal>();
            var decision = o.RiskEngine.Evaluate(body.AmountMinor, signals, body.IsHighValue, body.Currency);
            return Results.Ok(decision);
        });

        app.MapPost("/payvouch/screening/{partyRef}", async (string partyRef, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.ScreeningAdapter is null) return Results.Problem("no screening adapter configured", statusCode: 501);
            var service = new ScreeningService(o.ScreeningAdapter);
            var result = await service.ScreenAsync(partyRef, ctx.RequestAborted);
            return Results.Ok(new { result, canProceed = ScreeningService.CanProceed(partyRef, result) });
        });

        app.MapPost("/payvouch/payee/verify", async (PayeeBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.NameEnquiryAdapter is null) return Results.Problem("no name-enquiry adapter configured", statusCode: 501);
            var result = await PayeeVerifier.VerifyAsync(o.NameEnquiryAdapter, body.AccountNumber, body.BankCode,
                body.ExpectedName, ctx.RequestAborted);
            return Results.Ok(result);
        });

        app.MapGet("/payvouch/policy/rules", (HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.Jurisdiction is null) return Results.Problem("no jurisdiction profile configured", statusCode: 501);
            var rules = PolicyEngine.GetActiveRules(o.Jurisdiction, DateTimeOffset.UtcNow);
            return Results.Ok(rules);
        });

        // ---------- Mandate / budget / fuse / routing / settlement helpers ----------

        app.MapPost("/payvouch/mandates/check", (MandateCheckBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var mandate = new Mandate(body.MandateId, body.PrincipalRef, body.AgentRef, body.MaxPerPaymentMinor,
                body.MaxPerPeriodMinor, body.AllowedPayee, body.AllowedCategory, body.ExpiresAt, body.DeviceId,
                body.ApprovalThresholdMinor, body.Revoked);
            var request = new MandateRequest(body.MandateId, body.AmountMinor, body.PayeeRef, body.Category,
                body.DeviceId, DateTimeOffset.UtcNow);
            var within = MandateService.IsWithinLimits(mandate, request, body.PeriodTotalMinor);
            var approval = MandateService.RequiresApproval(mandate, request);
            return Results.Ok(new { within, approvalRequired = approval });
        });

        app.MapPost("/payvouch/budget/check", (BudgetCheckBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.Budget is null || o.Budget.GetState(body.MandateId) is null)
                return Results.Problem("no budget bound for mandate", statusCode: 501);
            var mandate = new Mandate(body.MandateId, "", "", long.MaxValue, long.MaxValue, null, null,
                DateTimeOffset.MaxValue, null, 0);
            var request = new MandateRequest(body.MandateId, body.AmountMinor, "", null, null, DateTimeOffset.UtcNow);
            var canProceed = o.Budget.CanProceed(mandate, request, body.PeriodTotalMinor);
            return Results.Ok(new { canProceed, state = o.Budget.GetState(body.MandateId) });
        });

        app.MapPost("/payvouch/fuse/check", (FuseCheckBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.Fuse is null) return Results.Problem("no fuse configured", statusCode: 501);
            var allowed = o.Fuse.CanPayout(body.PayeeRef, body.AmountMinor, DateTimeOffset.UtcNow);
            return Results.Ok(new { allowed, state = o.Fuse.State.ToString() });
        });

        app.MapPost("/payvouch/routing/select", (RoutingBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var candidates = body.Candidates.Select(c => new RoutingCandidate(c.ProviderId, c.Eligible,
                c.CostMinor, c.SuccessRate, c.Healthy)).ToList();
            var decision = RoutingPolicy.SelectProvider(candidates);
            return decision is null ? Results.UnprocessableEntity(new { error = "no eligible provider" })
                : Results.Ok(decision);
        });

        app.MapPost("/payvouch/settlement/check", (SettlementBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.FinalityProfile is null) return Results.Problem("no finality profile configured", statusCode: 501);
            var stage = Enum.Parse<SettlementStage>(body.Stage, ignoreCase: true);
            var mayRelease = FinalityModel.MayRelease(o.FinalityProfile, stage, body.AmountMinor, body.RiskLimitMinor);
            var canReverse = FinalityModel.CanReverse(o.FinalityProfile, stage, body.SettledAt, DateTimeOffset.UtcNow);
            return Results.Ok(new { mayRelease, canReverse });
        });

        // ---------- Auth helpers (PV-27/28/30) ----------

        app.MapPost("/payvouch/auth/challenge", (AuthChallengeBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var binding = new AuthorizationBinding(body.AmountMinor, body.Currency, body.PayeeRef,
                body.MerchantRef, body.OperationRef);
            var challenge = TransactionAuthorization.CreateChallenge(binding, body.Ttl);
            return Results.Ok(challenge);
        });

        app.MapPost("/payvouch/auth/verify", (AuthVerifyBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var binding = new AuthorizationBinding(body.AmountMinor, body.Currency, body.PayeeRef,
                body.MerchantRef, body.OperationRef);
            var approval = new AuthorizationApproval(body.ApprovalId, body.Digest, body.Nonce,
                body.ApprovedAt, body.ExpiresAt, body.Used);
            var ok = TransactionAuthorization.VerifyBeforeExecution(approval, binding, DateTimeOffset.UtcNow);
            return Results.Ok(new { verified = ok });
        });

        app.MapPost("/payvouch/auth/stepup", async (StepUpBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            if (o.IdentityProvider is null) return Results.Problem("no identity provider configured", statusCode: 501);
            var required = StepUpPolicy.RequiresStepUp(body.AmountMinor, body.IsSensitiveOperation, body.Currency);
            if (!required) return Results.Ok(new { required = false, success = true });
            var result = await StepUpPolicy.OrchestrateStepUpAsync(o.IdentityProvider, body.UserRef,
                body.AmountMinor, body.IsSensitiveOperation, body.Currency, ctx.RequestAborted);
            return Results.Ok(new { required = true, result });
        });

        // ---------- Reconciliation (PV-18) ----------

        app.MapPost("/payvouch/recon/import", async (HttpContext ctx, ReconStore recon, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            using var reader = new StreamReader(ctx.Request.Body);
            var xml = await reader.ReadToEndAsync(ctx.RequestAborted);
            IReadOnlyList<SettlementRecord> records;
            try { records = Camt053Importer.Import(xml); }
            catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
            return Results.Ok(new { imported = records.Count, records });
        });

        app.MapPost("/payvouch/recon/match", (ReconMatchBody body, HttpContext ctx, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var external = body.External.Select(r => new SettlementRecord(r.Reference, r.AmountMinor, r.Currency, r.Date, r.Source)).ToList();
            var internalRecords = body.Internal.Select(r => new ReconciliationMatcher.InternalRecord(r.Reference, r.AmountMinor, r.Currency, r.Date)).ToList();
            var breaks = ReconciliationMatcher.Match(external, internalRecords);
            return Results.Ok(new { breaks = breaks.Count, items = breaks });
        });

        app.MapPost("/payvouch/recon/breaks", async (ReconBreakBody body, HttpContext ctx, ReconStore recon, PayVouchOpsOptions o) =>
        {
            if (!Auth(ctx, o)) return Results.Unauthorized();
            var breakId = await recon.RecordBreakAsync(TenantContext.Create(o.TenantId), null,
                new ReconBreak(body.Classification, body.Owner, 0, body.Reference, body.AmountMinor, body.Currency, body.Evidence),
                ctx.RequestAborted);
            return Results.Ok(new { breakId });
        });

        return app;
    }

    private static bool Auth(HttpContext ctx, PayVouchOpsOptions o)
    {
        if (o.ApiKey is null) return true;
        if (!ctx.Request.Headers.TryGetValue("X-PayVouch-Key", out var provided) || provided.Count != 1)
            return false;
        var expected = System.Text.Encoding.UTF8.GetBytes(o.ApiKey);
        var actual = System.Text.Encoding.UTF8.GetBytes(provided[0]!);
        return expected.Length == actual.Length
            && System.Security.Cryptography.CryptographicOperations.FixedTimeEquals(actual, expected);
    }

    // ---------- Request bodies ----------

    public sealed record ResolveBody(string OperatorId, string Reason, string TargetState);
    public sealed record ConfirmBody(long AmountMinor, string Currency, string? ProviderRef);
    public sealed record RefundBody(Guid OperationId, string PublicRef, long AmountMinor, string Currency);
    public sealed record DisputeBody(Guid OperationId, string ProviderId, long AmountMinor, string Currency, string Reason, DateTimeOffset Deadline);
    public sealed record OpenCaseBody(Guid? OperationId, string CaseType, TimeSpan Deadline);
    public sealed record BillingScheduleBody(string CustomerRef, string PayeeRef, long AmountMinor, string Currency, string Frequency, DateOnly StartDate, string? ConsentRef);
    public sealed record BillingStatusBody(string Status);
    public sealed record InvoiceBody(Guid ScheduleId, string Period, string? ConsentRef, int FailureCount = 0);
    public sealed record MethodBody(string Provider, string ProviderToken);
    public sealed record IsoMessageBody(string MessageId, string EndToEndId, long AmountMinor, string Currency,
        string DebtorName, string CreditorName, string DebtorAccount, string CreditorAccount, string? RemittanceInfo);
    public sealed record IsoValidateBody(string MessageId, string EndToEndId, long AmountMinor, string Currency,
        string DebtorName, string CreditorName, string DebtorAccount, string CreditorAccount, string? RemittanceInfo, string Corridor);
    public sealed record ChainVerifyBody(string TxHash, string Chain, string Asset, string From, string To,
        long AmountMinor, int Confirmations, bool Reorged, string ExpectedTo, long ExpectedAmountMinor);
    public sealed record CustodySignBody(string IntentDigest, string Payload, string ApprovedDigest, bool MultiPartyApproved);
    public sealed record StablecoinBody(string Asset, PriceFeed? PriceFeed, StatusFeed? StatusFeed);
    public sealed record PqSignBody(string Data);
    public sealed record PqVerifyBody(string Data, string ClassicalSignature, string PqSignature, string PublicKey);
    public sealed record ReplayBody(List<ReplayEventBody> Events, bool Reviewed);
    public sealed record ReplayEventBody(DateTimeOffset At, string Type, string Data);
    public sealed record DeviceIntentBody(string DeviceId, long AmountMinor, string Currency, string PayeeRef, string SessionId);
    public sealed record DeviceAttestBody(string DeviceId, string Platform, string? AttestationToken);
    public sealed record DeviceConfirmBody(string IntentId, string DeviceId, long AmountMinor, string Currency,
        string PayeeRef, string SessionId, DateTimeOffset CreatedAt, bool Attested, long ConfirmedAmountMinor);
    public sealed record ActionBody(ActionKind Kind, string Url, string OperationRef, TimeSpan Ttl, IReadOnlyList<string>? AllowedHosts);
    public sealed record ActionReturnBody(string ActionId, ActionKind Kind, string Url, DateTimeOffset ExpiresAt,
        string ResumptionCode, string OperationRef);
    public sealed record ReceiptBody(List<ReceiptRecordBody> Records);
    public sealed record ReceiptRecordBody(string Type, string Id, string Data);
    public sealed record ReceiptVerifyBody(string ReceiptId, List<ReceiptRecordBody> Records, string Signature, string Salt);
    public sealed record ConformanceBody(string Stage, string ApprovedAmount, string ApprovedCurrency,
        string ObservedAmount, string ObservedCurrency, List<ExpectedDiffBody>? ExpectedDifferences);
    public sealed record ExpectedDiffBody(string Field, string ExpectedValue, string Reason);
    public sealed record RiskBody(long AmountMinor, string? Currency, bool IsHighValue, List<RiskSignalBody>? Signals);
    public sealed record RiskSignalBody(string Name, string Source, double Value, TimeSpan Age);
    public sealed record PayeeBody(string AccountNumber, string? BankCode, string ExpectedName);
    public sealed record MandateCheckBody(string MandateId, string PrincipalRef, string AgentRef,
        long MaxPerPaymentMinor, long MaxPerPeriodMinor, string? AllowedPayee, string? AllowedCategory,
        DateTimeOffset ExpiresAt, string? DeviceId, long ApprovalThresholdMinor, bool Revoked,
        long AmountMinor, string PayeeRef, string? Category, long PeriodTotalMinor);
    public sealed record BudgetCheckBody(string MandateId, long AmountMinor, long PeriodTotalMinor);
    public sealed record FuseCheckBody(string PayeeRef, long AmountMinor);
    public sealed record RoutingBody(List<RoutingCandidateBody> Candidates);
    public sealed record RoutingCandidateBody(string ProviderId, bool Eligible, long CostMinor, double SuccessRate, bool Healthy);
    public sealed record SettlementBody(string Stage, long AmountMinor, long RiskLimitMinor, DateTimeOffset SettledAt);
    public sealed record AuthChallengeBody(long AmountMinor, string Currency, string PayeeRef, string MerchantRef,
        string OperationRef, TimeSpan Ttl);
    public sealed record AuthVerifyBody(string ApprovalId, string Digest, string Nonce, DateTimeOffset ApprovedAt,
        DateTimeOffset ExpiresAt, bool Used, long AmountMinor, string Currency, string PayeeRef, string MerchantRef, string OperationRef);
    public sealed record StepUpBody(string UserRef, long AmountMinor, bool IsSensitiveOperation, string? Currency);
    public sealed record ReconMatchBody(List<ReconExternalBody> External, List<ReconInternalBody> Internal);
    public sealed record ReconExternalBody(string Reference, long AmountMinor, string Currency, DateOnly Date, string Source);
    public sealed record ReconInternalBody(string Reference, long AmountMinor, string Currency, DateOnly Date);
    public sealed record ReconBreakBody(string Classification, string Owner, string? Reference, long? AmountMinor, string? Currency, string Evidence);
}
