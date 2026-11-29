# Outcomes and resolution (PV-06)

Status: draft for approval (P0.4-S2). Language-neutral.

## Typed outcomes

Every provider call returns exactly one of:

| Outcome | Meaning | May retry? |
|---|---|---|
| `Succeeded` | Provider confirmed success | n/a |
| `Rejected` | Provider confirmed rejection (hard or soft decline) | Only per PV-12 policy, Phase 2+ |
| `Unknown` | Result not established (timeout, lost response, unclear answer) | **Never automatically**; resolved by evidence |

`Unknown` is its own type. It has **no retry operation**. Phase 1 makes no second attempt at all; Phase 2 adds the Execution Permit (IN-01) as the only path.

## Resolution results

The resolver turns Unknown into a fact using, in order: status queries, webhook evidence, settlement files.

| Result | Meaning |
|---|---|
| `Succeeded` | Evidence confirms the money moved |
| `Rejected` | Evidence confirms it did not |
| `NotExecuted` | Conclusive proof the request never executed — **only** per a reviewed provider profile that says when "not found" is final |
| `StillUnknown` | Evidence inconclusive; operation stays Unknown and ages on the unresolved queue |
| `Quarantined` | Conflicting or unmapped evidence; a human case is opened |

## Rules

- Resolution **reads**; it never writes money.
- No transition turns Unknown into a failure without evidence (done-when).
- Unmapped provider status → Quarantined, never guessed.
- Late money after expiry is representable: `NOT_EXECUTED,late_success_evidence → QUARANTINED` and `ACTION_REQUIRED,action_expired → UNKNOWN` (expiry is not proof of non-payment).
- Unresolved queue exposes age, value and owner for every Unknown operation.
