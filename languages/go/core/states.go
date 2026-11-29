package core

// ExecutionState mirrors specification/lifecycle-execution.csv. A test keeps them in step.
type ExecutionState string

const (
	StateCreated        ExecutionState = "CREATED"
	StateInFlight       ExecutionState = "IN_FLIGHT"
	StateActionRequired ExecutionState = "ACTION_REQUIRED"
	StateSucceeded      ExecutionState = "SUCCEEDED"
	StateRejected       ExecutionState = "REJECTED"
	StateUnknown        ExecutionState = "UNKNOWN"
	StateNotExecuted    ExecutionState = "NOT_EXECUTED"
	StateQuarantined    ExecutionState = "QUARANTINED"
)

// ExecutionStates lists every state.
func ExecutionStates() []ExecutionState {
	return []ExecutionState{
		StateCreated,
		StateInFlight,
		StateActionRequired,
		StateSucceeded,
		StateRejected,
		StateUnknown,
		StateNotExecuted,
		StateQuarantined,
	}
}
