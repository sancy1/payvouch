using System.Text.RegularExpressions;
using PayVouch.Core.Providers;
using YamlDotNet.Serialization;
using YamlDotNet.Serialization.NamingConventions;

namespace PayVouch.Providers;

/// <summary>Loads provider profiles from YAML (conformance/provider-profiles/*/profile.yaml).</summary>
public static partial class ProviderProfileLoader
{
    [GeneratedRegex(@"^(unverified|documented|probed|documented_and_probed)$")]
    private static partial Regex StatusPattern();

    public static ProviderProfile Load(string yaml)
    {
        var deserializer = new DeserializerBuilder()
            .WithNamingConvention(UnderscoredNamingConvention.Instance)
            .IgnoreUnmatchedProperties()
            .Build();
        var raw = deserializer.Deserialize<RawProfile>(yaml)
            ?? throw new InvalidOperationException("Empty provider profile.");

        var facts = new Dictionary<string, ProfileFact>(StringComparer.Ordinal);
        foreach (var (key, fact) in raw.Facts ?? new Dictionary<string, RawFact>())
        {
            if (!StatusPattern().IsMatch(fact.Status ?? ""))
                throw new InvalidOperationException($"Profile fact '{key}' has invalid status '{fact.Status}'.");
            facts[key] = new ProfileFact(
                fact.Value ?? "unverified",
                fact.Status switch
                {
                    "unverified" => ProfileFactStatus.Unverified,
                    "documented" => ProfileFactStatus.Documented,
                    "probed" => ProfileFactStatus.Probed,
                    "documented_and_probed" => ProfileFactStatus.DocumentedAndProbed,
                    _ => throw new InvalidOperationException($"Profile fact '{key}' has invalid status '{fact.Status}'."),
                },
                fact.Evidence ?? []);
        }

        return new ProviderProfile(raw.Provider ?? throw new InvalidOperationException("Profile missing provider."),
            raw.ProfileVersion, raw.SafeForRetry, raw.SafeForFailover, facts);
    }

    public static ProviderProfile LoadFile(string path) => Load(File.ReadAllText(path));

    private sealed class RawProfile
    {
        public string? Provider { get; set; }
        public int ProfileVersion { get; set; }
        public bool SafeForRetry { get; set; }
        public bool SafeForFailover { get; set; }
        public Dictionary<string, RawFact>? Facts { get; set; }
    }

    private sealed class RawFact
    {
        public string? Value { get; set; }
        public string? Status { get; set; }
        public List<string>? Evidence { get; set; }
    }
}
