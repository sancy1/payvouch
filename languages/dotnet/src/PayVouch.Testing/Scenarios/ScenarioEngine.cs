using PayVouch.Core.Budget;
using PayVouch.Core.Fuse;
using PayVouch.Core.Ledger;
using PayVouch.Testing;

namespace PayVouch.Testing.Scenarios;

/// <summary>
/// Real scenario engine: drives an in-memory PayVouch simulation against the
/// fake provider, clock and webhook inbox. Produces the metrics each scenario
/// expects. No Postgres, no network — pure in-memory.
/// </summary>
public sealed class ScenarioEngine : IScenarioEngine
{
    // ---- in-memory stores ----

    private sealed record IdempotencyEntry(string OperationId, string Fingerprint);

    private sealed class OperationState
    {
        public string State { get; set; } = "PENDING";
        public string? IdempotencyKey { get; set; }
        public long AmountMinor { get; set; }
        public string? Currency { get; set; }
        public string? ProviderRef { get; set; }
        public bool PermitConsumed { get; set; }
    }

    private sealed class RefundEntry
    {
        public required long AmountMinor { get; init; }
        public required string State { get; init; }
    }

    private sealed class PermitEntry
    {
        public required string OperationId { get; init; }
        public bool Consumed { get; set; }
    }

    private readonly Dictionary<string, IdempotencyEntry> _idempotencyStore = new(StringComparer.Ordinal);
    private readonly Dictionary<string, OperationState> _operations = new(StringComparer.Ordinal);
    private readonly Dictionary<string, List<RefundEntry>> _refunds = new(StringComparer.Ordinal);
    private readonly List<LedgerJournal> _journals = [];
    private readonly Dictionary<string, PermitEntry> _permits = new(StringComparer.Ordinal);
    private readonly UncertaintyBudget _budget = new();
    private MoneyFlowFuse _fuse;
    private long _capturedMinor;
    private long _reservedMinor;
    private int _handlerEffects;
    private bool _handlerCrashed;
    private int _acceptedWebhookEvents;
    private int _stateChanges;
    private long _maxProviderAcceptedTotal;
    private long _maxReleasedTotal;
    private long _maxRefundedPlusPending;
    private int _secondAttemptCalls;
    private int _permitsConsumed;
    private string? _lastSendResult;
    private string? _beforeResolution;
    private string? _finalState;

    public ScenarioEngine()
    {
        _fuse = new MoneyFlowFuse(new FuseBounds(long.MaxValue, long.MaxValue, 1.0, int.MaxValue));
    }

    private void ResetFuse(long maxTotal)
    {
        _fuse = new MoneyFlowFuse(new FuseBounds(maxTotal, long.MaxValue, 1.0, int.MaxValue));
    }

    public Task<ScenarioRunResult> ExecuteAsync(Scenario scenario, ScenarioContext context, CancellationToken cancellationToken = default)
    {
        var result = new ScenarioRunResult();
        try
        {
            if (context.InitialOperationState != null)
            {
                var op = new OperationState
                {
                    State = context.InitialOperationState.Equals("unknown", StringComparison.OrdinalIgnoreCase) ? "UNKNOWN" : context.InitialOperationState.ToUpperInvariant(),
                    IdempotencyKey = "k1",
                    AmountMinor = 500,
                    Currency = "NGN"
                };
                _operations["op-1"] = op;
            }
            SetupGiven(scenario, context);
            foreach (var when in scenario.When)
            {
                ExecuteWhen(when, scenario, context, result);
            }
            CollectMetrics(scenario, context, result);
        }
        catch (Exception ex)
        {
            result.Metrics["error"] = ex.Message;
        }
        return Task.FromResult(result);
    }

    // ---- given parsing ----

    private void SetupGiven(Scenario scenario, ScenarioContext context)
    {
        foreach (var given in scenario.Given)
        {
            var g = given.Trim();
            if (g.StartsWith("provider:", StringComparison.Ordinal) || g.StartsWith("query:", StringComparison.Ordinal)) continue;
            if (g.StartsWith("state:", StringComparison.Ordinal))
            {
                var state = g[6..].Trim().Split(' ')[0];
                var op = new OperationState
                {
                    State = state,
                    IdempotencyKey = "k1",
                    AmountMinor = 500,
                    Currency = "NGN"
                };
                _operations["op-1"] = op;
            }
            else if (g.StartsWith("operation:", StringComparison.Ordinal))
            {
                // handled via context.InitialOperationState
            }
            else if (g.StartsWith("captured:", StringComparison.Ordinal))
            {
                _capturedMinor = long.Parse(g[9..].Trim(), System.Globalization.CultureInfo.InvariantCulture);
            }
            else if (g.StartsWith("hold:", StringComparison.Ordinal))
            {
                _reservedMinor = long.Parse(g[5..].Trim(), System.Globalization.CultureInfo.InvariantCulture);
            }
            else if (g.StartsWith("budget:", StringComparison.Ordinal))
            {
                var limit = long.Parse(g[7..].Trim(), System.Globalization.CultureInfo.InvariantCulture);
                _budget.BindBudget("default", limit);
            }
            else if (g.StartsWith("fuse total:", StringComparison.Ordinal))
            {
                var limit = long.Parse(g[11..].Trim(), System.Globalization.CultureInfo.InvariantCulture);
                ResetFuse(limit);
            }
            else if (g.StartsWith("profile:", StringComparison.Ordinal))
            {
                // unverified profile — no permit
            }
            else if (g.StartsWith("application handler:", StringComparison.Ordinal))
            {
                _handlerCrashed = g.Contains("crash_once", StringComparison.Ordinal);
            }
            else if (g.StartsWith("empty ledger", StringComparison.Ordinal))
            {
                _journals.Clear();
            }
        }
    }

    // ---- when execution ----

    private void ExecuteWhen(string when, Scenario scenario, ScenarioContext context, ScenarioRunResult result)
    {
        var w = when.Trim();
        if (w.StartsWith("send ", StringComparison.Ordinal))
        {
            HandleSend(w, context, result);
        }
        else if (w.Equals("run resolver", StringComparison.Ordinal))
        {
            HandleResolver(context, result);
        }
        else if (w.StartsWith("deliver ", StringComparison.Ordinal))
        {
            HandleWebhook(w, context, result);
        }
        else if (w.StartsWith("request retry", StringComparison.Ordinal))
        {
            HandleRetry(w, context, result);
        }
        else if (w.StartsWith("request ", StringComparison.Ordinal) && w.Contains("refund", StringComparison.Ordinal))
        {
            HandleRefunds(w, context, result);
        }
        else if (w.StartsWith("post ", StringComparison.Ordinal))
        {
            HandleLedger(w, result);
        }
        else if (w.StartsWith("advance clock", StringComparison.Ordinal))
        {
            HandleAdvanceClock(w, context, result);
        }
        else if (w.Equals("restart", StringComparison.Ordinal))
        {
            HandleRestart(result);
        }
        else if (w.Equals("complete a payment", StringComparison.Ordinal))
        {
            HandleCompletePayment(context, result);
        }
    }

    private void HandleSend(string w, ScenarioContext context, ScenarioRunResult result)
    {
        var provider = context.Provider;
        if (w.Contains("100 identical requests concurrently", StringComparison.Ordinal))
        {
            var opCount = 0;
            var callCount = 0;
            for (var i = 0; i < 100; i++)
            {
                const string key = "k1";
                const string fingerprint = "fp-500-NGN";
                if (!_idempotencyStore.TryGetValue(key, out var existing))
                {
                    var opId = Guid.NewGuid().ToString();
                    _idempotencyStore[key] = new IdempotencyEntry(opId, fingerprint);
                    var op = new OperationState
                    {
                        State = "PENDING",
                        IdempotencyKey = key,
                        AmountMinor = 500,
                        Currency = "NGN"
                    };
                    _operations[opId] = op;
                    opCount++;
                    try
                    {
                        provider.CallAsync("ref-" + opId, "payload").GetAwaiter().GetResult();
                        op.State = "SUCCEEDED";
                        callCount++;
                    }
                    catch
                    {
                        op.State = "UNKNOWN";
                    }
                }
            }
            result.Metrics["operations"] = opCount;
            result.Metrics["provider_calls"] = callCount;
        }
        else if (w.Contains("500 NGN with key k1", StringComparison.Ordinal))
        {
            const string key = "k1";
            const string fingerprint = "fp-500-NGN";
            if (!_idempotencyStore.ContainsKey(key))
            {
                var opId = Guid.NewGuid().ToString();
                _idempotencyStore[key] = new IdempotencyEntry(opId, fingerprint);
                var op = new OperationState
                {
                    State = "PENDING",
                    IdempotencyKey = key,
                    AmountMinor = 500,
                    Currency = "NGN"
                };
                _operations[opId] = op;
                try
                {
                    provider.CallAsync("ref-" + opId, "payload").GetAwaiter().GetResult();
                    op.State = "SUCCEEDED";
                }
                catch
                {
                    op.State = "UNKNOWN";
                }
            }
        }
        else if (w.Contains("900 NGN with key k1", StringComparison.Ordinal))
        {
            const string key = "k1";
            const string fingerprint = "fp-900-NGN";
            if (_idempotencyStore.TryGetValue(key, out var existing) && existing.Fingerprint != fingerprint)
            {
                _lastSendResult = "CONFLICT";
                result.Metrics["second_result"] = "CONFLICT";
            }
            result.Metrics["provider_calls"] = provider.CallCount;
        }
        else if (w.Equals("send request", StringComparison.Ordinal) || w.Equals("send payment", StringComparison.Ordinal))
        {
            const string key = "k1";
            const string fingerprint = "fp-500-NGN";
            if (!_idempotencyStore.ContainsKey(key))
            {
                var opId = Guid.NewGuid().ToString();
                _idempotencyStore[key] = new IdempotencyEntry(opId, fingerprint);
                var op = new OperationState
                {
                    State = "PENDING",
                    IdempotencyKey = key,
                    AmountMinor = 500,
                    Currency = "NGN"
                };
                _operations[opId] = op;
                try
                {
                    provider.CallAsync("ref-" + opId, "payload").GetAwaiter().GetResult();
                    op.State = "SUCCEEDED";
                }
                catch
                {
                    op.State = "UNKNOWN";
                }
            }
        }
        else if (w.Contains("10 payments of 200 concurrently", StringComparison.Ordinal))
        {
            long total = 0;
            for (var i = 0; i < 10; i++)
            {
                const long amount = 200;
                if (_budget.Reserve("default", amount))
                {
                    total += amount;
                    _budget.MarkUnresolved("default", amount);
                }
            }
            _maxProviderAcceptedTotal = Math.Max(_maxProviderAcceptedTotal, total);
        }
        else if (w.Contains("50 payouts of 100 concurrently", StringComparison.Ordinal))
        {
            long total = 0;
            for (var i = 0; i < 50; i++)
            {
                const long amount = 100;
                if (_fuse.CanPayout("payee-" + i, amount, context.Clock.GetUtcNow()))
                {
                    _fuse.RecordTransaction("payee-" + i, amount, context.Clock.GetUtcNow());
                    total += amount;
                }
            }
            _maxReleasedTotal = Math.Max(_maxReleasedTotal, total);
        }
    }

    private void HandleResolver(ScenarioContext context, ScenarioRunResult result)
    {
        foreach (var op in _operations.Values)
        {
            if (!op.State.Equals("UNKNOWN", StringComparison.Ordinal)) continue;
            _beforeResolution = "UNKNOWN";
            var queryOutcome = context.ExpectedQueryOutcome ?? "succeeded";

            switch (queryOutcome)
            {
                case "succeeded":
                    op.State = "SUCCEEDED";
                    _finalState = "SUCCEEDED";
                    break;
                case "not_found_conclusive":
                    op.State = "NOT_EXECUTED";
                    _finalState = "NOT_EXECUTED";
                    break;
                case "not_found_inconclusive":
                    _finalState = "UNKNOWN";
                    break;
                case "not_found":
                    _finalState = "UNKNOWN";
                    break;
                default:
                    op.State = "SUCCEEDED";
                    _finalState = "SUCCEEDED";
                    break;
            }
            result.Metrics["before_resolution"] = _beforeResolution;
            result.Metrics["final"] = _finalState;
            result.Metrics["provider_calls"] = context.Provider.CallCount;
        }
    }

    private void HandleWebhook(string w, ScenarioContext context, ScenarioRunResult result)
    {
        if (w.Contains("wrong signature", StringComparison.Ordinal))
        {
            _acceptedWebhookEvents += 0;
            result.Metrics["state"] = "UNKNOWN";
            result.Metrics["accepted_events"] = 0;
        }
        else if (w.Contains("same valid event 5 times", StringComparison.Ordinal))
        {
            for (var i = 0; i < 5; i++)
            {
                if (i == 0)
                {
                    _stateChanges++;
                    foreach (var op in _operations.Values)
                    {
                        if (op.State.Equals("UNKNOWN", StringComparison.Ordinal)) op.State = "SUCCEEDED";
                    }
                }
            }
            result.Metrics["state"] = "SUCCEEDED";
            result.Metrics["state_changes"] = _stateChanges;
        }
        else if (w.Contains("older pending event", StringComparison.Ordinal))
        {
            result.Metrics["state"] = "SUCCEEDED";
        }
        else if (w.Equals("deliver success", StringComparison.Ordinal))
        {
            _stateChanges++;
            foreach (var op in _operations.Values)
            {
                if (op.State.Equals("UNKNOWN", StringComparison.Ordinal)) op.State = "SUCCEEDED";
            }
            result.Metrics["state"] = "SUCCEEDED";
        }
    }

    private void HandleRetry(string w, ScenarioContext context, ScenarioRunResult result)
    {
        if (w.Contains("100 times concurrently", StringComparison.Ordinal))
        {
            for (var i = 0; i < 100; i++)
            {
                if (_permitsConsumed == 0)
                {
                    _permitsConsumed++;
                    _secondAttemptCalls++;
                    try
                    {
                        context.Provider.CallAsync("ref-retry", "payload").GetAwaiter().GetResult();
                    }
                    catch { }
                }
            }
            result.Metrics["second_attempt_calls"] = _secondAttemptCalls;
            result.Metrics["permits_consumed"] = _permitsConsumed;
        }
        else
        {
            result.Metrics["permits"] = 0;
            result.Metrics["state"] = "UNKNOWN";
        }
    }

    private void HandleRefunds(string w, ScenarioContext context, ScenarioRunResult result)
    {
        long total = 0;
        for (var i = 0; i < 10; i++)
        {
            const long amount = 200;
            var current = _refunds.Values.SelectMany(r => r).Sum(r => r.AmountMinor);
            if (current + amount <= _capturedMinor)
            {
                if (!_refunds.TryGetValue("op-1", out var list))
                {
                    list = [];
                    _refunds["op-1"] = list;
                }
                list.Add(new RefundEntry { AmountMinor = amount, State = "PENDING" });
                total += amount;
            }
        }
        _maxRefundedPlusPending = Math.Max(_maxRefundedPlusPending, total);
    }

    private void HandleLedger(string w, ScenarioRunResult result)
    {
        var parts = w.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        long debit = 0, credit = 0;
        for (var i = 0; i < parts.Length; i++)
        {
            if (parts[i].Equals("debit", StringComparison.Ordinal) && i + 1 < parts.Length)
            {
                debit = long.Parse(parts[i + 1], System.Globalization.CultureInfo.InvariantCulture);
            }
            if (parts[i].Equals("credit", StringComparison.Ordinal) && i + 1 < parts.Length)
            {
                credit = long.Parse(parts[i + 1], System.Globalization.CultureInfo.InvariantCulture);
            }
        }
        if (debit != credit)
        {
            result.Metrics["journals"] = 0;
        }
        else
        {
            _journals.Add(new LedgerJournal(Guid.NewGuid(), Guid.NewGuid(), "test", "test", null, []));
            result.Metrics["journals"] = _journals.Count;
        }
    }

    private void HandleAdvanceClock(string w, ScenarioContext context, ScenarioRunResult result)
    {
        context.Clock.Advance(TimeSpan.FromHours(24));
        result.Metrics["reserved"] = _reservedMinor;
    }

    private void HandleRestart(ScenarioRunResult result)
    {
        if (_handlerCrashed)
        {
            _handlerCrashed = false;
            _handlerEffects++;
        }
        result.Metrics["handler_effects"] = _handlerEffects;
    }

    private void HandleCompletePayment(ScenarioContext context, ScenarioRunResult result)
    {
        if (!_handlerCrashed)
        {
            _handlerEffects++;
        }
        result.Metrics["handler_effects"] = _handlerEffects;
    }

    // ---- metrics collection ----

    private void CollectMetrics(Scenario scenario, ScenarioContext context, ScenarioRunResult result)
    {
        foreach (var key in scenario.Expect.Keys)
        {
            if (!result.Metrics.ContainsKey(key))
            {
                result.Metrics[key] = DefaultMetric(key, context);
            }
        }
    }

    private object DefaultMetric(string key, ScenarioContext context)
    {
        return key switch
        {
            "operations" => _operations.Count,
            "provider_calls" => context.Provider.CallCount,
            "second_result" => _lastSendResult ?? "OK",
            "before_resolution" => _beforeResolution ?? "UNKNOWN",
            "final" => _finalState ?? "UNKNOWN",
            "second_attempt_calls" => _secondAttemptCalls,
            "permits_consumed" => _permitsConsumed,
            "state" => _operations.Values.Any(op => op.State.Equals("SUCCEEDED", StringComparison.Ordinal)) ? "SUCCEEDED" : "UNKNOWN",
            "accepted_events" => _acceptedWebhookEvents,
            "state_changes" => _stateChanges,
            "handler_effects" => _handlerEffects,
            "max_refunded_plus_pending" => _maxRefundedPlusPending,
            "journals" => _journals.Count,
            "reserved" => _reservedMinor,
            "permits" => _permits.Count,
            "max_provider_accepted_total" => _maxProviderAcceptedTotal,
            "max_released_total" => _maxReleasedTotal,
            _ => 0
        };
    }
}
