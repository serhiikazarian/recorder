#!/usr/bin/env python3
"""Checks Kotlin files for what CI's ktlintCheck and tools/long-functions.py fail on, in seconds instead of minutes.

    python3 tools/style.py [files]    the given files, or every .kt/.kts changed since origin/main
    python3 tools/style.py --hook     as a Claude Code PostToolUse hook: the edited file, from stdin

ktlint --format fixes what it can in place (same version as CI, fetched once from Google's copy of Maven Central and
hash-checked), including code lines over 120 characters (comments may run longer, as on CI); what it can't fix and
functions too long are listed, and it exits 1 (2 as a hook, so Claude sees them).
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION = "1.5.0"  # ktlint { version } in app/build.gradle.kts; change both together, with SHA256
SHA256 = "a27854622198800f50971a049dcdba38f2105d47e7e7258786c7d28045c5735d"
JAR = Path.home() / f".cache/ktlint/ktlint-cli-{VERSION}-all.jar"
URL = ("https://maven-central.storage-download.googleapis.com/maven2/com/pinterest/ktlint/ktlint-cli/"
       f"{VERSION}/ktlint-cli-{VERSION}-all.jar")
FINDING = re.compile(r"^\S+\.kts?:\d+:\d+: ")


def run(*args):
    return subprocess.run(args, cwd=ROOT, capture_output=True, text=True)


def jar():
    """The ktlint jar, fetched on first use; None where it can't be had (no network or no Java)."""
    def sound():
        return JAR.is_file() and run("sha256sum", str(JAR)).stdout.startswith(SHA256)

    if not sound():
        JAR.parent.mkdir(parents=True, exist_ok=True)
        run("curl", "-fsS", "--retry", "3", "-m", "120", "-o", str(JAR), URL)
    if sound() and run("java", "-version").returncode == 0:
        return JAR
    JAR.unlink(missing_ok=True)
    return None


def changed():
    names = run("git", "diff", "--name-only", "origin/main", "--").stdout.split()
    names += run("git", "ls-files", "--others", "--exclude-standard").stdout.split()
    return [ROOT / n for n in dict.fromkeys(names) if n.endswith((".kt", ".kts")) and (ROOT / n).is_file()]


def ktlint(paths):
    found = jar()
    if not found:
        return ["(ktlint not run: no Java or no network; CI checks it)"], True
    out = run("java", "-jar", str(found), "--format", "--relative", *map(str, paths))
    return [line for line in (out.stdout + out.stderr).splitlines() if FINDING.match(line)], False


def long_functions():
    out = run(sys.executable, "tools/long-functions.py")
    return out.stdout.strip().splitlines() if out.returncode else []


def check(paths):
    """Problems left after ktlint's fixes, the files it changed, and whether ktlint was skipped."""
    before = {p: p.read_bytes() for p in paths}
    problems, skipped = ktlint(paths)
    problems = ([] if skipped else problems) + long_functions()
    return problems, [p.relative_to(ROOT) for p in paths if p.read_bytes() != before[p]], skipped


def hook():
    raw = json.load(sys.stdin).get("tool_input", {}).get("file_path", "")
    path = Path(raw).resolve() if raw else None
    if not path or path.suffix not in (".kt", ".kts") or not path.is_file() or ROOT not in path.parents:
        return 0
    problems, fixed, _ = check([path])
    if problems:
        print("Style problems CI would fail on; fix them now:\n" + "\n".join(problems), file=sys.stderr)
        return 2
    if fixed:
        print(json.dumps({"hookSpecificOutput": {
            "hookEventName": "PostToolUse",
            "additionalContext": f"ktlint reformatted {fixed[0]}; read it again before the next edit.",
        }}))
    return 0


def main():
    if sys.argv[1:] == ["--hook"]:
        return hook()
    paths = [Path(a).resolve() for a in sys.argv[1:]] or changed()
    if not paths:
        print("No Kotlin files changed.")
        return 0
    problems, fixed, skipped = check(paths)
    for name in fixed:
        print(f"ktlint fixed {name}")
    if skipped:
        print("ktlint not run here (no Java or no network); CI checks it.")
    print("\n".join(problems) if problems else f"Style clean: {len(paths)} file(s).")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
