using PayVouch.Core.Reconciliation;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.8-S1-U/I/S: reconciliation.</summary>
public class ReconTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private const string SampleCamt053 = """
        <?xml version="1.0" encoding="UTF-8"?>
        <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02.02">
          <BkToCstmrStmt>
            <Stmt>
              <Ntry>
                <Amt Ccy="NGN">1000.00</Amt>
                <BookgDt><Dt>2026-11-01</Dt></BookgDt>
                <Ustrd>pv-abc123</Ustrd>
              </Ntry>
              <Ntry>
                <Amt Ccy="NGN">2000.00</Amt>
                <BookgDt><Dt>2026-11-02</Dt></BookgDt>
                <Ustrd>pv-def456</Ustrd>
              </Ntry>
              <Ntry>
                <Amt Ccy="NGN">500.00</Amt>
                <BookgDt><Dt>2026-11-03</Dt></BookgDt>
                <Ustrd>pv-ghi789</Ustrd>
              </Ntry>
            </Stmt>
          </BkToCstmrStmt>
        </Document>
        """;

    [Fact]
    public void Camt053_imports_sample_file()
    {
        var records = Camt053Importer.Import(SampleCamt053);
        Assert.Equal(3, records.Count);
        Assert.Equal("pv-abc123", records[0].Reference);
        Assert.Equal(100000, records[0].AmountMinor);
        Assert.Equal("NGN", records[0].Currency);
        Assert.Equal(new DateOnly(2026, 11, 1), records[0].Date);
    }

    [Fact]
    public void Camt053_rejects_oversized_file()
    {
        var huge = new string('x', Camt053Importer.MaxFileSizeBytes + 1);
        Assert.Throws<InvalidOperationException>(() => Camt053Importer.Import(huge));
    }

    [Fact]
    public void Camt053_rejects_invalid_xml()
    {
        Assert.Throws<InvalidOperationException>(() => Camt053Importer.Import("<not-xml"));
    }

    [Fact]
    public void Matcher_detects_seeded_mismatches()
    {
        var external = Camt053Importer.Import(SampleCamt053);
        var internalRecords = new List<ReconciliationMatcher.InternalRecord>
        {
            new("pv-abc123", 100000, "NGN", new DateOnly(2026, 11, 1)), // match
            new("pv-def456", 250000, "NGN", new DateOnly(2026, 11, 2)), // amount mismatch
            // pv-ghi789 missing internally
        };
        var breaks = ReconciliationMatcher.Match(external, internalRecords);
        Assert.Contains(breaks, b => b.Classification == "AMOUNT_MISMATCH");
        Assert.Contains(breaks, b => b.Classification == "MISSING_INTERNAL");
    }

    [Fact]
    public void Matcher_detects_missing_external()
    {
        var external = Camt053Importer.Import(SampleCamt053);
        var internalRecords = new List<ReconciliationMatcher.InternalRecord>
        {
            new("pv-abc123", 100000, "NGN", new DateOnly(2026, 11, 1)),
            new("pv-def456", 200000, "NGN", new DateOnly(2026, 11, 2)),
            new("pv-ghi789", 50000, "NGN", new DateOnly(2026, 11, 3)),
            new("pv-extra", 99900, "NGN", new DateOnly(2026, 11, 4)), // no external match
        };
        var breaks = ReconciliationMatcher.Match(external, internalRecords);
        Assert.Contains(breaks, b => b.Classification == "MISSING_EXTERNAL" && b.Reference == "pv-extra");
    }

    [Fact]
    public async Task Sample_month_closes()
    {
        var tenantId = Guid.NewGuid();
        await using (var connection = new Npgsql.NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var t = new Npgsql.NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
            {
                t.Parameters.AddWithValue("t", tenantId);
                await t.ExecuteNonQueryAsync();
            }
        }
        var tenant = TenantContext.Create(tenantId);
        var store = new ReconStore(TestConnString());
        var importId = await store.RecordImportAsync(tenant, Guid.NewGuid(), "camt053", "sample.xml", 3);

        var external = Camt053Importer.Import(SampleCamt053);
        var internalRecords = new List<ReconciliationMatcher.InternalRecord>
        {
            new("pv-abc123", 100000, "NGN", new DateOnly(2026, 11, 1)),
            new("pv-def456", 200000, "NGN", new DateOnly(2026, 11, 2)),
            new("pv-ghi789", 50000, "NGN", new DateOnly(2026, 11, 3)),
        };
        var breaks = ReconciliationMatcher.Match(external, internalRecords);
        Assert.Empty(breaks); // clean month closes

        var summary = await store.BreakSummaryAsync(tenant);
        Assert.Empty(summary);
    }

    [Fact]
    public async Task Seeded_mismatches_recorded_as_breaks()
    {
        var tenantId = Guid.NewGuid();
        await using (var connection = new Npgsql.NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var t = new Npgsql.NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
            {
                t.Parameters.AddWithValue("t", tenantId);
                await t.ExecuteNonQueryAsync();
            }
        }
        var tenant = TenantContext.Create(tenantId);
        var store = new ReconStore(TestConnString());
        var importId = await store.RecordImportAsync(tenant, Guid.NewGuid(), "camt053", "sample.xml", 3);

        var external = Camt053Importer.Import(SampleCamt053);
        var internalRecords = new List<ReconciliationMatcher.InternalRecord>
        {
            new("pv-abc123", 100000, "NGN", new DateOnly(2026, 11, 1)),
            new("pv-def456", 250000, "NGN", new DateOnly(2026, 11, 2)),
        };
        var breaks = ReconciliationMatcher.Match(external, internalRecords);
        foreach (var b in breaks)
            await store.RecordBreakAsync(tenant, importId, b);

        var summary = await store.BreakSummaryAsync(tenant);
        Assert.NotEmpty(summary);
        Assert.Contains(summary, s => s.Classification == "AMOUNT_MISMATCH" && s.State == "OPEN");
        Assert.Contains(summary, s => s.Classification == "MISSING_INTERNAL" && s.State == "OPEN");
    }
}
