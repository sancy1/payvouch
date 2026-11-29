using System.Text.Json;
using Npgsql;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Operations;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Backoff schedule for resolution attempts (reads only; never writes money).</summary>
public static class ResolverSchedule
{
    private static readonly TimeSpan[] Delays =
    [
        TimeSpan.FromMinutes(1),
        TimeSpan.FromMinutes(5),
        TimeSpan.FromMinutes(15),
        TimeSpan.FromHours(1),
        TimeSpan.FromHours(6),
        TimeSpan.FromHours(24),
    ];

    public static TimeSpan NextDelay(int attempt) => Delays[Math.Min(attempt, Delays.Length - 1)];
}

/// <summary>An unresolved (UNKNOWN) operation with age, value and owner.</summary>
public sealed record UnresolvedOperation(Guid OperationId, PublicRef PublicRef, Guid TenantId,
    long AmountMinor, string Currency, TimeSpan Age, DateTimeOffset CreatedAt);

/// <summary>
/// Turns Unknown into a fact using status queries. Resolution reads; it never writes money.
/// NotExecuted only per profile rules; conflicting evidence opens a case (quarantine).
/// </summary>
public sealed class OutcomeResolver
{
    private readonly OperationStore _operations;
    private readonly string _connectionString;

    public OutcomeResolver(OperationStore operations, string connectionString)
    {
        _operations = operations;
        _connectionString = connectionString;
    }

    /// <summary>One resolution pass for an UNKNOWN operation. Returns the resulting execution state.</summary>
    public async Task<string> ResolveAsync(TenantContext tenant, Guid operationId, IProviderAdapter adapter,
        ProviderProfile profile, CancellationToken cancellationToken = default)
    {
        var state = await _operations.GetOperationStateAsync(tenant, operationId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("Operation not found.");
        // UNKNOWN and ACTION_REQUIRED are both resolvable via status query.
        if (state.ExecutionState is not ("UNKNOWN" or "ACTION_REQUIRED"))
            return state.ExecutionState; // nothing to resolve

        var attempt = await _operations.GetLatestAttemptAsync(tenant, operationId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("No attempt to resolve.");

        var status = await adapter.QueryStatusAsync(attempt.ProviderRequestRef, cancellationToken).ConfigureAwait(false);

        // Conflicting evidence opens a case: compare against the latest PRIOR evidence.
        var previousStatus = await LatestEvidenceStatusAsync(tenant, operationId, cancellationToken).ConfigureAwait(false);
        var conflicting = IsTerminal(previousStatus) && IsTerminal(status.Status) && previousStatus != status.Status;

        // Evidence record for every query.
        await WriteEvidenceAsync(tenant, operationId, status, cancellationToken).ConfigureAwait(false);

        if (conflicting)
        {
            await _operations.QuarantineAsync(tenant, operationId, state.RowVersion, "conflicting resolution evidence", cancellationToken).ConfigureAwait(false);
            return "QUARANTINED";
        }

        var (lifecycleEvent, targetState) = status.Status switch
        {
            "accepted" => ("confirmed_success", "SUCCEEDED"),
            "rejected" => ("confirmed_rejection", "REJECTED"),
            // conclusive_absence is only legal from UNKNOWN (lifecycle table).
            "not_found" when state.ExecutionState == "UNKNOWN" && IsNotFoundConclusive(profile) => ("conclusive_absence", "NOT_EXECUTED"),
            _ => (null, null),
        };

        if (lifecycleEvent is null)
        {
            // Inconclusive status: an ACTION_REQUIRED operation whose intent has expired moves to
            // UNKNOWN (expiry is not proof of non-payment; it stays resolvable).
            if (state.ExecutionState == "ACTION_REQUIRED" && await IsIntentExpiredAsync(tenant, state, cancellationToken).ConfigureAwait(false))
            {
                await _operations.TransitionAsync(tenant, operationId, state.RowVersion, LifecycleDimension.Execution,
                    "ACTION_REQUIRED", "action_expired", cancellationToken: cancellationToken).ConfigureAwait(false);
                return "UNKNOWN";
            }
            return state.ExecutionState; // inconclusive: stays in current state
        }

        await _operations.TransitionAsync(tenant, operationId, state.RowVersion, LifecycleDimension.Execution,
            state.ExecutionState, lifecycleEvent, cancellationToken: cancellationToken).ConfigureAwait(false);
        return targetState!;
    }

    /// <summary>True when the operation's intent has an expires_at in the past. Null expiry never expires.</summary>
    private async Task<bool> IsIntentExpiredAsync(TenantContext tenant, OperationStore.OperationState state, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT expires_at FROM payment_intent WHERE tenant_id=@t AND intent_id=@i AND version=@v", connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("i", state.IntentId);
        command.Parameters.AddWithValue("v", state.IntentVersion);
        var result = await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
        var expiresAt = result switch
        {
            DateTimeOffset dto => dto,
            DateTime dt => new DateTimeOffset(DateTime.SpecifyKind(dt, DateTimeKind.Utc)),
            _ => (DateTimeOffset?)null,
        };
        return expiresAt is not null && expiresAt <= DateTimeOffset.UtcNow;
    }

    /// <summary>NotExecuted only when the profile proves not-found is conclusive (documented AND probed).</summary>
    private static bool IsNotFoundConclusive(ProviderProfile profile) =>
        profile.Facts.TryGetValue("not_found_conclusive", out var fact) &&
        fact.Status == ProfileFactStatus.DocumentedAndProbed;

    private async Task WriteEvidenceAsync(TenantContext tenant, Guid operationId, StatusResult status, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);
        long seq;
        await using (var seqCmd = new NpgsqlCommand(
            "SELECT COALESCE(MAX(seq), 0) + 1 FROM operation_event WHERE tenant_id=@t AND operation_id=@o", connection, transaction))
        {
            seqCmd.Parameters.AddWithValue("t", tenant.TenantId);
            seqCmd.Parameters.AddWithValue("o", operationId);
            seq = (long)(await seqCmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        }
        var payload = JsonSerializer.Serialize(new { kind = "resolution_query", status = status.Status, providerRef = status.ProviderRef });
        await using var evt = new NpgsqlCommand(
            "INSERT INTO operation_event (tenant_id, operation_id, seq, event_type, schema_version, occurred_at, redacted_payload) VALUES (@t,@o,@s,'resolution_query',1,now(),@p::jsonb)", connection, transaction);
        evt.Parameters.AddWithValue("t", tenant.TenantId);
        evt.Parameters.AddWithValue("o", operationId);
        evt.Parameters.AddWithValue("s", seq);
        evt.Parameters.AddWithValue("p", payload);
        await evt.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }

    private static bool IsTerminal(string? status) => status is "accepted" or "rejected";

    private async Task<string?> LatestEvidenceStatusAsync(TenantContext tenant, Guid operationId, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT redacted_payload->>'status' FROM operation_event WHERE tenant_id=@t AND operation_id=@o AND event_type='resolution_query' ORDER BY seq DESC LIMIT 1",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("o", operationId);
        return await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false) as string;
    }

    /// <summary>Unresolved queue: UNKNOWN operations with age, value and owner.</summary>
    public async Task<IReadOnlyList<UnresolvedOperation>> UnresolvedAsync(Guid? tenantId = null, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        var sql = """
            SELECT o.operation_id, o.public_ref, o.tenant_id, i.amount_minor, i.currency, o.created_at
            FROM operation o
            JOIN payment_intent i ON i.tenant_id=o.tenant_id AND i.intent_id=o.intent_id AND i.version=o.intent_version
            WHERE o.execution_state IN ('UNKNOWN','ACTION_REQUIRED')
            """;
        if (tenantId is not null) sql += " AND o.tenant_id=@t";
        await using var command = new NpgsqlCommand(sql, connection);
        if (tenantId is not null) command.Parameters.AddWithValue("t", tenantId.Value);
        var results = new List<UnresolvedOperation>();
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        var now = DateTimeOffset.UtcNow;
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
        {
            var createdAt = reader.GetFieldValue<DateTimeOffset>(5);
            results.Add(new UnresolvedOperation(reader.GetGuid(0), PublicRef.Parse(reader.GetString(1)), reader.GetGuid(2),
                reader.GetInt64(3), reader.GetString(4), now - createdAt, createdAt));
        }
        return results;
    }

    /// <summary>
    /// Audited manual resolution. Requires operator identity and reason. Resolution reads;
    /// it never writes money — it only records a fact about what already happened.
    /// </summary>
    public async Task<string> ResolveManuallyAsync(TenantContext tenant, Guid operationId, string operatorId, string reason,
        string targetState, CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(operatorId)) throw new ArgumentException("Operator identity is required.", nameof(operatorId));
        if (string.IsNullOrWhiteSpace(reason)) throw new ArgumentException("Reason is required.", nameof(reason));
        var lifecycleEvent = targetState switch
        {
            "SUCCEEDED" => "confirmed_success",
            "REJECTED" => "confirmed_rejection",
            "NOT_EXECUTED" => "conclusive_absence",
            _ => throw new ArgumentException($"Invalid manual resolution target '{targetState}'.", nameof(targetState)),
        };

        var state = await _operations.GetOperationStateAsync(tenant, operationId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("Operation not found.");
        if (state.ExecutionState != "UNKNOWN")
            throw new InvalidOperationException($"Operation is {state.ExecutionState}, not UNKNOWN; manual resolution requires UNKNOWN.");

        var auditPayload = JsonSerializer.Serialize(new { kind = "manual_resolution", operatorId, reason, from = "UNKNOWN", to = targetState });
        return await _operations.TransitionAsync(tenant, operationId, state.RowVersion, LifecycleDimension.Execution,
            "UNKNOWN", lifecycleEvent, auditEventType: "manual_resolution", auditPayloadJson: auditPayload, cancellationToken: cancellationToken).ConfigureAwait(false);
    }
}
