using System.Text.RegularExpressions;
using YamlDotNet.Serialization;
using YamlDotNet.Serialization.NamingConventions;

namespace PayVouch.Testing.Scenarios;

public sealed class ScenarioFormatException : Exception
{
    public ScenarioFormatException(string message) : base(message) { }
}

/// <summary>Loads and validates conformance scenario YAML files.</summary>
public static partial class ScenarioLoader
{
    [GeneratedRegex(@"^C-\d{3}$")]
    private static partial Regex IdPattern();

    public static Scenario Load(string yaml)
    {
        var raw = new DeserializerBuilder()
            .WithNamingConvention(CamelCaseNamingConvention.Instance)
            .IgnoreUnmatchedProperties()
            .Build()
            .Deserialize<RawScenario>(yaml)
            ?? throw new ScenarioFormatException("empty scenario");

        if (raw.Id is null || !IdPattern().IsMatch(raw.Id))
            throw new ScenarioFormatException($"bad scenario id: {raw.Id}");
        if (raw.Phase is null or < 1 or > 6) throw new ScenarioFormatException($"{raw.Id}: phase out of range");
        if (string.IsNullOrWhiteSpace(raw.Title)) throw new ScenarioFormatException($"{raw.Id}: missing title");
        if (raw.Features is null || raw.Features.Count == 0) throw new ScenarioFormatException($"{raw.Id}: no features");
        if (raw.Given is null || raw.Given.Count == 0) throw new ScenarioFormatException($"{raw.Id}: no given");
        if (raw.When is null || raw.When.Count == 0) throw new ScenarioFormatException($"{raw.Id}: no when");
        if (raw.Expect is null || raw.Expect.Count == 0) throw new ScenarioFormatException($"{raw.Id}: no expect");

        return new Scenario(raw.Id, raw.Phase.Value, raw.Title, raw.Features, raw.Given, raw.When,
            raw.Expect.ToDictionary(kv => kv.Key, kv => (object?)kv.Value), raw.FromReferenceDemo);
    }

    public static IReadOnlyList<Scenario> LoadDirectory(string path)
    {
        var scenarios = new List<Scenario>();
        foreach (var file in Directory.GetFiles(path, "C-*.yaml").OrderBy(f => f, StringComparer.Ordinal))
            scenarios.Add(Load(File.ReadAllText(file)));
        return scenarios;
    }

    private sealed class RawScenario
    {
        public string? Id { get; set; }
        public int? Phase { get; set; }
        public string? Title { get; set; }
        public List<string>? Features { get; set; }
        public List<string>? Given { get; set; }
        public List<string>? When { get; set; }
        public Dictionary<string, object>? Expect { get; set; }
        public bool FromReferenceDemo { get; set; }
    }
}
