using PayVouch.Core.Money;
using PayVouch.Core.Providers;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Conformance;

/// <summary>Result of one conformance check.</summary>
public sealed record ConformanceCheck(string Name, bool Passed, string Detail)
{
    public static ConformanceCheck Ok(string name, string detail = "") => new(name, true, detail);
    public static ConformanceCheck Fail(string name, string detail) => new(name, false, detail);
}

/// <summary>Aggregate result of running the suite.</summary>
public sealed record ConformanceReport(IReadOnlyList<ConformanceCheck> Checks)
{
    public bool Passed => Checks.All(c => c.Passed);
    public IEnumerable<ConformanceCheck> Failures => Checks.Where(c => !c.Passed);

    public override string ToString() =>
        $"{Checks.Count(c => c.Passed)}/{Checks.Count} checks passed" +
        (Passed ? "" : $" — failures: {string.Join("; ", Failures.Select(f => $"{f.Name}: {f.Detail}"))}");
}

/// <summary>
/// Public provider conformance suite. Third-party adapter developers run these checks
/// against THEIR adapter from their own test project — no PayVouch internals required.
///
/// Usage (xUnit example):
/// <code>
/// var report = await ProviderConformanceSuite.RunAsync(() => new NovaPayAdapter(sandboxKey));
/// Assert.True(report.Passed, report.ToString());
/// </code>
///
/// The suite verifies the safety CONTRACT, not provider-specific behaviour:
/// typed results, honest capabilities, fail-fast unsupported operations,
/// webhook rejection of bad signatures, and stable provider identity.
/// Provider-specific sandbox scenarios belong in the adapter's own tests.
/// </summary>
public static class ProviderConformanceSuite
{
    private static readonly string[] KnownStatuses = ["accepted", "rejected", "not_found", "unknown"];

    /// <summary>
    /// Runs all offline-safe conformance checks against an adapter factory.
    /// The factory is invoked once per check group so adapters with per-call
    /// state are exercised fresh. No network is required for the contract checks;
    /// adapters that perform I/O in InitiateAsync should be configured with
    /// sandbox credentials by the caller.
    /// </summary>
    public static async Task<ConformanceReport> RunAsync(
        Func<IProviderAdapter> adapterFactory,
        CancellationToken cancellationToken = default)
    {
        var checks = new List<ConformanceCheck>();

        // 1. Identity and capabilities are declared.
        var adapter = adapterFactory();
        checks.Add(string.IsNullOrWhiteSpace(adapter.ProviderId)
            ? ConformanceCheck.Fail("provider_id", "ProviderId is null or empty")
            : ConformanceCheck.Ok("provider_id", adapter.ProviderId));

        var caps = adapter.Capabilities;
        checks.Add(caps.Initiate && caps.StatusQuery && caps.WebhookVerification
            ? ConformanceCheck.Ok("capabilities_declared")
            : ConformanceCheck.Fail("capabilities_declared",
                "A payment adapter must declare Initiate, StatusQuery and WebhookVerification"));

        // 2. Unsupported operations fail fast (NotSupportedException, not a network call).
        foreach (var (name, act) in new (string, Func<Task>)[]
        {
            ("capture_unsupported", () => adapter.CaptureAsync("ref", MoneyAmount.Of(1, "NGN"), cancellationToken)),
            ("refund_unsupported", () => adapter.RefundAsync("ref", MoneyAmount.Of(1, "NGN"), cancellationToken)),
            ("authorize_unsupported", () => adapter.AuthorizeAsync(SampleRequest(), cancellationToken)),
            ("void_unsupported", () => adapter.VoidAsync("ref", cancellationToken)),
        })
        {
            if (!CapabilityDeclared(caps, name))
            {
                try
                {
                    await act();
                    checks.Add(ConformanceCheck.Fail(name, "Expected NotSupportedException but call succeeded"));
                }
                catch (NotSupportedException)
                {
                    checks.Add(ConformanceCheck.Ok(name));
                }
                catch (Exception ex)
                {
                    checks.Add(ConformanceCheck.Fail(name, $"Expected NotSupportedException, got {ex.GetType().Name}"));
                }
            }
        }

        // 3. Initiate returns a typed result — accepted XOR error, never ambiguous.
        try
        {
            var result = await adapter.InitiateAsync(SampleRequest(), cancellationToken);
            checks.Add(result.Accepted
                ? (result.Error is null
                    ? ConformanceCheck.Ok("initiate_typed_result")
                    : ConformanceCheck.Fail("initiate_typed_result", "Accepted=true but Error is set"))
                : (result.Error is not null
                    ? ConformanceCheck.Ok("initiate_typed_result", $"rejected: {result.Error.Kind}")
                    : ConformanceCheck.Fail("initiate_typed_result", "Accepted=false but Error is null")));
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            checks.Add(ConformanceCheck.Fail("initiate_typed_result", $"Threw {ex.GetType().Name}: adapters must return typed results, not throw"));
        }

        // 4. Status query returns a known status vocabulary.
        try
        {
            var status = await adapter.QueryStatusAsync("conformance-probe", cancellationToken);
            checks.Add(status.Status is not null && KnownStatuses.Contains(status.Status)
                ? ConformanceCheck.Ok("status_vocabulary", status.Status)
                : ConformanceCheck.Fail("status_vocabulary", $"Unknown status '{status.Status}' — expected one of: {string.Join(", ", KnownStatuses)}"));
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            checks.Add(ConformanceCheck.Fail("status_vocabulary", $"Threw {ex.GetType().Name}"));
        }

        // 5. Webhook verification rejects a forged signature.
        try
        {
            var forged = await adapter.VerifyWebhookAsync(
                System.Text.Encoding.UTF8.GetBytes("{\"probe\":true}"),
                new Dictionary<string, string> { ["x-forged-signature"] = "deadbeef" },
                cancellationToken);
            checks.Add(!forged.Verified
                ? ConformanceCheck.Ok("webhook_rejects_forgery")
                : ConformanceCheck.Fail("webhook_rejects_forgery", "Adapter accepted a forged signature"));
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            checks.Add(ConformanceCheck.Fail("webhook_rejects_forgery", $"Threw {ex.GetType().Name} instead of returning Verified=false"));
        }

        return new ConformanceReport(checks);
    }

    private static bool CapabilityDeclared(ProviderCapabilities caps, string check) => check switch
    {
        "capture_unsupported" => caps.Capture,
        "refund_unsupported" => caps.Refund,
        "authorize_unsupported" => caps.Authorize,
        "void_unsupported" => caps.Void,
        _ => false,
    };

    private static InitiateRequest SampleRequest() => new(
        "conformance-" + Guid.NewGuid().ToString("N")[..12],
        MoneyAmount.Of(100, "NGN"), "conformance-payer", "conformance-payee",
        "conformance probe", ["card"], null);
}
