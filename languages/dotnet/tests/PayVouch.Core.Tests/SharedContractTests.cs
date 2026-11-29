using PayVouch.Core;
using Xunit;

namespace PayVouch.Core.Tests;

public class SharedContractTests
{
    private static string Root()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return dir?.FullName ?? throw new InvalidOperationException("repository root not found");
    }

    [Fact]
    public void Execution_states_match_the_specification()
    {
        var spec = File.ReadLines(Path.Combine(Root(), "specification", "lifecycle-execution.csv"))
            .Skip(1).Where(l => l.Length > 0).Select(l => l.Split(','))
            .SelectMany(c => new[] { c[0], c[2] })
            .Select(s => s.Replace("_", "", StringComparison.Ordinal)).ToHashSet(StringComparer.OrdinalIgnoreCase);
        Assert.True(spec.SetEquals(Enum.GetNames<ExecutionState>()));
    }

    [Fact]
    public void Shared_scenarios_are_visible()
    {
        Assert.Equal(16, Directory.GetFiles(Path.Combine(Root(), "conformance", "scenarios"), "C-*.yaml").Length);
    }
}
