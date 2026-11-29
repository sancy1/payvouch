using System.Security.Cryptography;
using System.Text.Json;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>
/// PV-36: official NIST ACVP ML-DSA sigVer vectors (FIPS 204).
/// Source: github.com/usnistgov/ACVP-Server gen-val/json-files/ML-DSA-sigVer-FIPS204
/// Downloaded 2026-11-29 to conformance/nist-vectors/.
/// Group tgId=3 is ML-DSA-65, external interface, pure (hashAlg=none) â€” verified via MLDsa.VerifyData
/// with the vector's context (the BCL exposes context as the third parameter).
/// </summary>
public class PqNistVectorTests
{
    private static string VectorsDir()
    {
        // tests run from languages/dotnet/tests/PayVouch.Core.Tests/bin/Debug/net10.0
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !File.Exists(Path.Combine(dir.FullName, "conformance", "nist-vectors", "ML-DSA-sigVer-internalProjection.json")))
            dir = dir.Parent;
        Assert.NotNull(dir);
        return Path.Combine(dir!.FullName, "conformance", "nist-vectors");
    }

    private static (JsonElement Group, Dictionary<int, bool> Expected) LoadVectors()
    {
        var dir = VectorsDir();
        using var projection = JsonDocument.Parse(File.ReadAllText(Path.Combine(dir, "ML-DSA-sigVer-internalProjection.json")));
        using var expected = JsonDocument.Parse(File.ReadAllText(Path.Combine(dir, "ML-DSA-sigVer-expectedResults.json")));

        JsonElement group = default;
        foreach (var g in projection.RootElement.GetProperty("testGroups").EnumerateArray())
        {
            if (g.GetProperty("tgId").GetInt32() == 3) // ML-DSA-65 external pure
            {
                group = g.Clone();
                break;
            }
        }
        Assert.Equal(JsonValueKind.Object, group.ValueKind);

        var expectedMap = new Dictionary<int, bool>();
        foreach (var g in expected.RootElement.GetProperty("testGroups").EnumerateArray())
        {
            if (g.GetProperty("tgId").GetInt32() != 3) continue;
            foreach (var t in g.GetProperty("tests").EnumerateArray())
                expectedMap[t.GetProperty("tcId").GetInt32()] = t.GetProperty("testPassed").GetBoolean();
        }
        return (group, expectedMap);
    }

    [Fact]
    public void Nist_ml_dsa_65_sigver_vectors()
    {
        var (group, expectedMap) = LoadVectors();
        Assert.Equal("ML-DSA-65", group.GetProperty("parameterSet").GetString());
        Assert.Equal("pure", group.GetProperty("preHash").GetString());

        var tests = group.GetProperty("tests");
        Assert.True(tests.GetArrayLength() > 0);

        var checkedCount = 0;
        foreach (var test in tests.EnumerateArray())
        {
            var tcId = test.GetProperty("tcId").GetInt32();
            Assert.True(expectedMap.TryGetValue(tcId, out var shouldPass), $"missing expected result for tcId {tcId}");

            var pk = Convert.FromHexString(test.GetProperty("pk").GetString()!);
            var message = Convert.FromHexString(test.GetProperty("message").GetString()!);
            var context = Convert.FromHexString(test.GetProperty("context").GetString()!);
            var signature = Convert.FromHexString(test.GetProperty("signature").GetString()!);

            using var key = MLDsa.ImportMLDsaPublicKey(MLDsaAlgorithm.MLDsa65, pk);
            var actual = key.VerifyData(message, signature, context);
            Assert.Equal(shouldPass, actual);
            checkedCount++;
        }
        Assert.True(checkedCount >= 10, $"expected at least 10 vectors, checked {checkedCount}");
    }
}
