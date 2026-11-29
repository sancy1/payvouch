namespace PayVouch.Testing.Scenarios;

/// <summary>A parsed conformance scenario (conformance/scenarios/C-NNN.yaml).</summary>
public sealed record Scenario(
    string Id,
    int Phase,
    string Title,
    IReadOnlyList<string> Features,
    IReadOnlyList<string> Given,
    IReadOnlyList<string> When,
    IReadOnlyDictionary<string, object?> Expect,
    bool FromReferenceDemo);
