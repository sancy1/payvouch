using PayVouch.Core.Execution;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Intents;
using PayVouch.Core.Operations;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

public sealed record ChargeResult(string PublicRef, Guid OperationId, OutcomeKind Outcome, NextAction? NextAction);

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

    public PayVouchFacade(string connectionString)
    {
        _connectionString = connectionString;
        _intents = new PostgresIntentStore(connectionString);
        _idempotency = new IdempotencyStore(connectionString);
        _operations = new OperationStore(connectionString);
        _engine = new ExecutionEngine(_operations);
    }

    /// <summary>Creates the intent, reserves the idempotency key and executes once.</summary>
    public async Task<ChargeResult> ChargeAsync(TenantContext tenant, string idemKey, PaymentIntent intent,
        IProviderAdapter adapter, CancellationToken cancellationToken = default)
    {
        await _intents.SaveAsync(intent, cancellationToken).ConfigureAwait(false);
        var fingerprint = IdempotencyFingerprint.ForIntent("charge", intent, idemKey);
        var reservation = await _idempotency.ReserveAsync(tenant, idemKey, fingerprint, intent.IntentId, intent.Version, cancellationToken).ConfigureAwait(false);

        if (reservation.Kind == ReservationKind.Mismatch)
            throw new InvalidOperationException("Idempotency key reused with different content (422).");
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

        var request = new InitiateRequest(
            reservation.PublicRef!.Value, intent.Amount, intent.PayerRef, intent.PayeeRef, intent.Purpose,
            intent.Methods, intent.ExpiresAt);
        var outcome = await _engine.ExecuteAsync(tenant, reservation.OperationId!.Value, adapter, request, cancellationToken: cancellationToken).ConfigureAwait(false);
        return new ChargeResult(reservation.PublicRef.Value, reservation.OperationId.Value, outcome.Kind, outcome.NextAction);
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
