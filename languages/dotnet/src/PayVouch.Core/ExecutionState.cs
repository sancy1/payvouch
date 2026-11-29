namespace PayVouch.Core;

/// <summary>Mirrors specification/lifecycle-execution.csv. A test keeps them in step.</summary>
public enum ExecutionState
{
    Created,
    InFlight,
    ActionRequired,
    Succeeded,
    Rejected,
    Unknown,
    NotExecuted,
    Quarantined,
}
