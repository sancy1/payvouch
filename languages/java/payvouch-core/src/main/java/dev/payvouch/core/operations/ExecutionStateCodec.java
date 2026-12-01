package dev.payvouch.core.operations;

import dev.payvouch.core.ExecutionState;

/** Storage-string codec for {@link ExecutionState} (UPPER_SNAKE form). */
public final class ExecutionStateCodec {
    private ExecutionStateCodec() { }

    public static String toStorageString(ExecutionState state) {
        return switch (state) {
            case CREATED -> "CREATED";
            case IN_FLIGHT -> "IN_FLIGHT";
            case ACTION_REQUIRED -> "ACTION_REQUIRED";
            case SUCCEEDED -> "SUCCEEDED";
            case REJECTED -> "REJECTED";
            case UNKNOWN -> "UNKNOWN";
            case NOT_EXECUTED -> "NOT_EXECUTED";
            case QUARANTINED -> "QUARANTINED";
        };
    }

    public static ExecutionState fromStorageString(String value) {
        return switch (value) {
            case "CREATED" -> ExecutionState.CREATED;
            case "IN_FLIGHT" -> ExecutionState.IN_FLIGHT;
            case "ACTION_REQUIRED" -> ExecutionState.ACTION_REQUIRED;
            case "SUCCEEDED" -> ExecutionState.SUCCEEDED;
            case "REJECTED" -> ExecutionState.REJECTED;
            case "UNKNOWN" -> ExecutionState.UNKNOWN;
            case "NOT_EXECUTED" -> ExecutionState.NOT_EXECUTED;
            case "QUARANTINED" -> ExecutionState.QUARANTINED;
            default -> throw new IllegalArgumentException("Unknown execution state '" + value + "'.");
        };
    }
}
