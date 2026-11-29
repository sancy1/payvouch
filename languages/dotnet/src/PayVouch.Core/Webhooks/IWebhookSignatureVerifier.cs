namespace PayVouch.Core.Webhooks;

/// <summary>Verifies a webhook signature over the exact raw bytes, in constant time, before parsing.</summary>
public interface IWebhookSignatureVerifier
{
    bool Verify(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers);
}

/// <summary>The minimal fields extracted from a verified webhook body.</summary>
public sealed record WebhookEvent(string EventId, string? ProviderRequestRef, string? ProviderRef, string? EventType);
