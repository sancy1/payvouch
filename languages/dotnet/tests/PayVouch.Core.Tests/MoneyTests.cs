using System.Globalization;
using System.Reflection;
using System.Text.Json;
using Npgsql;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.3-S1-U/I/S: money and currency.</summary>
public class MoneyTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static long Parse(string s) => long.Parse(s, CultureInfo.InvariantCulture);

    private static string VectorsDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "vectors");
    }

    [Fact]
    public void Kit_money_vectors_valid_cases()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "money.json")));
        foreach (var v in doc.RootElement.GetProperty("valid").EnumerateArray())
        {
            var amount = v.GetProperty("amountMinor").GetString()!;
            var currency = v.GetProperty("currency").GetString()!;
            var money = MoneyAmount.Of(Parse(amount), currency);
            Assert.Equal(amount, money.MinorUnits.ToString(CultureInfo.InvariantCulture));
            Assert.Equal(currency, money.Currency.Code);
        }
    }

    [Fact]
    public void Kit_money_vectors_invalid_cases()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "money.json")));
        foreach (var v in doc.RootElement.GetProperty("invalid").EnumerateArray())
        {
            var amountEl = v.GetProperty("amountMinor");
            var currencyEl = v.TryGetProperty("currency", out var c) ? c.GetString()! : "NGN";
            if (amountEl.ValueKind == JsonValueKind.String)
            {
                var json = $"{{\"amountMinor\":\"{amountEl.GetString()}\",\"currency\":\"{currencyEl}\"}}";
                Assert.ThrowsAny<Exception>(() => JsonSerializer.Deserialize<MoneyAmount>(json));
            }
            else
            {
                // JSON number for amountMinor: the JSON converter must reject it.
                var json = $"{{\"amountMinor\":{amountEl.GetRawText()},\"currency\":\"NGN\"}}";
                Assert.Throws<JsonException>(() => JsonSerializer.Deserialize<MoneyAmount>(json));
            }
        }
    }

    [Fact]
    public void Kit_money_arithmetic_vectors()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "money.json")));
        foreach (var v in doc.RootElement.GetProperty("arithmetic").EnumerateArray())
        {
            var op = v.GetProperty("op").GetString()!;
            var expect = v.GetProperty("expect").GetString()!;
            if (op == "compare")
            {
                var a = v.GetProperty("a");
                var b = v.GetProperty("b");
                var ma = MoneyAmount.Of(Parse(a.GetProperty("amountMinor").GetString()!), a.GetProperty("currency").GetString()!);
                var mb = MoneyAmount.Of(Parse(b.GetProperty("amountMinor").GetString()!), b.GetProperty("currency").GetString()!);
                Assert.Throws<InvalidOperationException>(() => ma.CompareTo(mb));
                continue;
            }
            var aEl = v.GetProperty("a").GetString()!;
            var bEl = v.GetProperty("b").GetString()!;
            var currency = v.TryGetProperty("currency", out var c) ? c.GetString()! : "NGN";
            var ma2 = MoneyAmount.Of(Parse(aEl), currency);
            var mb2 = MoneyAmount.Of(Parse(bEl), currency);
            if (expect == "overflow error")
            {
                Assert.Throws<OverflowException>(() => op == "add" ? ma2.Add(mb2) : ma2.Multiply((int)Parse(bEl)));
            }
            else
            {
                var result = op == "add" ? ma2.Add(mb2).MinorUnits : ma2.Multiply((int)Parse(bEl)).MinorUnits;
                Assert.Equal(Parse(expect), result);
            }
        }
    }

    [Fact]
    public void Kit_allocation_vectors()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "money-allocation.json")));
        foreach (var v in doc.RootElement.GetProperty("vectors").EnumerateArray())
        {
            var amount = MoneyAmount.Of(Parse(v.GetProperty("amountMinor").GetString()!), "NGN");
            var weights = v.GetProperty("weights").EnumerateArray().Select(w => w.GetInt64()).ToList();
            var expected = v.GetProperty("expected").EnumerateArray().Select(e => Parse(e.GetString()!)).ToList();
            var parts = MoneyAmount.Allocate(amount, weights);
            Assert.Equal(expected, parts.Select(p => p.MinorUnits).ToList());
            Assert.Equal(amount.MinorUnits, parts.Sum(p => p.MinorUnits));
        }
    }

    [Fact]
    public void Allocation_property_parts_sum_to_whole()
    {
        var random = new Random(42);
        for (var i = 0; i < 200; i++)
        {
            var amount = random.NextInt64(0, 1_000_000);
            var weights = Enumerable.Range(0, random.Next(1, 6)).Select(_ => (long)random.Next(1, 100)).ToList();
            var parts = MoneyAmount.Allocate(MoneyAmount.Of(amount, "NGN"), weights);
            Assert.Equal(amount, parts.Sum(p => p.MinorUnits));
        }
    }

    [Fact]
    public void Json_round_trip_and_strict_parsing()
    {
        var money = MoneyAmount.Of(10000, "NGN");
        var json = JsonSerializer.Serialize(money);
        Assert.Equal("{\"amountMinor\":\"10000\",\"currency\":\"NGN\"}", json);
        Assert.Equal(money, JsonSerializer.Deserialize<MoneyAmount>(json));

        Assert.Throws<JsonException>(() => JsonSerializer.Deserialize<MoneyAmount>("{\"amountMinor\":10000,\"currency\":\"NGN\"}"));
        Assert.Throws<JsonException>(() => JsonSerializer.Deserialize<MoneyAmount>("{\"amountMinor\":\"100.50\",\"currency\":\"NGN\"}"));
        Assert.Throws<JsonException>(() => JsonSerializer.Deserialize<MoneyAmount>("{\"amountMinor\":\"+100\",\"currency\":\"NGN\"}"));
        Assert.Throws<ArgumentException>(() => JsonSerializer.Deserialize<MoneyAmount>("{\"amountMinor\":\"100\",\"currency\":\"ngn\"}"));
        Assert.Throws<ArgumentException>(() => JsonSerializer.Deserialize<MoneyAmount>("{\"amountMinor\":\"100\",\"currency\":\"XXX\"}"));
    }

    [Fact]
    public void No_public_method_takes_float_or_double()
    {
        var moneyType = typeof(MoneyAmount);
        foreach (var method in moneyType.GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.Static | BindingFlags.DeclaredOnly))
        foreach (var p in method.GetParameters())
            Assert.DoesNotContain(new[] { typeof(float), typeof(double), typeof(decimal) }, t => p.ParameterType == t);
    }

    [Fact]
    public async Task Round_trip_through_postgresql_bigint()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        var connString = $"{host};Database=payvouch_test;Maximum Pool Size=250";
        await using var connection = new NpgsqlConnection(connString);
        await connection.OpenAsync();
        await using (var create = new NpgsqlCommand(
            "CREATE TEMP TABLE money_rt (amount_minor bigint NOT NULL, currency char(3) NOT NULL)", connection))
            await create.ExecuteNonQueryAsync();

        var money = MoneyAmount.Of(-500, "USD");
        await using (var insert = new NpgsqlCommand(
            "INSERT INTO money_rt VALUES (@a, @c)", connection))
        {
            insert.Parameters.AddWithValue("a", money.MinorUnits);
            insert.Parameters.AddWithValue("c", money.Currency.Code);
            await insert.ExecuteNonQueryAsync();
        }
        await using var read = new NpgsqlCommand("SELECT amount_minor, currency FROM money_rt", connection);
        await using var reader = await read.ExecuteReaderAsync();
        Assert.True(await reader.ReadAsync());
        var roundTripped = MoneyAmount.Of(reader.GetInt64(0), reader.GetString(1));
        Assert.Equal(money, roundTripped);
    }

    [Fact]
    public void Smoke_naira_amount_prints()
    {
        var naira = MoneyAmount.Of(10000, "NGN");
        Assert.Equal("NGN 100.00", naira.ToString());
        Assert.Equal("100.00", naira.FormatMajor());
    }
}
