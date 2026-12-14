#!/usr/bin/env python3
"""Before a git push: no force-push ever, and no push to main while origin/main has commits this checkout lacks.

CLAUDE.md's "git log HEAD..origin/main first", made a hard stop: other threads push to main too.
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PUSH = re.compile(r"\bgit\s+(?:-C\s+\S+\s+)?push\b[^;&|]*")
FORCE = re.compile(r"\s(--force\S*|-\w*f\w*)(\s|$)|\s\+\S+")


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, timeout=60).stdout.strip()


def main():
    command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
    pushes = PUSH.findall(command)
    if not pushes:
        return 0
    if any(FORCE.search(push) for push in pushes):
        print("No force-push in this repo (CLAUDE.md). Merge or add a commit instead.", file=sys.stderr)
        return 2
    if git("branch", "--show-current") != "main" and not any(re.search(r"\bmain\b", p) for p in pushes):
        return 0
    git("fetch", "-q", "origin", "main")
    behind = git("rev-list", "--count", "HEAD..origin/main")
    if behind not in ("", "0"):
        print(f"origin/main has {behind} commit(s) this checkout lacks (git log HEAD..origin/main). "
              "Run git pull --rebase origin main, check the result, then push.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
