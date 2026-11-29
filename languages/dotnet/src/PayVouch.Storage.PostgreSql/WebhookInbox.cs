using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Npgsql;
using PayVouch.Core.Operations;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Core.Webhooks;

namespace PayVouch.Storage.PostgreSql;

public enum WebhookReceiptKind { Stored, Duplicate, Rejected }

public sealed record WebhookReceipt(WebhookReceiptKind Kind, string? Reason = null, string? EventId = null);

/// <summary>
/// Secure webhook inbox: verifies signature over raw bytes before parsing, enforces a body
/// size limit, deduplicates by event identity, stores before processing, and confirms with
/// the provider before any state change. Never trusts amount or status from the body.
/// </summary>
public sealed class WebhookInbox
{
    public const int MaxBodyBytes = 65536;

    private readonly string _connectionString;
    private readonly OperationStore _operations;

    public WebhookInbox(string connectionString, OperationStore operations)
    {
        _connectionString = connectionString;
        _operations = operations;
    }

    /// <summary>Verifies, deduplicates and durably stores a webhook. Returns after the store (ack after durable store).</summary>
    public async Task<WebhookReceipt> ReceiveAsync(TenantContext tenant, string providerId, ReadOnlyMemory<byte> rawBody,
        IReadOnlyDictionary<string, string> headers, IWebhookSignatureVerifier verifier, CancellationToken cancellationToken = default)
    {
        if (rawBody.Length > MaxBodyBytes)
            return new WebhookReceipt(WebhookReceiptKind.Rejected, "body_too_large");

        // Verify over raw bytes in constant time BEFORE parsing.
        if (!verifier.Verify(rawBody, headers))
            return new WebhookReceipt(WebhookReceiptKind.Rejected, "forged_signature");

        var evt = ParseEvent(rawBody, providerId);
        if (evt is null)
            return new WebhookReceipt(WebhookReceiptKind.Rejected, "malformed_body");

        var bodyHash = SHA256.HashData(rawBody.Span);
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            INSERT INTO webhook_inbox (tenant_id, provider_id, event_key, provider_ref, body_sha256, status)
            VALUES (@t, @p, @k, @r, @h, 'RECEIVED')
            ON CONFLICT (tenant_id, provider_id, event_key) DO UPDATE SET duplicate_count = webhook_inbox.duplicate_count + 1
            RETURNING (xmax = 0)
            """, connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("p", providerId);
        command.Parameters.AddWithValue("k", evt.EventId);
        command.Parameters.AddWithValue("r", (object?)(evt.ProviderRequestRef ?? evt.ProviderRef) ?? DBNull.Value);
        command.Parameters.AddWithValue("h", bodyHash);
        var inserted = (bool)(await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        return inserted
            ? new WebhookReceipt(WebhookReceiptKind.Stored, EventId: evt.EventId)
            : new WebhookReceipt(WebhookReceiptKind.Duplicate, EventId: evt.EventId);
    }

    /// <summary>
    /// Processes a stored webhook: confirms with the provider (status query) before changing
    /// money state. The body is never trusted for amount or status.
    /// </summary>
    public async Task<string> ProcessAsync(TenantContext tenant, string providerId, string eventKey,
        IProviderAdapter adapter, ProviderProfile profile, CancellationToken cancellationToken = default)
    {
        var operation = await FindOperationAsync(tenant, providerId, eventKey, cancellationToken).ConfigureAwait(false);
        if (operation is null)
        {
            await SetStatusAsync(tenant, providerId, eventKey, "IGNORED", cancellationToken).ConfigureAwait(false);
            return "IGNORED";
        }

        await SetStatusAsync(tenant, providerId, eventKey, "CONFIRMING", cancellationToken).ConfigureAwait(false);
        try
        {
            var resolver = new OutcomeResolver(_operations, _connectionString);
            var before = await _operations.GetOperationStateAsync(tenant, operation.OperationId, cancellationToken).ConfigureAwait(false);
            var final = await resolver.ResolveAsync(tenant, operation.OperationId, adapter, profile, cancellationToken).ConfigureAwait(false);
            var after = await _operations.GetOperationStateAsync(tenant, operation.OperationId, cancellationToken).ConfigureAwait(false);
            var changed = before?.ExecutionState != after?.ExecutionState;
            await SetStatusAsync(tenant, providerId, eventKey, changed ? "APPLIED" : "IGNORED", cancellationToken).ConfigureAwait(false);
            return final;
        }
        catch (Exception)
        {
            await SetStatusAsync(tenant, providerId, eventKey, "DEAD", cancellationToken).ConfigureAwait(false);
            throw;
        }
    }

    /// <summary>Replays dead-lettered webhooks.</summary>
    public async Task<int> ReplayDeadAsync(TenantContext tenant, string providerId, IProviderAdapter adapter,
        ProviderProfile profile, CancellationToken cancellationToken = default)
    {
        var keys = new List<string>();
        await using (var connection = new NpgsqlConnection(_connectionString))
        {
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            await using var command = new NpgsqlCommand(
                "SELECT event_key FROM webhook_inbox WHERE tenant_id=@t AND provider_id=@p AND status='DEAD'", connection);
            command.Parameters.AddWithValue("t", tenant.TenantId);
            command.Parameters.AddWithValue("p", providerId);
            await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) keys.Add(reader.GetString(0));
        }
        var replayed = 0;
        foreach (var key in keys)
        {
            await ProcessAsync(tenant, providerId, key, adapter, profile, cancellationToken).ConfigureAwait(false);
            replayed++;
        }
        return replayed;
    }

    private async Task<Operation?> FindOperationAsync(TenantContext tenant, string providerId, string eventKey, CancellationToken cancellationToken)
    {
        string? providerRef;
        await using (var connection = new NpgsqlConnection(_connectionString))
        {
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            await using var lookup = new NpgsqlCommand(
                "SELECT provider_ref FROM webhook_inbox WHERE tenant_id=@t AND provider_id=@p AND event_key=@k", connection);
            lookup.Parameters.AddWithValue("t", tenant.TenantId);
            lookup.Parameters.AddWithValue("p", providerId);
            lookup.Parameters.AddWithValue("k", eventKey);
            providerRef = await lookup.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false) as string;
        }
        if (string.IsNullOrEmpty(providerRef)) return null;

        var byRequestRef = await _operations.ResolveByProviderRequestRefAsync(tenant, providerId, providerRef, cancellationToken).ConfigureAwait(false);
        if (byRequestRef is not null) return byRequestRef;
        await using var connection2 = new NpgsqlConnection(_connectionString);
        await connection2.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT o.operation_id, o.public_ref, o.intent_id, o.intent_version, o.execution_state FROM operation o JOIN attempt a ON a.tenant_id=o.tenant_id AND a.operation_id=o.operation_id WHERE o.tenant_id=@t AND a.provider_ref=@r ORDER BY a.attempt_no DESC LIMIT 1",
            connection2);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", providerRef);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new Operation(reader.GetGuid(0), PublicRef.Parse(reader.GetString(1)), tenant.TenantId,
            reader.GetGuid(2), reader.GetInt32(3), ExecutionStateExtensions.FromStorageString(reader.GetString(4)));
    }

    private async Task SetStatusAsync(TenantContext tenant, string providerId, string eventKey, string status, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE webhook_inbox SET status=@s, processed_at=CASE WHEN @s IN ('APPLIED','IGNORED','DEAD') THEN now() ELSE processed_at END WHERE tenant_id=@t AND provider_id=@p AND event_key=@k",
            connection);
        command.Parameters.AddWithValue("s", status);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("p", providerId);
        command.Parameters.AddWithValue("k", eventKey);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    private static WebhookEvent? ParseEvent(ReadOnlyMemory<byte> rawBody, string providerId)
    {
        try
        {
            using var doc = JsonDocument.Parse(rawBody);
            var root = doc.RootElement;

            // Paystack shape: {"event":"charge.success","data":{"id":123,"reference":"..."}}.
            // Paystack sends no event id; dedup key is event name + transaction id.
            if (providerId.Equals("paystack", StringComparison.OrdinalIgnoreCase) &&
                root.TryGetProperty("data", out var data) && data.ValueKind == JsonValueKind.Object)
            {
                var eventType = root.TryGetProperty("event", out var ev) && ev.ValueKind == JsonValueKind.String
                    ? ev.GetString() : null;
                string? dataId = null, reference = null;
                if (data.TryGetProperty("id", out var idEl)) dataId = idEl.ValueKind == JsonValueKind.Number ? idEl.GetRawText() : idEl.GetString();
                if (data.TryGetProperty("reference", out var refEl) && refEl.ValueKind == JsonValueKind.String) reference = refEl.GetString();
                if (string.IsNullOrEmpty(eventType) || string.IsNullOrEmpty(dataId)) return null;
                return new WebhookEvent($"{eventType}:{dataId}", reference, null, eventType);
            }

            string? Get(params string[] names)
            {
                foreach (var name in names)
                    if (root.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String) return v.GetString();
                return null;
            }
            var eventKey = Get("eventId", "id", "event_id");
            if (string.IsNullOrEmpty(eventKey)) return null;
            return new WebhookEvent(eventKey, Get("providerRequestRef", "reference", "provider_request_ref"),
                Get("providerRef", "provider_ref"), Get("eventType", "type", "event_type"));
        }
        catch (JsonException)
        {
            return null;
        }
    }
}
