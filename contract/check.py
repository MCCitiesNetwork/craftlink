#!/usr/bin/env python3
"""Checks contract/v1: every sample parses as JSON, and the README lists exactly the samples that exist."""
import json
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent / "v1"
readme = root / "README.md"
if not readme.exists():
    sys.exit("contract/v1/README.md is missing")

errors = []
listed = set(re.findall(r"`([a-z0-9.-]+\.json)`", readme.read_text()))
present = {p.name for p in root.glob("*.json")}
errors += [f"README lists {n}, which does not exist" for n in sorted(listed - present)]
errors += [f"{n} is not listed in the README" for n in sorted(present - listed)]
for p in sorted(root.glob("*.json")):
    try:
        json.loads(p.read_text())
    except json.JSONDecodeError as e:
        errors.append(f"{p.name}: {e}")
for e in errors:
    print(e)
sys.exit(1 if errors else 0)
