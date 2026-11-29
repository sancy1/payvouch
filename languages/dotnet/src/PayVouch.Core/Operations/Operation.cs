namespace PayVouch.Core.Operations;

public static class ExecutionStateExtensions
{
    public static string ToStorageString(this ExecutionState state) => state switch
    {
        ExecutionState.Created => "CREATED",
        ExecutionState.InFlight => "IN_FLIGHT",
        ExecutionState.ActionRequired => "ACTION_REQUIRED",
        ExecutionState.Succeeded => "SUCCEEDED",
        ExecutionState.Rejected => "REJECTED",
        ExecutionState.Unknown => "UNKNOWN",
        ExecutionState.NotExecuted => "NOT_EXECUTED",
        ExecutionState.Quarantined => "QUARANTINED",
        _ => throw new ArgumentOutOfRangeException(nameof(state)),
    };

    public static ExecutionState FromStorageString(string value) => value switch
    {
        "CREATED" => ExecutionState.Created,
        "IN_FLIGHT" => ExecutionState.InFlight,
        "ACTION_REQUIRED" => ExecutionState.ActionRequired,
        "SUCCEEDED" => ExecutionState.Succeeded,
        "REJECTED" => ExecutionState.Rejected,
        "UNKNOWN" => ExecutionState.Unknown,
        "NOT_EXECUTED" => ExecutionState.NotExecuted,
        "QUARANTINED" => ExecutionState.Quarantined,
        _ => throw new ArgumentException($"Unknown execution state '{value}'.", nameof(value)),
    };
}

/// <summary>One logical money movement. Identity is created before any provider call (INV-1).</summary>
public sealed record Operation(
    Guid OperationId,
    PublicRef PublicRef,
    Guid TenantId,
    Guid IntentId,
    int IntentVersion,
    ExecutionState State);

/// <summary>One provider call within an operation. Phase 1: exactly one attempt.</summary>
public sealed record Attempt(
    Guid OperationId,
    Guid TenantId,
    int AttemptNo,
    string ProviderId,
    string ProviderRequestRef,
    string? ProviderRef,
    string DispatchState,
    long FencingToken,
    int? LeaseSeconds = null);
