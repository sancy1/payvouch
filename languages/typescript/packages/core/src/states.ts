// Mirrors specification/lifecycle-execution.csv. A test keeps them in step.
export const EXECUTION_STATES = [
  'CREATED',
  'IN_FLIGHT',
  'ACTION_REQUIRED',
  'SUCCEEDED',
  'REJECTED',
  'UNKNOWN',
  'NOT_EXECUTED',
  'QUARANTINED',
] as const;

export type ExecutionState = (typeof EXECUTION_STATES)[number];
