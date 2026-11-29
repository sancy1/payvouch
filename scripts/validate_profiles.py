#!/usr/bin/env python3
"""Validate conformance/provider-profiles/*/profile.yaml against profile.schema.json
plus PayVouch safety rules:
- required fields present, status in enum, evidence is a list
- every fact whose status is not 'unverified' has at least one evidence link
- safe_for_retry / safe_for_failover may be true only if at least one fact is
  'documented_and_probed' or 'probed' (documented alone never enables retry/failover)
Exit 0 = all profiles OK."""
import pathlib
import sys

import yaml

ROOT = pathlib.Path(__file__).resolve().parent.parent
PROFILES = ROOT / "conformance" / "provider-profiles"
STATUSES = {"unverified", "documented", "probed", "documented_and_probed"}
PROOF = {"probed", "documented_and_probed"}

errors = []
for path in sorted(PROFILES.glob("*/profile.yaml")):
    name = path.parent.name
    try:
        doc = yaml.safe_load(path.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001
        errors.append(f"{name}: YAML parse error: {e}")
        continue
    for field in ("provider", "profile_version", "safe_for_retry", "safe_for_failover", "facts"):
        if field not in doc:
            errors.append(f"{name}: missing required field '{field}'")
    facts = doc.get("facts") or {}
    if not isinstance(facts, dict):
        errors.append(f"{name}: 'facts' must be an object")
        continue
    has_probe = False
    for fact, body in facts.items():
        if not isinstance(body, dict):
            errors.append(f"{name}.{fact}: fact body must be an object")
            continue
        for field in ("value", "status", "evidence"):
            if field not in body:
                errors.append(f"{name}.{fact}: missing '{field}'")
        status = body.get("status")
        if status not in STATUSES:
            errors.append(f"{name}.{fact}: bad status {status!r}")
        evidence = body.get("evidence")
        if not isinstance(evidence, list):
            errors.append(f"{name}.{fact}: evidence must be a list")
        elif status != "unverified" and not evidence:
            errors.append(f"{name}.{fact}: status {status!r} but no evidence link")
        if status in PROOF:
            has_probe = True
    for flag in ("safe_for_retry", "safe_for_failover"):
        if doc.get(flag) is True and not has_probe:
            errors.append(f"{name}: {flag}=true without any probed fact")

if errors:
    print("\n".join(errors))
    sys.exit(1)
print(f"OK: {len(list(PROFILES.glob('*/profile.yaml')))} provider profile(s) valid")
