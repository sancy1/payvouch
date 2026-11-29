namespace PayVouch.Testing;

/// <summary>A webhook delivery as the provider would send it.</summary>
public sealed record FakeWebhook(string EventId, string Type, string Payload, int Sequence);

/// <summary>
/// Simulates webhook delivery: normal, duplicate and reordered. The inbox (P1.6) consumes these.
/// </summary>
public sealed class FakeWebhookInbox
{
    private readonly List<FakeWebhook> _pending = [];
    private int _sequence;

    public void Enqueue(string type, string payload)
    {
        _pending.Add(new FakeWebhook($"evt-{++_sequence}", type, payload, _sequence));
    }

    /// <summary>Delivers the next webhook. Duplicates are possible when <paramref name="duplicate"/> is true.</summary>
    public FakeWebhook? Dequeue(bool duplicate = false)
    {
        if (_pending.Count == 0) return null;
        var next = _pending[0];
        _pending.RemoveAt(0);
        return duplicate ? next with { } : next; // same EventId: a true duplicate
    }

    /// <summary>Reorders remaining webhooks (simulates out-of-order delivery).</summary>
    public void Reorder()
    {
        if (_pending.Count < 2) return;
        (_pending[0], _pending[1]) = (_pending[1], _pending[0]);
    }

    public int PendingCount => _pending.Count;
}
