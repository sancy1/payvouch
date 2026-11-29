import csv
from pathlib import Path

from payvouch.core.states import ExecutionState

ROOT = next(p for p in Path(__file__).resolve().parents if (p / "conformance").is_dir())


def test_execution_states_match_the_specification() -> None:
    with (ROOT / "specification" / "lifecycle-execution.csv").open(encoding="utf-8") as handle:
        spec = {row[key] for row in csv.DictReader(handle) for key in ("from", "to")}
    assert spec == {state.value for state in ExecutionState}


def test_shared_scenarios_are_visible() -> None:
    assert len(list((ROOT / "conformance" / "scenarios").glob("C-*.yaml"))) == 16
