#!/usr/bin/env python3
"""Makes the staged change a release: one step instead of three edits.

    python3 tools/release.py "<what changed>" [git commit options, e.g. -m "<trailers>"]

Adds 1 to versionCode and 0.01 to versionName in app/build.gradle.kts, turns release-notes/next.md into
release-notes/<version>.md and commits everything staged as "<version>: <what changed>". Pushed to main, CI
publishes it once the checks pass. Small changes never come here: they only add a line to next.md.
"""
import re
import subprocess
import sys
from decimal import Decimal
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUILD = ROOT / "app/build.gradle.kts"
NOTES = ROOT / "release-notes"
STEP = Decimal("0.01")  # each release's versionName step
CODE = re.compile(r"(versionCode = )(\d+)")
NAME = re.compile(r'(versionName = ")([\d.]+)(")')


def git(*args):
    subprocess.run(["git", *args], check=True, cwd=ROOT)


def main():
    if len(sys.argv) < 2 or not sys.argv[1].strip():
        sys.exit(__doc__)
    if not (NOTES / "next.md").is_file():
        sys.exit("No release-notes/next.md: write what changed there first.")
    text = BUILD.read_text()
    old = NAME.search(text).group(2)
    new = str(Decimal(old) + STEP).replace(".00", ".0")  # 4.99 is followed by 5.0, as 3.11 was by 4.0
    text = CODE.sub(lambda m: f"{m[1]}{int(m[2]) + 1}", text, count=1)
    BUILD.write_text(NAME.sub(lambda m: f"{m[1]}{new}{m[3]}", text, count=1))
    git("mv", "release-notes/next.md", f"release-notes/{new}.md")
    git("add", "app/build.gradle.kts")
    git("commit", "-m", f"{new}: {sys.argv[1].strip()}", *sys.argv[2:])
    print(f"{old} -> {new}. Push to main to publish it.")


if __name__ == "__main__":
    main()
