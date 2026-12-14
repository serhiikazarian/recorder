#!/usr/bin/env python3
"""After Claude edits a Kotlin file: ktlint --format on it, its lines kept to 120 characters, no function too long.

Catches here, in seconds, what CI's ktlintCheck and tools/long-functions.py would fail on minutes later. ktlint 1.5.0
doesn't report line length here, so it is counted below. Without the jar (local sessions) only those two run.
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JARS = Path.home() / ".cache/ktlint"
MAX_COLUMNS = 120
FINDING = re.compile(r"^\S+\.kts?:\d+:\d+: ")


def ktlint(path):
    jars = sorted(JARS.glob("ktlint-cli-*-all.jar"))
    if not jars:
        return []
    run = subprocess.run(["java", "-jar", str(jars[-1]), "--format", "--relative", str(path)],
                         cwd=ROOT, capture_output=True, text=True, timeout=60)
    return [line for line in (run.stdout + run.stderr).splitlines() if FINDING.match(line)]


def too_wide(path):
    lines = path.read_text(encoding="utf-8").splitlines()
    rel = path.relative_to(ROOT)
    return [f"{rel}:{n}: {len(line)} characters, over {MAX_COLUMNS}"
            for n, line in enumerate(lines, 1) if len(line) > MAX_COLUMNS]


def long_functions():
    run = subprocess.run([sys.executable, "tools/long-functions.py"], cwd=ROOT, capture_output=True, text=True)
    return run.stdout.strip().splitlines() if run.returncode else []


def main():
    raw = json.load(sys.stdin).get("tool_input", {}).get("file_path", "")
    path = Path(raw).resolve() if raw else None
    if not path or path.suffix not in (".kt", ".kts") or not path.is_file() or ROOT not in path.parents:
        return 0
    before = path.read_bytes()
    problems = ktlint(path) + too_wide(path) + long_functions()
    if problems:
        print("Style problems CI would fail on; fix them now:\n" + "\n".join(problems), file=sys.stderr)
        return 2
    if path.read_bytes() != before:
        print(json.dumps({"hookSpecificOutput": {
            "hookEventName": "PostToolUse",
            "additionalContext": f"ktlint reformatted {path.relative_to(ROOT)}; read it again before the next edit.",
        }}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
