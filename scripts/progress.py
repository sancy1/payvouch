#!/usr/bin/env python3
"""PayVouch progress report. Reads docs/delivery/backlog/sprints.csv and prints
per-phase and overall completion, weighted by effort_days (sprint count shown too).
A sprint counts as done only when its status is exactly 'Done'."""
import csv
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SPRINTS = ROOT / "docs" / "delivery" / "backlog" / "sprints.csv"


def load():
    with open(SPRINTS, newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


def pct(done, total):
    return f"{100.0 * done / total:5.1f}%" if total else "  n/a"


def main():
    rows = load()
    phases = {}
    for r in rows:
        p = phases.setdefault(r["phase"], {"sprints": 0, "done": 0, "days": 0, "done_days": 0})
        p["sprints"] += 1
        p["days"] += int(r["effort_days"])
        if r["status"] == "Done":
            p["done"] += 1
            p["done_days"] += int(r["effort_days"])

    total_s = sum(p["sprints"] for p in phases.values())
    total_d = sum(p["days"] for p in phases.values())
    done_s = sum(p["done"] for p in phases.values())
    done_d = sum(p["done_days"] for p in phases.values())

    print(f"{'Phase':<6} {'Sprints':>14} {'Effort days':>18} {'Status':>10}")
    for name in sorted(phases):
        p = phases[name]
        print(f"{name:<6} {p['done']:>3}/{p['sprints']:<3} ({pct(p['done'], p['sprints'])}) "
              f"{p['done_days']:>5}/{p['days']:<4} ({pct(p['done_days'], p['days'])}) "
              f"{'COMPLETE' if p['done'] == p['sprints'] else ''}")
    print("-" * 60)
    print(f"{'ALL':<6} {done_s:>3}/{total_s:<3} ({pct(done_s, total_s)}) "
          f"{done_d:>5}/{total_d:<4} ({pct(done_d, total_d)})")
    print(f"\n{done_s} of {total_s} sprints done; {done_d} of {total_d} effort days done.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
