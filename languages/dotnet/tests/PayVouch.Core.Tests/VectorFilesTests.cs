using System.Text.Json;
using System.Text.RegularExpressions;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P0.4-S1-U: vector files parse and validate.</summary>
public class VectorFilesTests
{
    private static string Root()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return dir?.FullName ?? throw new InvalidOperationException("repository root not found");
    }

    private static JsonDocument Load(string name) =>
        JsonDocument.Parse(File.ReadAllText(Path.Combine(Root(), "conformance", "vectors", name)));

    [Fact]
    public void Intent_digest_vectors_parse_and_have_64_hex_digests()
    {
        using var doc = Load("intent-digest.json");
        var vectors = doc.RootElement.GetProperty("vectors");
        Assert.True(vectors.GetArrayLength() >= 3);
        foreach (var v in vectors.EnumerateArray())
        {
            var canon = v.GetProperty("canonicalJson").GetString()!;
            using var parsed = JsonDocument.Parse(canon); // must be valid JSON
            var digest = v.GetProperty("expectedDigest").GetString()!;
            Assert.Matches("^[0-9a-f]{64}$", digest);
        }
        Assert.NotEmpty(doc.RootElement.GetProperty("mutations").EnumerateArray());
    }

    [Fact]
    public void Idempotency_vectors_have_fingerprints()
    {
        using var doc = Load("idempotency.json");
        foreach (var v in doc.RootElement.GetProperty("vectors").EnumerateArray())
        {
            Assert.Matches("^[0-9a-f]{64}$", v.GetProperty("expectedFingerprint").GetString()!);
            JsonDocument.Parse(v.GetProperty("canonicalJson").GetString()!);
        }
    }

    [Fact]
    public void Identity_vectors_match_the_public_ref_pattern()
    {
        using var doc = Load("identity.json");
        var pattern = new Regex(doc.RootElement.GetProperty("publicRefPattern").GetString()!, RegexOptions.Compiled);
        foreach (var r in doc.RootElement.GetProperty("valid").EnumerateArray())
            Assert.Matches(pattern, r.GetString()!);
        foreach (var r in doc.RootElement.GetProperty("invalid").EnumerateArray())
            Assert.DoesNotMatch(pattern, r.GetProperty("ref").GetString()!);
    }

    [Fact]
    public void Money_vectors_cover_valid_and_invalid()
    {
        using var doc = Load("money.json");
        Assert.True(doc.RootElement.GetProperty("valid").GetArrayLength() >= 5);
        Assert.True(doc.RootElement.GetProperty("invalid").GetArrayLength() >= 8);
        Assert.True(doc.RootElement.GetProperty("arithmetic").GetArrayLength() >= 4);
    }

    [Fact]
    public void Allocation_vectors_parse()
    {
        using var doc = Load("money-allocation.json");
        var vectors = doc.RootElement.GetProperty("vectors");
        Assert.True(vectors.GetArrayLength() >= 8);
        foreach (var v in vectors.EnumerateArray())
        {
            Assert.True(long.TryParse(v.GetProperty("amountMinor").GetString(), out _));
            Assert.Equal(
                v.GetProperty("weights").GetArrayLength(),
                v.GetProperty("expected").GetArrayLength());
        }
    }
}
