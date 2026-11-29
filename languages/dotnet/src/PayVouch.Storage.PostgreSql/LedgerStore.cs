using Npgsql;
using PayVouch.Core.Ledger;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Double-entry append-only ledger (PV-13). Journals are posted atomically; the database
/// enforces balance per currency via a deferred constraint trigger. Corrections are new
/// reversal entries. Runtime role: INSERT and SELECT only.
/// </summary>
public sealed class LedgerStore
{
    private readonly string _connectionString;

    public LedgerStore(string connectionString) => _connectionString = connectionString;

    public async Task EnsureAccountAsync(TenantContext tenant, LedgerAccount account, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO ledger_account (tenant_id, account_id, kind, currency) VALUES (@t, @a, @k, @c) ON CONFLICT DO NOTHING",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("a", account.AccountId);
        command.Parameters.AddWithValue("k", account.Kind.ToString().ToUpperInvariant());
        command.Parameters.AddWithValue("c", account.Currency);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Posts a journal atomically. Throws if unbalanced (deferred trigger) or duplicate business_event_id.</summary>
    public async Task PostAsync(TenantContext tenant, LedgerJournal journal, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        await using (var j = new NpgsqlCommand(
            "INSERT INTO ledger_journal (tenant_id, journal_id, business_event_id, description, reversal_of) VALUES (@t, @j, @b, @d, @r)",
            connection, transaction))
        {
            j.Parameters.AddWithValue("t", tenant.TenantId);
            j.Parameters.AddWithValue("j", journal.JournalId);
            j.Parameters.AddWithValue("b", journal.BusinessEventId);
            j.Parameters.AddWithValue("d", journal.Description);
            j.Parameters.AddWithValue("r", (object?)journal.ReversalOf ?? DBNull.Value);
            await j.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        var lineNo = 1;
        foreach (var line in journal.Lines)
        {
            await using var l = new NpgsqlCommand(
                "INSERT INTO ledger_line (tenant_id, journal_id, line_no, account_id, amount_minor, currency) VALUES (@t, @j, @n, @a, @m, @c)",
                connection, transaction);
            l.Parameters.AddWithValue("t", tenant.TenantId);
            l.Parameters.AddWithValue("j", journal.JournalId);
            l.Parameters.AddWithValue("n", lineNo++);
            l.Parameters.AddWithValue("a", line.AccountId);
            l.Parameters.AddWithValue("m", line.AmountMinor);
            l.Parameters.AddWithValue("c", line.Currency);
            await l.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false); // deferred trigger fires here
    }

    /// <summary>Posts a reversal journal (negated lines) for an existing journal. Returns the reversal journal id.</summary>
    public async Task<Guid> ReverseAsync(TenantContext tenant, Guid journalId, string businessEventId, CancellationToken cancellationToken = default)
    {
        var original = await GetAsync(tenant, journalId, cancellationToken).ConfigureAwait(false)
            ?? throw new InvalidOperationException("journal not found");
        var reversalId = Guid.NewGuid();
        var reversal = new LedgerJournal(reversalId, tenant.TenantId, businessEventId,
            $"Reversal of {journalId}", journalId,
            original.Lines.Select(l => l with { AmountMinor = -l.AmountMinor }).ToList());
        await PostAsync(tenant, reversal, cancellationToken).ConfigureAwait(false);
        return reversalId;
    }

    public async Task<LedgerJournal?> GetAsync(TenantContext tenant, Guid journalId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var j = new NpgsqlCommand(
            "SELECT business_event_id, description, reversal_of FROM ledger_journal WHERE tenant_id=@t AND journal_id=@j",
            connection);
        j.Parameters.AddWithValue("t", tenant.TenantId);
        j.Parameters.AddWithValue("j", journalId);
        await using var reader = await j.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        var businessEventId = reader.GetString(0);
        var description = reader.GetString(1);
        var reversalOf = reader.IsDBNull(2) ? (Guid?)null : reader.GetGuid(2);
        await reader.CloseAsync().ConfigureAwait(false);

        var lines = new List<LedgerLine>();
        await using var l = new NpgsqlCommand(
            "SELECT account_id, line_no, amount_minor, currency FROM ledger_line WHERE tenant_id=@t AND journal_id=@j ORDER BY line_no",
            connection);
        l.Parameters.AddWithValue("t", tenant.TenantId);
        l.Parameters.AddWithValue("j", journalId);
        await using var lr = await l.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await lr.ReadAsync(cancellationToken).ConfigureAwait(false))
            lines.Add(new LedgerLine(lr.GetGuid(0), lr.GetInt32(1), lr.GetInt64(2), lr.GetString(3)));

        return new LedgerJournal(journalId, tenant.TenantId, businessEventId, description, reversalOf, lines);
    }

    /// <summary>Replays the ledger and returns balances per account and currency.</summary>
    public async Task<IReadOnlyDictionary<(Guid AccountId, string Currency), long>> ReplayBalancesAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT account_id, currency, SUM(amount_minor) FROM ledger_line WHERE tenant_id=@t GROUP BY account_id, currency",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        var result = new Dictionary<(Guid, string), long>();
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            result[(reader.GetGuid(0), reader.GetString(1))] = reader.GetInt64(2);
        return result;
    }

    /// <summary>Export interface: all journals for a tenant, ordered by posted_at.</summary>
    public async Task<IReadOnlyList<LedgerJournal>> ExportAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        var ids = new List<Guid>();
        await using (var j = new NpgsqlCommand(
            "SELECT journal_id FROM ledger_journal WHERE tenant_id=@t ORDER BY posted_at, journal_id", connection))
        {
            j.Parameters.AddWithValue("t", tenant.TenantId);
            await using var reader = await j.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                ids.Add(reader.GetGuid(0));
        }
        var journals = new List<LedgerJournal>();
        foreach (var id in ids)
        {
            var journal = await GetAsync(tenant, id, cancellationToken).ConfigureAwait(false);
            if (journal is not null) journals.Add(journal);
        }
        return journals;
    }
}
