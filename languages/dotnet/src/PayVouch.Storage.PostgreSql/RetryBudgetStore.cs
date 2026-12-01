using System.Text.Json;
using Npgsql;
using PayVouch.Core.Declines;
using PayVouch.Core.Evidence;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Retry budget store (PV-12). A budget bounds the number of retry attempts for an
/// operation within a window. Consumption is atomic; the budget is never exceeded
/// under concurrency. Every decision is audited in the evidence log.
/// </summary>
public sealed class RetryBudgetStore
{
    private readonly string _connectionString;
    private readonly PostgresEvidenceLog _evidence;

    public RetryBudgetStore(string connectionString)
    {
        _connectionString = connectionString;
        _evidence = new PostgresEvidenceLog(connectionString);
    }

    /// <summary>Conservative defaults (specification/budget.md, 2026-11-29).</summary>
    public const int DefaultMaxAttempts = 3;
    public static readonly TimeSpan DefaultWindow = TimeSpan.FromHours(24);

    /// <summary>
    /// Attempts to consume one retry from the budget. Returns true if consumed.
    /// Resets the window if it has elapsed. Audits the decision.
    /// </summary>
    public async Task<bool> TryConsumeAsync(
        TenantContext tenant, Guid operationId, int maxAttempts = DefaultMaxAttempts,
        TimeSpan? window = null, CancellationToken cancellationToken = default)
    {
        var windowSeconds = (window ?? DefaultWindow).TotalSeconds;
        var consumed = await ConsumeBudgetAsync(tenant, operationId, maxAttempts, windowSeconds, cancellationToken).ConfigureAwait(false);
        await _evidence.AppendAsync(tenant, consumed ? "retry_budget.consumed" : "retry_budget.exhausted",
            JsonSerializer.Serialize(new { operation_id = operationId, max_attempts = maxAttempts }),
            cancellationToken: cancellationToken).ConfigureAwait(false);
        return consumed;
    }

    private async Task<bool> ConsumeBudgetAsync(
        TenantContext tenant, Guid operationId, int maxAttempts, double windowSeconds, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Ensure the budget row exists.
        await using (var ensure = new NpgsqlCommand(
            """
            INSERT INTO retry_budget (tenant_id, operation_id, attempts_used, max_attempts, window_start)
            VALUES (@t, @o, 0, @m, now())
            ON CONFLICT (tenant_id, operation_id) DO NOTHING
            """, connection, transaction))
        {
            ensure.Parameters.AddWithValue("t", tenant.TenantId);
            ensure.Parameters.AddWithValue("o", operationId);
            ensure.Parameters.AddWithValue("m", maxAttempts);
            await ensure.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        // Reset window if elapsed, then consume atomically.
        int affected;
        await using (var consume = new NpgsqlCommand(
            """
            UPDATE retry_budget
            SET attempts_used = CASE WHEN window_start + make_interval(secs => @w) < now() THEN 1 ELSE attempts_used + 1 END,
                window_start = CASE WHEN window_start + make_interval(secs => @w) < now() THEN now() ELSE window_start END,
                max_attempts = @m,
                updated_at = now()
            WHERE tenant_id=@t AND operation_id=@o
              AND (window_start + make_interval(secs => @w) < now() OR attempts_used < max_attempts)
            """, connection, transaction))
        {
            consume.Parameters.AddWithValue("t", tenant.TenantId);
            consume.Parameters.AddWithValue("o", operationId);
            consume.Parameters.AddWithValue("m", maxAttempts);
            consume.Parameters.AddWithValue("w", windowSeconds);
            affected = await consume.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return affected == 1;
    }

    /// <summary>Decides whether a decline may be retried, consuming budget if so. Audits the decision.</summary>
    public async Task<RetryDecision> DecideAsync(
        TenantContext tenant, Guid operationId, string? providerCode, string? providerMessage,
        int maxAttempts = DefaultMaxAttempts, TimeSpan? window = null, CancellationToken cancellationToken = default)
    {
        var classification = DeclineClassifier.Classify(providerCode, providerMessage);
        if (!classification.MayRetry)
        {
            await _evidence.AppendAsync(tenant, "decline.decision",
                JsonSerializer.Serialize(new { operation_id = operationId, @class = classification.Class, may_retry = false, reason = classification.Reason }),
                cancellationToken: cancellationToken).ConfigureAwait(false);
            return new RetryDecision(false, classification, "decline class does not allow retry");
        }

        var consumed = await TryConsumeAsync(tenant, operationId, maxAttempts, window, cancellationToken).ConfigureAwait(false);
        await _evidence.AppendAsync(tenant, "decline.decision",
            JsonSerializer.Serialize(new { operation_id = operationId, @class = classification.Class, may_retry = consumed, reason = classification.Reason }),
            cancellationToken: cancellationToken).ConfigureAwait(false);
        return new RetryDecision(consumed, classification, consumed ? "retry scheduled within budget" : "retry budget exhausted");
    }
}

public sealed record RetryDecision(bool MayRetry, DeclineDecision Classification, string Reason);
