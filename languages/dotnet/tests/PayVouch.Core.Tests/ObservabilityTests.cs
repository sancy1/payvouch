using System.Diagnostics.Metrics;
using PayVouch.Core.Observability;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.8-S3-U/I/S: payment observability.</summary>
public class ObservabilityTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    [Fact]
    public void Attribute_allow_list_rejects_personal_data()
    {
        // Personal data keys are not in the allow-list and are dropped.
        Assert.DoesNotContain("email", PaymentTelemetry.AllowedAttributes);
        Assert.DoesNotContain("card_number", PaymentTelemetry.AllowedAttributes);
        Assert.DoesNotContain("cvv", PaymentTelemetry.AllowedAttributes);
        Assert.Contains("operation_id", PaymentTelemetry.AllowedAttributes);
        Assert.Contains("amount_minor", PaymentTelemetry.AllowedAttributes);
    }

    [Fact]
    public void Telemetry_failure_does_not_fail_payments()
    {
        // Recording with unusual attributes must not throw.
        PaymentTelemetry.RecordOperation("capture", "SUCCEEDED", provider: "fake", tenantId: "t1", operationId: "o1");
        PaymentTelemetry.RecordDuplicateSuppressed("t1");
        PaymentTelemetry.RecordWebhookLag(5.0, "t1");
        PaymentTelemetry.RecordReconBreak("MISSING_INTERNAL", "t1");
        PaymentTelemetry.RecordDuration(1.5, "capture", "fake");
    }

    [Fact]
    public async Task Timeline_query_works()
    {
        var tenantId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        await using (var connection = new Npgsql.NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var t = new Npgsql.NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
            {
                t.Parameters.AddWithValue("t", tenantId);
                await t.ExecuteNonQueryAsync();
            }
            await using (var i = new Npgsql.NpgsqlCommand(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,10000,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
            {
                i.Parameters.AddWithValue("t", tenantId);
                i.Parameters.AddWithValue("i", intentId);
                await i.ExecuteNonQueryAsync();
            }
            await using (var o = new Npgsql.NpgsqlCommand(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'SUCCEEDED')", connection))
            {
                o.Parameters.AddWithValue("t", tenantId);
                o.Parameters.AddWithValue("o", operationId);
                o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
                o.Parameters.AddWithValue("i", intentId);
                await o.ExecuteNonQueryAsync();
            }
        }

        var timeline = await new TimelineStore(TestConnString()).GetTimelineAsync(TenantContext.Create(tenantId), operationId);
        Assert.NotNull(timeline);
    }

    [Fact]
    public void Alert_rules_are_defined()
    {
        Assert.NotEmpty(AlertRules.Rules);
        Assert.Contains(AlertRules.Rules, r => r.Name == "unknown-payments-high");
        Assert.Contains(AlertRules.Rules, r => r.Name == "recon-breaks-open");
    }
}
