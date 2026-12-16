#!/usr/bin/env python3
"""Keeps the safety checks from being weakened quietly, and the files every job reads from growing. Seconds; CI's
first step.

    python3 tools/guards.py

Fails when:
- a file read on every job (or every code job, push, review) is over its size cap: a new rule replaces or merges
  text, and detail moves out to /ship, an agent or a linked file;
- a test is switched off (@Ignore, @Disabled) or may skip itself (Assume);
- a pushed commit changes a safety check without saying so in its message, `[checks changed: why]`. Weakening one
  (removing, skipping, a looser limit, a new SoundPrint print, less of the phone test) needs Serj's OK first.
  The pushed commits come from CI in COMMITS (GitHub's push event); without them this part is skipped.
"""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TESTS = "app/src/test/java/io/github/serhiikazarian/recorder/"

# Bytes, with a little headroom over their size when the caps were set (2026-12-16).
CAPS = {
    "CLAUDE.md": 2_200,
    "app/src/CLAUDE.md": 2_700,
    ".claude/skills/ship/SKILL.md": 3_400,
    ".claude/agents/recording-safety-reviewer.md": 1_800,
    ".claude/agents/screen-rules-reviewer.md": 1_800,
}

SAFETY_CHECKS = {
    TESTS + "SoundPrintTest.kt",
    TESTS + "LessonsTest.kt",
    TESTS + "FlagsByNameTest.kt",
    TESTS + "RecoveryTest.kt",
    "tools/smoke.sh",
    "tools/pictures.py",
    "tools/guards.py",
    ".github/workflows/check.yml",
}

SWITCHED_OFF = re.compile(r"@Ignore\b|@Disabled\b|\bAssume\b|\bassume\w*\(")
SAID = "[checks changed:"


def oversized():
    for name, cap in CAPS.items():
        size = len((ROOT / name).read_bytes())
        if size > cap:
            yield f"{name} is {size} bytes, over its cap of {cap}: merge or move detail out, don't raise the cap"


def switched_off():
    for test in sorted((ROOT / "app/src").glob("test*/**/*.kt")):
        for number, line in enumerate(test.read_text(encoding="utf-8").splitlines(), 1):
            if SWITCHED_OFF.search(line):
                yield f"{test.relative_to(ROOT)}:{number} switches a test off or lets it skip itself"


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, check=True, capture_output=True, text=True).stdout


def unsaid(commits):
    if commits and git("rev-parse", "--is-shallow-repository").strip() == "true":
        git("fetch", "-q", f"--deepen={len(commits)}", "origin")  # CI's checkout holds the last commit only
    for commit in commits:
        files = git("diff-tree", "--no-commit-id", "--name-only", "-r", commit["id"]).split()
        touched = SAFETY_CHECKS.intersection(files)
        if touched and SAID not in commit["message"]:
            first = commit["message"].splitlines()[0]
            yield f"{commit['id'][:7]} \"{first}\" changes {', '.join(sorted(touched))} without {SAID} why]"


def main():
    commits = json.loads(os.environ.get("COMMITS") or "[]")
    problems = [*oversized(), *switched_off(), *unsaid(commits)]
    for problem in problems:
        print(f"::error::{problem}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
