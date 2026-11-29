using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Storage port for PostgreSQL. Every operation requires a tenant context (INV-14).</summary>
public interface IPostgresStorage
{
    Task<T> ExecuteAsync<T>(TenantContext tenant, Func<NpgsqlConnection, NpgsqlTransaction, Task<T>> work, CancellationToken cancellationToken = default);
}

public sealed class PostgresStorage : IPostgresStorage
{
    private readonly string _connectionString;

    public PostgresStorage(string connectionString) => _connectionString = connectionString;

    public async Task<T> ExecuteAsync<T>(TenantContext tenant, Func<NpgsqlConnection, NpgsqlTransaction, Task<T>> work, CancellationToken cancellationToken = default)
    {
        // TenantContext.Create already rejects empty IDs; the struct cannot be default-constructed with a valid value.
        if (tenant.TenantId == Guid.Empty)
            throw new ArgumentException("Tenant context is required.", nameof(tenant));

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);
        var result = await work(connection, transaction).ConfigureAwait(false);
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return result;
    }
}
