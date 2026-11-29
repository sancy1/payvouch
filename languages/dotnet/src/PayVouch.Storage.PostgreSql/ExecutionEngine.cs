using PayVouch.Core.Execution;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Operations;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Executes one provider call per operation: commits the attempt before dispatch,
/// applies a deadline, and maps every result to Succeeded/Rejected/Unknown.
/// Phase 1: no second attempt of any kind.
/// </summary>
public sealed class ExecutionEngine
{
    public static readonly TimeSpan DefaultTimeout = TimeSpan.FromSeconds(10);

    private readonly OperationStore _operations;

    public ExecutionEngine(OperationStore operations) => _operations = operations;

    public async Task<Outcome> ExecuteAsync(TenantContext tenant, Guid operationId, IProviderAdapter adapter,
        InitiateRequest request, TimeSpan? timeout = null, CancellationToken cancellationToken = default)
    {
        var state = await _operations.GetOperationStateAsync(tenant, operationId, cancellationToken: cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("Operation not found.");
        if (state.ExecutionState != "CREATED")
            throw new InvalidOperationException($"Operation is {state.ExecutionState}, not CREATED; no second attempt in Phase 1.");

        // Fence: CREATED -> IN_FLIGHT is the single dispatch gate (optimistic version).
        var version = state.RowVersion;
        await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "CREATED", "dispatch", cancellationToken: cancellationToken).ConfigureAwait(false);
        version++;

        // Commit the attempt before dispatch (INV-1), with a database-clock lease.
        var leaseSeconds = CrashRecoverySweeper.LeaseSeconds(timeout ?? DefaultTimeout);
        await _operations.SaveAttemptAsync(new Attempt(operationId, tenant.TenantId, 1, adapter.ProviderId,
            request.ProviderRequestRef, null, "DISPATCHING", version, leaseSeconds), cancellationToken: cancellationToken).ConfigureAwait(false);

        InitiateResult result;
        try
        {
            using var deadline = new CancellationTokenSource(timeout ?? DefaultTimeout);
            using var linked = CancellationTokenSource.CreateLinkedTokenSource(deadline.Token, cancellationToken);
            result = await adapter.InitiateAsync(request, linked.Token).ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is not OperationCanceledException || !cancellationToken.IsCancellationRequested)
        {
            // Any exception after dispatch is Unknown unless non-dispatch is proven. Phase 1: conservative Unknown.
            await _operations.UpdateAttemptAsync(tenant, operationId, 1, "UNKNOWN", null, cancellationToken: cancellationToken).ConfigureAwait(false);
            await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "IN_FLIGHT", "timeout_or_unclear", cancellationToken: cancellationToken).ConfigureAwait(false);
            return Outcome.Unknown(new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }

        if (result.Accepted)
        {
            await _operations.UpdateAttemptAsync(tenant, operationId, 1, "ANSWERED", result.ProviderRef, cancellationToken: cancellationToken).ConfigureAwait(false);
            if (result.NextAction is not null)
            {
                // Provider accepted but requires customer action (redirect etc.): the payment is
                // NOT complete. Lifecycle: IN_FLIGHT --provider_requires_action--> ACTION_REQUIRED.
                // Final outcome stays open until webhook/status confirms (OutcomeResolver).
                await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "IN_FLIGHT", "provider_requires_action", cancellationToken: cancellationToken).ConfigureAwait(false);
                return new Outcome(OutcomeKind.Unknown, result.ProviderRef, null, result.NextAction);
            }
            await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_success", cancellationToken: cancellationToken).ConfigureAwait(false);
            return Outcome.Succeeded(result.ProviderRef, result.NextAction);
        }

        if (result.Error?.Kind == ProviderErrorKind.Rejected)
        {
            await _operations.UpdateAttemptAsync(tenant, operationId, 1, "ANSWERED", null, cancellationToken: cancellationToken).ConfigureAwait(false);
            await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_rejection", cancellationToken: cancellationToken).ConfigureAwait(false);
            return Outcome.Rejected(result.Error);
        }

        // NotFound, timeout, unavailable, unknown: never a failure.
        await _operations.UpdateAttemptAsync(tenant, operationId, 1, "UNKNOWN", null, cancellationToken: cancellationToken).ConfigureAwait(false);
        await _operations.TransitionAsync(tenant, operationId, version, LifecycleDimension.Execution, "IN_FLIGHT", "timeout_or_unclear", cancellationToken: cancellationToken).ConfigureAwait(false);
        return Outcome.Unknown(result.Error);
    }
}
