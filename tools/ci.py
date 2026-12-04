#!/usr/bin/env python3
"""Waits for the Check run of a pushed commit and prints only what matters, so nobody reads a whole log.

    python3 tools/ci.py [branch] [--take]

The branch defaults to the current one; the commit is its pushed tip (or HEAD). Start it in the background: it waits
silently, then prints the verdict and link, the error lines of a failed run, the files the Check printed into its
log (fresh pictures, from a failed run or a passed [new pictures] commit; ktlint's style fix) and, on main, the
release link. --take saves those files at their paths and applies the style fix.
"""
import base64
import json
import re
import subprocess
import sys
import time
from pathlib import Path

POLL_SECONDS = 20  # between quiet looks at the run
GIVE_UP_MINUTES = 45  # a run stuck longer than this is reported as stuck
MAX_ERRORS = 40  # error lines shown per job
STYLE_FIX = "ktlint-fix.patch"
STAMP = re.compile(r"^\ufeff?\S+Z ")  # each log line starts with a timestamp
ERROR = re.compile(  # failed tests and tasks, compiler, lint and ktlint findings, too-long functions
    r"FAILED$|^e: |Execution failed for task|tests completed|\.(kts?|xml):\d+|##\[error]|function\(s\) of"
)
NOISE = re.compile(r"^(\x1b|##\[group]|w: |at |Caused by|org\.gradle)")  # echoed scripts, warnings, stack traces
CHECKOUT = re.compile(r"(file://)?/home/runner/work/[^/]+/[^/]+/")  # shortened to repo-relative paths
ROOT = Path(__file__).resolve().parent.parent


def sh(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True, cwd=ROOT).stdout.strip()


def api(path):
    return json.loads(sh("gh", "api", path))


def find_run(repo, branch, sha):
    for _ in range(GIVE_UP_MINUTES * 60 // POLL_SECONDS):
        runs = api(f"repos/{repo}/actions/runs?branch={branch}&head_sha={sha}&event=push")["workflow_runs"]
        if runs and runs[0]["status"] == "completed":
            return runs[0]
        time.sleep(POLL_SECONDS)
    sys.exit(f"Check on {branch} ({sha[:7]}) has not finished after {GIVE_UP_MINUTES} min.")


def read_log(log):
    """The log's error lines (with the line that explains each) and its `=== path` base64 files."""
    errors, files, lines = [], {}, [CHECKOUT.sub("", STAMP.sub("", line)) for line in log.splitlines()]
    for i, line in enumerate(lines):
        if line.startswith("=== ") and line != "=== end":
            if i + 1 < len(lines) and lines[i + 1]:  # an empty file (a style fix with no change) is skipped
                files[line[4:]] = lines[i + 1]
        elif ERROR.search(line) and not NOISE.match(line.strip()) and line not in errors:
            errors.append(line)
            following = lines[i + 1] if i + 1 < len(lines) else ""
            if line.endswith("FAILED") and following[:4] == "    " or "failed for" in line and following[:2] == "> ":
                errors.append(following)
    return errors[:MAX_ERRORS], files


def take(files):
    for path, data in files.items():
        (ROOT / path).parent.mkdir(parents=True, exist_ok=True)
        (ROOT / path).write_bytes(base64.b64decode(data))
    if STYLE_FIX in files:
        sh("git", "apply", STYLE_FIX)
        (ROOT / STYLE_FIX).unlink()
    print(f"  Saved: {', '.join(Path(p).name for p in files)}")


def report_job(repo, job, keep):
    log = sh("gh", "api", f"repos/{repo}/actions/jobs/{job['id']}/logs")
    if job["name"] == "publish":
        published = [line.split("Published: ")[1] for line in log.splitlines() if "Published: " in line]
        print(f"  Released: {published[-1]}" if published else "  Released: nothing new")
        return
    errors, files = read_log(log)
    if job["conclusion"] == "failure":
        steps = [s["name"] for s in job["steps"] if s["conclusion"] == "failure"]
        print(f"  {job['name']} failed at: {'; '.join(steps) or job['conclusion']}")
        print("\n".join(f"    {line}" for line in errors))
    if files and keep:
        take(files)
    elif files:
        print(f"  Ready for --take: {', '.join(Path(p).name for p in files)}")


def main():
    args = [a for a in sys.argv[1:] if a != "--take"]
    branch = args[0] if args else sh("git", "rev-parse", "--abbrev-ref", "HEAD")
    pushed = sh("git", "branch", "-r", "--list", f"origin/{branch}")
    sha = sh("git", "rev-parse", pushed or "HEAD")
    repo = re.sub(r"\.git$", "", "/".join(sh("git", "remote", "get-url", "origin").split("/")[-2:]))
    run = find_run(repo, branch, sha)
    jobs = api(f"repos/{repo}/actions/runs/{run['id']}/jobs")["jobs"]
    print(f"Check {run['conclusion']} on {branch} ({sha[:7]}): {run['html_url']}")
    for job in jobs:
        # A passed check can still hand over files: the new pictures of a [new pictures] commit.
        if job["conclusion"] == "failure" or job["name"] in ("check", "publish") and job["conclusion"] == "success":
            report_job(repo, job, "--take" in sys.argv)
    sys.exit(run["conclusion"] != "success")


if __name__ == "__main__":
    main()
