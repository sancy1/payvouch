using Npgsql;
using PayVouch.Core.Invariants;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Scheduled invariant verifier (PV-14). Runs registered rules against the database,
/// opens a case and freezes the affected flow on breach. Unfreeze is audited.
/// </summary>
public sealed class InvariantVerifier
{
    private readonly string _connectionString;

    public InvariantVerifier(string connectionString) => _connectionString = connectionString;

    /// <summary>Built-in rules as SQL checks, scoped to a tenant. Each returns violations.</summary>
    public IReadOnlyList<IInvariantRule> DefaultRules() => new IInvariantRule[]
    {
        new SqlInvariantRule(_connectionString, "ledger.unbalanced", "CRITICAL",
            """
            SELECT j.tenant_id::text, j.journal_id::text, c.currency, c.total
            FROM ledger_journal j
            JOIN LATERAL (
              SELECT currency, SUM(amount_minor) AS total FROM ledger_line
              WHERE tenant_id=j.tenant_id AND journal_id=j.journal_id GROUP BY currency
              HAVING SUM(amount_minor) <> 0
            ) c ON true
            WHERE j.tenant_id=@t
            """),
        new SqlInvariantRule(_connectionString, "refund.exceeds_capture", "CRITICAL",
            """
            SELECT r.tenant_id::text, r.original_operation_id::text, SUM(r.amount_minor)::text
            FROM refund r
            JOIN operation o ON o.tenant_id=r.tenant_id AND o.operation_id=r.original_operation_id
            JOIN payment_intent pi ON pi.tenant_id=o.tenant_id AND pi.intent_id=o.intent_id AND pi.version=o.intent_version
            WHERE r.state IN ('PENDING','UNKNOWN','SUCCEEDED') AND r.tenant_id=@t
            GROUP BY r.tenant_id, r.original_operation_id, pi.amount_minor
            HAVING SUM(r.amount_minor) > pi.amount_minor
            """),
        new SqlInvariantRule(_connectionString, "balance.negative_restricted", "HIGH",
            """
            SELECT tenant_id::text, account_id::text, currency, (settled - pending - reserved)::text
            FROM balance_projection
            WHERE settled - pending - reserved < 0 AND tenant_id=@t
            """),
    };

    /// <summary>Runs all rules; opens a case and freezes the flow for each violation.</summary>
    public async Task<int> VerifyAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        var violations = new List<InvariantViolation>();
        foreach (var rule in DefaultRules())
            violations.AddRange(await rule.CheckAsync(tenant, cancellationToken).ConfigureAwait(false));

        var opened = 0;
        foreach (var v in violations)
        {
            await OpenCaseAndFreezeAsync(tenant, v, cancellationToken).ConfigureAwait(false);
            opened++;
        }
        return opened;
    }

    private async Task OpenCaseAndFreezeAsync(TenantContext tenant, InvariantViolation v, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        var caseId = Guid.NewGuid();
        await using (var c = new NpgsqlCommand(
            "INSERT INTO invariant_case (tenant_id, case_id, rule, severity, state, evidence) VALUES (@t, @c, @r, @s, 'OPEN', @e::jsonb)",
            connection, transaction))
        {
            c.Parameters.AddWithValue("t", tenant.TenantId);
            c.Parameters.AddWithValue("c", caseId);
            c.Parameters.AddWithValue("r", v.Rule);
            c.Parameters.AddWithValue("s", v.Severity);
            c.Parameters.AddWithValue("e", $"{{\"subject\":\"{v.Subject}\",\"detail\":\"{v.Detail}\"}}");
            await c.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        // Freeze the affected flow (tenant scope for ledger/balance; operation scope for refunds).
        var scope = v.Rule.StartsWith("refund.", StringComparison.Ordinal) ? "operation" : "tenant";
        Guid? scopeId = null;
        if (scope == "operation" && Guid.TryParse(v.Subject, out var parsed)) scopeId = parsed;
        await using (var f = new NpgsqlCommand(
            "INSERT INTO flow_freeze (tenant_id, freeze_id, scope, scope_id, reason, state) VALUES (@t, @f, @s, @sid, @r, 'ACTIVE')",
            connection, transaction))
        {
            f.Parameters.AddWithValue("t", tenant.TenantId);
            f.Parameters.AddWithValue("f", Guid.NewGuid());
            f.Parameters.AddWithValue("s", scope);
            f.Parameters.AddWithValue("sid", (object?)scopeId ?? DBNull.Value);
            f.Parameters.AddWithValue("r", $"invariant breach: {v.Rule}");
            await f.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Lifts a freeze. Audited (lifted_by recorded).</summary>
    public async Task<bool> UnfreezeAsync(TenantContext tenant, Guid freezeId, string liftedBy, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE flow_freeze SET state='LIFTED', lifted_at=now(), lifted_by=@by WHERE tenant_id=@t AND freeze_id=@f AND state='ACTIVE'",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("f", freezeId);
        command.Parameters.AddWithValue("by", liftedBy);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }

    public async Task<bool> IsFrozenAsync(TenantContext tenant, string scope, Guid? scopeId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT 1 FROM flow_freeze WHERE tenant_id=@t AND state='ACTIVE' AND (scope='tenant' OR (scope=@s AND scope_id=@sid)) LIMIT 1",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("s", scope);
        command.Parameters.AddWithValue("sid", (object?)scopeId ?? DBNull.Value);
        return await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false) is not null;
    }

    private sealed class SqlInvariantRule : IInvariantRule
    {
        private readonly string _connectionString;
        private readonly string _sql;
        public SqlInvariantRule(string connectionString, string name, string severity, string sql)
        {
            _connectionString = connectionString;
            _sql = sql;
            Name = name;
            Severity = severity;
        }
        public string Name { get; }
        public string Severity { get; }

        public async Task<IReadOnlyList<InvariantViolation>> CheckAsync(TenantContext tenant, CancellationToken cancellationToken = default)
        {
            var violations = new List<InvariantViolation>();
            await using var connection = new NpgsqlConnection(_connectionString);
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            await using var command = new NpgsqlCommand(_sql, connection);
            command.Parameters.AddWithValue("t", tenant.TenantId);
            await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            {
                var tenantId = reader.GetString(0);
                var subject = reader.GetString(1);
                var detail = reader.FieldCount > 2 ? reader.GetString(2) : string.Empty;
                violations.Add(new InvariantViolation(Name, Severity, subject, detail));
            }
            return violations;
        }
    }
}
