using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Confirms an operation server-side before changing money state. Compares amount, currency
/// and reference on confirmation; any mismatch holds the operation (quarantine).
/// </summary>
public sealed class PaymentConfirmer
{
    private readonly OperationStore _operations;
    private readonly string _connectionString;

    public PaymentConfirmer(OperationStore operations, string connectionString)
    {
        _operations = operations;
        _connectionString = connectionString;
    }

    public async Task<string> ConfirmAsync(TenantContext tenant, Guid operationId, IProviderAdapter adapter,
        ProviderProfile profile, MoneyAmount expectedAmount, CancellationToken cancellationToken = default)
    {
        var state = await _operations.GetOperationStateAsync(tenant, operationId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("Operation not found.");
        if (state.ExecutionState != "UNKNOWN")
            return state.ExecutionState;

        var attempt = await _operations.GetLatestAttemptAsync(tenant, operationId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("No attempt to confirm.");

        var status = await adapter.QueryStatusAsync(attempt.ProviderRequestRef, cancellationToken).ConfigureAwait(false);

        // Compare amount, currency and reference on confirmation. Mismatch holds the operation.
        var mismatch =
            (status.AmountMinor.HasValue && status.AmountMinor.Value != expectedAmount.MinorUnits) ||
            (status.Currency is not null && !string.Equals(status.Currency, expectedAmount.Currency.Code, StringComparison.Ordinal)) ||
            (status.ProviderRef is not null && attempt.ProviderRef is not null && status.ProviderRef != attempt.ProviderRef);
        if (mismatch)
        {
            await _operations.QuarantineAsync(tenant, operationId, state.RowVersion,
                "confirmation mismatch: amount/currency/reference", cancellationToken).ConfigureAwait(false);
            return "QUARANTINED";
        }

        var resolver = new OutcomeResolver(_operations, _connectionString);
        return await resolver.ResolveAsync(tenant, operationId, adapter, profile, cancellationToken).ConfigureAwait(false);
    }
}
