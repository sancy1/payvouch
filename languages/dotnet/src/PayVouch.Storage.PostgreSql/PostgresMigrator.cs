using Npgsql;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Applies ordered SQL migrations from a directory, each in its own transaction,
/// tracked in schema_migrations. Re-running applies nothing (T-P1.2-S2-S).
/// </summary>
public sealed class PostgresMigrator
{
    private readonly string _connectionString;
    private readonly string _migrationsDirectory;

    public PostgresMigrator(string connectionString, string migrationsDirectory)
    {
        _connectionString = connectionString;
        _migrationsDirectory = migrationsDirectory;
    }

    /// <summary>Returns the versions applied by this run (empty when already up to date).</summary>
    public async Task<IReadOnlyList<string>> ApplyPendingAsync(CancellationToken cancellationToken = default)
    {
        var files = Directory.GetFiles(_migrationsDirectory, "*.sql")
            .OrderBy(f => Path.GetFileName(f), StringComparer.Ordinal)
            .ToList();
        var applied = new List<string>();

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);

        foreach (var file in files)
        {
            var version = Path.GetFileNameWithoutExtension(file);
            if (await IsAppliedAsync(connection, version, cancellationToken).ConfigureAwait(false)) continue;

            var sql = await File.ReadAllTextAsync(file, cancellationToken).ConfigureAwait(false);
            await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);
            await using (var command = new NpgsqlCommand(sql, connection, transaction))
                await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            await using (var mark = new NpgsqlCommand(
                "INSERT INTO schema_migrations (version) VALUES (@v)", connection, transaction))
            {
                mark.Parameters.AddWithValue("v", version);
                await mark.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            }
            await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
            applied.Add(version);
        }
        return applied;
    }

    private static async Task<bool> IsAppliedAsync(NpgsqlConnection connection, string version, CancellationToken cancellationToken)
    {
        await using var command = new NpgsqlCommand(
            "SELECT EXISTS (SELECT 1 FROM schema_migrations WHERE version = @v)", connection);
        command.Parameters.AddWithValue("v", version);
        // schema_migrations may not exist yet on the very first run; the first migration creates it,
        // so a missing table means nothing is applied.
        try
        {
            return (bool)(await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        }
        catch (PostgresException ex) when (ex.SqlState == "42P01") // undefined_table
        {
            return false;
        }
    }
}
