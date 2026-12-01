using System.Text.Json;
using Npgsql;
using PayVouch.Core.Reconciliation;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Reconciliation store (PV-18). Imports settlement files, records breaks.</summary>
public sealed class ReconStore
{
    private readonly string _connectionString;

    public ReconStore(string connectionString) => _connectionString = connectionString;

    public async Task<Guid> RecordImportAsync(TenantContext tenant, Guid importId, string source, string filename, int recordCount, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO recon_import (tenant_id, import_id, source, filename, record_count) VALUES (@t, @i, @s, @f, @c)",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("i", importId);
        command.Parameters.AddWithValue("s", source);
        command.Parameters.AddWithValue("f", filename);
        command.Parameters.AddWithValue("c", recordCount);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return importId;
    }

    public async Task<Guid> RecordBreakAsync(TenantContext tenant, Guid? importId, ReconBreak b, CancellationToken cancellationToken = default)
    {
        var breakId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO recon_break (tenant_id, break_id, import_id, classification, owner, age_days, reference, amount_minor, currency, evidence, state) VALUES (@t, @b, @i, @cl, @o, @a, @r, @m, @c, @e::jsonb, 'OPEN')",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("b", breakId);
        command.Parameters.AddWithValue("i", (object?)importId ?? DBNull.Value);
        command.Parameters.AddWithValue("cl", b.Classification);
        command.Parameters.AddWithValue("o", b.Owner);
        command.Parameters.AddWithValue("a", b.AgeDays);
        command.Parameters.AddWithValue("r", (object?)b.Reference ?? DBNull.Value);
        command.Parameters.AddWithValue("m", (object?)b.AmountMinor ?? DBNull.Value);
        command.Parameters.AddWithValue("c", (object?)b.Currency ?? DBNull.Value);
        command.Parameters.AddWithValue("e", JsonSerializer.Serialize(new { evidence = b.Evidence }));
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return breakId;
    }

    public async Task<IReadOnlyList<(string Classification, string State, int Count)>> BreakSummaryAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT classification, state, COUNT(*) FROM recon_break WHERE tenant_id=@t GROUP BY classification, state ORDER BY classification",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        var result = new List<(string, string, int)>();
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            result.Add((reader.GetString(0), reader.GetString(1), reader.GetInt32(2)));
        return result;
    }
}
