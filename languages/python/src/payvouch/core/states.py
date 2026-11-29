"""Mirrors specification/lifecycle-execution.csv. A test keeps them in step."""

from enum import StrEnum


class ExecutionState(StrEnum):
    CREATED = "CREATED"
    IN_FLIGHT = "IN_FLIGHT"
    ACTION_REQUIRED = "ACTION_REQUIRED"
    SUCCEEDED = "SUCCEEDED"
    REJECTED = "REJECTED"
    UNKNOWN = "UNKNOWN"
    NOT_EXECUTED = "NOT_EXECUTED"
    QUARANTINED = "QUARANTINED"
