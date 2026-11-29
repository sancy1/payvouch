using PayVouch.Core.Providers;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Testing;

/// <summary>What the fake provider does with a call.</summary>
public enum FakeBehaviour
{
    Accept,
    Reject,
    Delay,
    LoseResponse,
    AcceptThenLoseResponse,
    NotFound,
    Redirect,
}

/// <summary>One recorded provider call.</summary>
public sealed record ProviderCall(string Reference, string PayloadHash, DateTimeOffset At);

/// <summary>
/// Scripted fake provider for conformance tests. Honours per-reference behaviour scripts,
/// records every call, and can emit webhooks (including duplicates and reordering).
/// Lives in PayVouch.Testing only; the core never references this assembly, so it cannot
/// be selected in production configuration.
/// </summary>
public sealed class FakeProvider : IProviderAdapter
{
    private readonly Dictionary<string, Queue<FakeBehaviour>> _scripts = new(StringComparer.Ordinal);
    private readonly List<ProviderCall> _calls = [];
    private readonly FakeClock _clock;

    public FakeProvider(FakeClock? clock = null) => _clock = clock ?? new FakeClock();

    public string ProviderId => "fake";

    public ProviderCapabilities Capabilities { get; } = new(Initiate: true, StatusQuery: true, WebhookVerification: true);

    public async Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default)
    {
        try
        {
            var outcome = await CallAsync(request.ProviderRequestRef, request.ProviderRequestRef, cancellationToken).ConfigureAwait(false);
            return outcome.Kind switch
            {
                FakeOutcomeKind.Accepted => InitiateResult.Ok($"fake-{request.ProviderRequestRef}"),
                FakeOutcomeKind.Rejected => InitiateResult.Fail(new ProviderError(ProviderErrorKind.Rejected, outcome.Reason, "fake declined")),
                FakeOutcomeKind.NotFound => InitiateResult.Fail(new ProviderError(ProviderErrorKind.NotFound, outcome.Reason, "fake not found")),
                _ => InitiateResult.Fail(new ProviderError(ProviderErrorKind.Unknown, null, "unexpected fake outcome")),
            };
        }
        catch (TimeoutException ex)
        {
            // Lost response: the provider may have accepted. This is Unknown, never failure.
            return new InitiateResult(false, null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
    }

    public Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default)
    {
        var outcome = Query(providerRequestRef);
        return Task.FromResult(outcome.Kind switch
        {
            FakeOutcomeKind.Accepted => new StatusResult("accepted", $"fake-{providerRequestRef}", null),
            FakeOutcomeKind.Rejected => new StatusResult("rejected", null, new ProviderError(ProviderErrorKind.Rejected, outcome.Reason, "fake declined")),
            FakeOutcomeKind.NotFound => new StatusResult("not_found", null, new ProviderError(ProviderErrorKind.NotFound, outcome.Reason, "fake not found")),
            _ => new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.Unknown, null, "unexpected fake outcome")),
        });
    }

    public Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default)
    {
        var signature = headers.TryGetValue("x-fake-signature", out var sig) ? sig : null;
        return Task.FromResult(signature == "valid"
            ? WebhookVerification.Ok("payment.completed")
            : WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, null, "invalid fake webhook signature")));
    }

    public IReadOnlyList<ProviderCall> Calls => _calls;
    public int CallCount => _calls.Count;

    /// <summary>Script the behaviour for a reference. Last scripted behaviour repeats.</summary>
    public void Script(string reference, params FakeBehaviour[] behaviours)
    {
        var queue = new Queue<FakeBehaviour>(behaviours);
        _scripts[reference] = queue;
    }

    /// <summary>Script the default behaviour for unscripted references.</summary>
    public FakeBehaviour DefaultBehaviour { get; set; } = FakeBehaviour.Accept;

    /// <summary>Simulates one provider call. Returns the outcome; LoseResponse throws TimeoutException after recording.</summary>
    public async Task<FakeOutcome> CallAsync(string reference, string payload, CancellationToken cancellationToken = default)
    {
        _calls.Add(new ProviderCall(reference, Convert.ToHexString(
            System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(payload))), _clock.GetUtcNow()));

        var behaviour = NextBehaviour(reference);
        switch (behaviour)
        {
            case FakeBehaviour.Delay:
                await Task.Delay(TimeSpan.FromSeconds(30), cancellationToken).ConfigureAwait(false);
                return new FakeOutcome(FakeOutcomeKind.Accepted, reference);
            case FakeBehaviour.LoseResponse:
            case FakeBehaviour.AcceptThenLoseResponse:
                // The provider DID accept; the response is lost. This is the Unknown case.
                throw new TimeoutException("fake provider lost the response");
            case FakeBehaviour.Reject:
                return new FakeOutcome(FakeOutcomeKind.Rejected, reference, "fake_decline");
            case FakeBehaviour.NotFound:
                return new FakeOutcome(FakeOutcomeKind.NotFound, reference);
            default:
                return new FakeOutcome(FakeOutcomeKind.Accepted, reference);
        }
    }

    /// <summary>Status query: what the provider would report now for a reference.</summary>
    public FakeOutcome Query(string reference)
    {
        var behaviour = NextBehaviour(reference, consume: false);
        return behaviour switch
        {
            FakeBehaviour.Reject => new FakeOutcome(FakeOutcomeKind.Rejected, reference, "fake_decline"),
            FakeBehaviour.NotFound => new FakeOutcome(FakeOutcomeKind.NotFound, reference),
            _ => new FakeOutcome(FakeOutcomeKind.Accepted, reference),
        };
    }

    private FakeBehaviour NextBehaviour(string reference, bool consume = true)
    {
        if (_scripts.TryGetValue(reference, out var queue) && queue.Count > 0)
        {
            var next = queue.Peek();
            if (consume) queue.Dequeue();
            if (queue.Count == 0) _scripts.Remove(reference);
            return next;
        }
        return DefaultBehaviour;
    }
}

public enum FakeOutcomeKind { Accepted, Rejected, NotFound }

public sealed record FakeOutcome(FakeOutcomeKind Kind, string Reference, string? Reason = null);
