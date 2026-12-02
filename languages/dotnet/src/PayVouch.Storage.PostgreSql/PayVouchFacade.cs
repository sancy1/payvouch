using System.Diagnostics;
using System.Text.Json;
using PayVouch.Core.Audit;
using PayVouch.Core.Evidence;
using PayVouch.Core.Execution;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Intents;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Observability;
using PayVouch.Core.Operations;
using PayVouch.Core.Pipeline;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Result of a charge. <see cref="RejectionReason"/> is set when a pre-dispatch
/// check refused the payment (outcome is then <see cref="OutcomeKind.Rejected"/>).
/// <see cref="EvidenceReceiptJson"/> carries a portable evidence receipt (IN-03)
/// when the facade was configured with a receipt secret.
/// </summary>
public sealed record ChargeResult(string PublicRef, Guid OperationId, OutcomeKind Outcome,
    NextAction? NextAction, string? RejectionReason = null, string? EvidenceReceiptJson = null);

/// <summary>
/// Optional facade configuration: pre-dispatch pipeline, shadow auditor and
/// evidence-receipt secret. Immutable — the facade exposes no state setters.
/// </summary>
public sealed record FacadeConfig(
    ChargePipeline? Pipeline = null,
    ShadowAuditor? Auditor = null,
    string? EvidenceReceiptSecret = null);

/// <summary>
/// Developer facade: safe behaviour is the easy path. One call to charge; no refund, retry
/// or state-setter methods exist. Idempotency key is required.
/// </summary>
public sealed class PayVouchFacade
{
    private readonly string _connectionString;
    private readonly PostgresIntentStore _intents;
    private readonly IdempotencyStore _idempotency;
    private readonly ExecutionEngine _engine;
    private readonly OperationStore _operations;

    /// <summary>Optional pre-dispatch check pipeline (PV-21..PV-52, IN-05/06). Null = Phase 1-2 behaviour.</summary>
    public ChargePipeline? Pipeline { get; }

    /// <summary>Optional shadow auditor (IN-07). Observes requests/transitions; never blocks.</summary>
    public ShadowAuditor? Auditor { get; }

    /// <summary>Optional secret for portable evidence receipts (IN-03). Null = no receipt.</summary>
    public string? EvidenceReceiptSecret { get; }

    public PayVouchFacade(string connectionString, FacadeConfig? config = null)
    {
        _connectionString = connectionString;
        _intents = new PostgresIntentStore(connectionString);
        _idempotency = new IdempotencyStore(connectionString);
        _operations = new OperationStore(connectionString);
        _engine = new ExecutionEngine(_operations);
        Pipeline = config?.Pipeline;
        Auditor = config?.Auditor;
        EvidenceReceiptSecret = config?.EvidenceReceiptSecret;
    }

    /// <summary>Creates the intent, reserves the idempotency key and executes once.</summary>
    public Task<ChargeResult> ChargeAsync(TenantContext tenant, string idemKey, PaymentIntent intent,
        IProviderAdapter adapter, CancellationToken cancellationToken = default) =>
        ChargeAsync(tenant, idemKey, intent, adapter, null, cancellationToken);

    /// <summary>
    /// Creates the intent, reserves the idempotency key, runs the configured
    /// pre-dispatch pipeline, then executes once. A pipeline refusal transitions the
    /// operation to REJECTED (preflight_rejected) — nothing is dispatched.
    /// </summary>
    public async Task<ChargeResult> ChargeAsync(TenantContext tenant, string idemKey, PaymentIntent intent,
        IProviderAdapter adapter, ChargeContext? context, CancellationToken cancellationToken = default)
    {
        await _intents.SaveAsync(intent, cancellationToken).ConfigureAwait(false);
        var fingerprint = IdempotencyFingerprint.ForIntent("charge", intent, idemKey);
        var reservation = await _idempotency.ReserveAsync(tenant, idemKey, fingerprint, intent.IntentId, intent.Version, cancellationToken).ConfigureAwait(false);

        if (reservation.Kind == ReservationKind.Mismatch)
            throw new IdempotencyMismatchException();
        if (reservation.Kind == ReservationKind.Replay)
        {
            var existing = await _operations.GetOperationStateAsync(tenant, reservation.OperationId!.Value, cancellationToken).ConfigureAwait(false);
            return new ChargeResult(reservation.PublicRef!.Value, reservation.OperationId.Value,
                existing?.ExecutionState switch
                {
                    "SUCCEEDED" => OutcomeKind.Succeeded,
                    "REJECTED" => OutcomeKind.Rejected,
                    _ => OutcomeKind.Unknown,
                }, null);
        }

        var operationId = reservation.OperationId!.Value;
        var publicRef = reservation.PublicRef!.Value;

        // Pre-dispatch checks. A refusal terminates the operation as REJECTED;
        // nothing is ever sent to the provider.
        if (Pipeline is not null && context is not null)
        {
            try
            {
                await Pipeline.EvaluateAsync(tenant, intent.Amount, context, cancellationToken).ConfigureAwait(false);
            }
            catch (PreflightRejectedException ex)
            {
                var state = await _operations.GetOperationStateAsync(tenant, operationId, cancellationToken).ConfigureAwait(false);
                if (state is not null)
                {
                    await _operations.TransitionAsync(tenant, operationId, state.RowVersion,
                        LifecycleDimension.Execution, "CREATED", "preflight_rejected",
                        auditEventType: "preflight_rejected",
                        auditPayloadJson: JsonSerializer.Serialize(new { check = ex.Check, reason = ex.Reason }),
                        cancellationToken: cancellationToken).ConfigureAwait(false);
                }
                return new ChargeResult(publicRef, operationId, OutcomeKind.Rejected, null,
                    $"{ex.Check}: {ex.Reason}");
            }
        }

        var request = new InitiateRequest(
            publicRef, intent.Amount, intent.PayerRef, intent.PayeeRef, intent.Purpose,
            intent.Methods, intent.ExpiresAt);
        var sw = Stopwatch.StartNew();
        var outcome = await _engine.ExecuteAsync(tenant, operationId, adapter, request, cancellationToken: cancellationToken).ConfigureAwait(false);
        sw.Stop();

        if (context is not null)
            Pipeline?.RecordOutcome(context, intent.Amount, intent.PayeeRef, outcome.Kind,
                publicRef, outcome.ProviderRef, sw.Elapsed, Auditor);
        else
        {
            PaymentTelemetry.RecordOperation("charge", outcome.Kind.ToString(),
                outcome.ProviderRef, null, publicRef);
            PaymentTelemetry.RecordDuration(sw.Elapsed.TotalSeconds, "charge", outcome.ProviderRef);
        }

        var receiptJson = EvidenceReceiptSecret is not null
            ? BuildReceiptJson(intent, outcome, publicRef)
            : null;

        return new ChargeResult(publicRef, operationId, outcome.Kind, outcome.NextAction, null, receiptJson);
    }

    /// <summary>Builds a portable evidence receipt (IN-03) for the completed charge.</summary>
    private string BuildReceiptJson(PaymentIntent intent, Outcome outcome, string publicRef)
    {
        var records = new List<EvidenceRecord>
        {
            new("intent", intent.IntentId.ToString("D"), intent.Digest()),
            new("operation", publicRef, outcome.Kind.ToString()),
        };
        if (outcome.ProviderRef is not null)
            records.Add(new EvidenceRecord("provider_ref", publicRef, outcome.ProviderRef));
        var receipt = EvidenceReceiptService.Create(records, EvidenceReceiptSecret!);
        return JsonSerializer.Serialize(receipt);
    }

    /// <summary>Reads the current status of an operation by public reference.</summary>
    public async Task<Operation?> GetStatusAsync(TenantContext tenant, string publicRef, CancellationToken cancellationToken = default) =>
        await _operations.ResolveByPublicRefAsync(tenant, publicRef, cancellationToken).ConfigureAwait(false);

    /// <summary>Resolves an UNKNOWN operation via the outcome resolver.</summary>
    public async Task<string> ResolveAsync(TenantContext tenant, Guid operationId, IProviderAdapter adapter,
        ProviderProfile profile, CancellationToken cancellationToken = default)
    {
        var resolver = new OutcomeResolver(_operations, _connectionString);
        return await resolver.ResolveAsync(tenant, operationId, adapter, profile, cancellationToken).ConfigureAwait(false);
    }
}
