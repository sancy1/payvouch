"""DRAFT contract. Confirm in sprint P0.4-S2 before building on it."""

from dataclasses import dataclass
from enum import StrEnum
from typing import Protocol


class ProviderResultKind(StrEnum):
    UNKNOWN = "UNKNOWN"
    SUCCEEDED = "SUCCEEDED"
    REJECTED = "REJECTED"
    ACTION_REQUIRED = "ACTION_REQUIRED"


@dataclass(frozen=True, slots=True)
class InitiateRequest:
    reference: str
    amount_minor: int
    currency: str


@dataclass(frozen=True, slots=True)
class ProviderResult:
    kind: ProviderResultKind
    provider_reference: str | None = None
    action_url: str | None = None
    reason: str | None = None


class ProviderAdapter(Protocol):
    async def initiate(self, request: InitiateRequest) -> ProviderResult:
        """A financial write. Must not retry. If the outcome is not established, report UNKNOWN."""
        ...

    async def query(self, reference: str) -> ProviderResult:
        """Read only."""
        ...
