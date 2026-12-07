#!/usr/bin/env python3
"""A meant screen change may change only the pictures its commit message names: `[new pictures: Menu, Setup]`.

    python3 tools/pictures.py gradle.log "commit message"

Passes when the Gradle run failed only at the picture comparison and every changed picture is named (by its name, or
the start of it: `Microphone` covers MicrophoneNone and MicrophoneWav). Otherwise says what is wrong and fails, so a
picture changed by accident still fails the check.
"""
import re
import sys

FAILED_TASK = re.compile(r"Execution failed for task '(:app:\w+)'")
CHANGED = re.compile(r"ScreenshotsKt > (\w+) > .*FAILED")
NAMED = re.compile(r"\[new pictures:([^\]]*)\]")


def main(log_path, message):
    with open(log_path, encoding="utf-8", errors="replace") as f:
        log = f.read()
    others = set(FAILED_TASK.findall(log)) - {":app:validateDebugScreenshotTest"}
    if others:
        print(f"::error::Failed beside the pictures: {', '.join(sorted(others))}")
        return 1
    changed = sorted(set(CHANGED.findall(log)))
    found = NAMED.search(message)
    named = found.group(1).replace(",", " ").split() if found else []
    unnamed = [c for c in changed if not any(c.startswith(n) for n in named)]
    print(f"Pictures changed: {', '.join(changed) or 'none'}")
    if unnamed:
        print(f"::error::Changed but not named in [new pictures: ...]: {', '.join(unnamed)}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
