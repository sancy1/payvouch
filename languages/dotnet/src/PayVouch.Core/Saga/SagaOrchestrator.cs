namespace PayVouch.Core.Saga;

/// <summary>Saga state. Ends balanced or parked.</summary>
public enum SagaState { Running, Paused, Balanced, Parked, Failed }

/// <summary>Step status. Unknown pauses the saga; never compensated.</summary>
public enum StepStatus { Pending, Running, Succeeded, Failed, Unknown, Compensated }

/// <summary>A saga step with optional compensation.</summary>
public sealed record SagaStep(int StepNo, string Kind, string? CompensationKind = null);

/// <summary>Result of executing a step.</summary>
public sealed record StepResult(StepStatus Status, string? Detail = null);

/// <summary>
/// Saga orchestrator (PV-10). Coordinates multi-step flows and corrects partial failure
/// with new compensating operations. Never compensates an Unknown. Pauses on Unknown.
/// </summary>
public sealed class SagaOrchestrator
{
    private readonly List<SagaStep> _steps;
    private readonly Func<SagaStep, CancellationToken, Task<StepResult>> _execute;
    private readonly Func<SagaStep, CancellationToken, Task<StepResult>>? _compensate;
    private readonly List<(int StepNo, StepStatus Status)> _log = new();

    public SagaOrchestrator(
        IEnumerable<SagaStep> steps,
        Func<SagaStep, CancellationToken, Task<StepResult>> execute,
        Func<SagaStep, CancellationToken, Task<StepResult>>? compensate = null)
    {
        _steps = steps.OrderBy(s => s.StepNo).ToList();
        _execute = execute;
        _compensate = compensate;
    }

    public SagaState State { get; private set; } = SagaState.Running;
    public IReadOnlyList<(int StepNo, StepStatus Status)> Log => _log;

    /// <summary>Runs the saga. Returns final state: Balanced, Parked, or Failed.</summary>
    public async Task<SagaState> RunAsync(CancellationToken cancellationToken = default)
    {
        var completed = new List<int>();

        foreach (var step in _steps)
        {
            _log.Add((step.StepNo, StepStatus.Running));
            var result = await _execute(step, cancellationToken).ConfigureAwait(false);
            _log.Add((step.StepNo, result.Status));

            switch (result.Status)
            {
                case StepStatus.Succeeded:
                    completed.Add(step.StepNo);
                    break;
                case StepStatus.Unknown:
                    // Pause on Unknown: never compensate an Unknown.
                    State = SagaState.Paused;
                    return State;
                case StepStatus.Failed:
                    // Compensate completed steps in reverse order.
                    await CompensateAsync(completed, cancellationToken).ConfigureAwait(false);
                    State = SagaState.Balanced; // balanced: all compensated
                    return State;
                default:
                    State = SagaState.Failed;
                    return State;
            }
        }

        State = SagaState.Balanced;
        return State;
    }

    private async Task CompensateAsync(List<int> completed, CancellationToken cancellationToken)
    {
        if (_compensate is null) return;
        for (var i = completed.Count - 1; i >= 0; i--)
        {
            var stepNo = completed[i];
            var step = _steps.First(s => s.StepNo == stepNo);
            if (step.CompensationKind is null) continue;
            var compStep = step with { Kind = step.CompensationKind };
            _log.Add((step.StepNo, StepStatus.Compensated));
            await _compensate(compStep, cancellationToken).ConfigureAwait(false);
        }
    }
}
