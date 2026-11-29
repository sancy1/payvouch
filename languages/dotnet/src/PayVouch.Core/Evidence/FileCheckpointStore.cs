using System.Text.Json;

namespace PayVouch.Core.Evidence;

/// <summary>
/// Stores checkpoints outside the database (one JSON file per checkpoint).
/// Whole-chain replacement is detected by comparing the recomputed head to the
/// latest trusted checkpoint (specification/evidence.md V-EV-5).
/// </summary>
public sealed class FileCheckpointStore
{
    private readonly string _directory;

    public FileCheckpointStore(string directory)
    {
        _directory = directory;
        Directory.CreateDirectory(directory);
    }

    public void Save(Checkpoint checkpoint)
    {
        var path = PathFor(checkpoint.TenantId, checkpoint.Seq);
        File.WriteAllText(path, JsonSerializer.Serialize(checkpoint));
    }

    public Checkpoint? Latest(Guid tenantId)
    {
        if (!Directory.Exists(_directory)) return null;
        var files = Directory.GetFiles(_directory, $"{tenantId:N}-*.json");
        if (files.Length == 0) return null;
        var latest = files.Select(f => (Path: f, Seq: long.Parse(Path.GetFileNameWithoutExtension(f).Split('-')[^1], System.Globalization.CultureInfo.InvariantCulture)))
            .OrderByDescending(x => x.Seq).First();
        return JsonSerializer.Deserialize<Checkpoint>(File.ReadAllText(latest.Path));
    }

    private string PathFor(Guid tenantId, long seq) =>
        Path.Combine(_directory, $"{tenantId:N}-{seq:D20}.json");
}
