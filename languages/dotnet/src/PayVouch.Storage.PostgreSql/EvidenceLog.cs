using System.Security.Cryptography;
using Npgsql;
using PayVouch.Core.Evidence;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Append-only evidence log backed by PostgreSQL (specification/evidence.md).
/// Entries are hash-linked per tenant; the runtime role cannot update or delete.
/// </summary>
public sealed class PostgresEvidenceLog
{
    private readonly string _connectionString;

    public PostgresEvidenceLog(string connectionString) => _connectionString = connectionString;

    /// <summary>Appends an entry, computing prev_hash from the current head. Returns the stored entry.</summary>
    public async Task<EvidenceEntry> AppendAsync(
        TenantContext tenant, string eventType, string redactedPayload,
        DateTimeOffset? occurredAt = null, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Serialize seq allocation per tenant: FOR UPDATE locks nothing when the chain is empty.
        await using (var lockCmd = new NpgsqlCommand("SELECT pg_advisory_xact_lock(hashtext(@t::text))", connection, transaction))
        {
            lockCmd.Parameters.AddWithValue("t", tenant.TenantId.ToString("D"));
            await lockCmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        long seq;
        string prevHash;
        await using (var head = new NpgsqlCommand(
            "SELECT seq, entry_hash FROM evidence_entry WHERE tenant_id=@t ORDER BY seq DESC LIMIT 1 FOR UPDATE",
            connection, transaction))
        {
            head.Parameters.AddWithValue("t", tenant.TenantId);
            await using var reader = await head.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            {
                seq = reader.GetInt64(0) + 1;
                prevHash = reader.GetString(1);
            }
            else
            {
                seq = 1;
                prevHash = EvidenceEntry.GenesisHash;
            }
        }

        var now = DateTimeOffset.UtcNow;
        var entry = EvidenceEntry.Create(seq, tenant.TenantId, eventType, 1,
            occurredAt ?? now, now, redactedPayload, prevHash);

        await using (var insert = new NpgsqlCommand(
            """
            INSERT INTO evidence_entry
              (tenant_id, seq, event_type, schema_version, occurred_at, recorded_at, redacted_payload, prev_hash, entry_hash)
            VALUES (@t, @s, @e, @v, @o, @r, @p, @ph, @h)
            """, connection, transaction))
        {
            insert.Parameters.AddWithValue("t", tenant.TenantId);
            insert.Parameters.AddWithValue("s", entry.Seq);
            insert.Parameters.AddWithValue("e", entry.EventType);
            insert.Parameters.AddWithValue("v", entry.SchemaVersion);
            insert.Parameters.AddWithValue("o", entry.OccurredAt);
            insert.Parameters.AddWithValue("r", entry.RecordedAt);
            insert.Parameters.AddWithValue("p", entry.RedactedPayload);
            insert.Parameters.AddWithValue("ph", entry.PrevHash);
            insert.Parameters.AddWithValue("h", entry.EntryHash);
            await insert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return entry;
    }

    /// <summary>Reads all entries for a tenant in seq order.</summary>
    public async Task<IReadOnlyList<EvidenceEntry>> ReadAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            SELECT seq, tenant_id, event_type, schema_version, occurred_at, recorded_at, redacted_payload::text, prev_hash, entry_hash
            FROM evidence_entry WHERE tenant_id=@t ORDER BY seq
            """, connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        var entries = new List<EvidenceEntry>();
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
        {
            entries.Add(new EvidenceEntry(
                reader.GetInt64(0), reader.GetGuid(1), reader.GetString(2), reader.GetInt32(3),
                reader.GetFieldValue<DateTimeOffset>(4), reader.GetFieldValue<DateTimeOffset>(5),
                reader.GetString(6), reader.GetString(7), reader.GetString(8)));
        }
        return entries;
    }

    /// <summary>Verifies the chain and, if a checkpoint store is given, the head against the latest checkpoint.</summary>
    public async Task<VerifyResult> VerifyAsync(
        TenantContext tenant, FileCheckpointStore? checkpoints = null, RSA? checkpointPublicKey = null,
        CancellationToken cancellationToken = default)
    {
        var entries = await ReadAsync(tenant, cancellationToken).ConfigureAwait(false);
        var chain = EvidenceChain.Verify(entries);
        if (chain.Status == VerifyStatus.Tampered) return chain;

        if (checkpoints is not null && checkpointPublicKey is not null)
        {
            var latest = checkpoints.Latest(tenant.TenantId);
            if (latest is not null)
            {
                if (!CheckpointSigner.Verify(latest, checkpointPublicKey))
                    return new VerifyResult(VerifyStatus.Tampered, latest.Seq, "checkpoint signature invalid");
                var head = entries.Count > 0 ? entries[^1].EntryHash : EvidenceEntry.GenesisHash;
                if (latest.HeadHash != head)
                    return new VerifyResult(VerifyStatus.Tampered, latest.Seq, "chain head does not match checkpoint");
            }
        }
        return chain;
    }
}
