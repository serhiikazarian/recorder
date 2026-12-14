---
name: ship
description: Put finished Recorder work on main, released or not, and report it to Serj. Use when a change is done and ready to push, or when Serj asks to ship or release.
---

# Ship a change

The rules are in CLAUDE.md ("Check and release"); this is their order. Do each step, skip none.

1. **Look over the diff by eye** for what CI checks: functions under 68 lines, imports sorted, 120 columns, a blank
   line around a local `fun`, every new word in both `values/` and `values-uk/`. Then `python3 tools/style.py`:
   it fixes Kotlin style in place and lists what is left.
2. **Release or not.** New feature, any sound change, or Serj asks: release. Anything small (visual tweak, wording,
   small fix, cleanup, test) is the quick path, about 10 minutes: a line in `release-notes/next.md`, no release. Docs or CI only: no line, no release. Unsure: no release, and say so.
   A feature Serj asked to release after each change (see project memory) is released.
3. **Reviews, at a release only** (Serj: tokens and checks kept for the release), once, on everything since the last
   one: `git fetch -q --tags origin; git diff $(git describe --tags --abbrev=0)..HEAD`. The `recording-safety-reviewer`
   agent when it touches recording, saving, trim or the overdub mix; the `screen-rules-reviewer` agent when it touches
   `ui/`, `res/`, the widget or the notification. Fix what they find first. No release: no reviewer.
4. **Catch up with main**: `git fetch origin main && git log --oneline HEAD..origin/main`. Anything there: rebase onto
   it and look at what it changed near your work.
5. **Commit.** Pictures meant to change: name them in the message, `[new pictures: Setup, Menu]`.
   - No release: `git commit` with the session's trailers.
   - Release: lines in `next.md` in Serj's plain style (what he hears or sees, not code), `git add` everything, then
     `python3 tools/release.py "<what changed>" -m "<trailers>"`. It bumps the version and renames the notes.
6. **Push** to main: `git push origin HEAD:main`, retrying network errors up to 4 times.
7. **Wait for CI once**: `python3 tools/ci.py main` in the background (~4 min; ~10 for a release, with lint and the
   phone test), never a polling loop.
   - Queued over 5 minutes: tell Serj, dispatch `check.yml` by hand.
   - Pictures changed on purpose, or a style failure: `python3 tools/ci.py main --take`, look at each new picture,
     commit them.
   - A failure the change can't explain (picture run with nothing named, Maven 429, emulator freeze): re-run failed
     jobs once. Back again: fix or remove that check in its own commit, and tell Serj.
   - A real failure: fix it in the next commit, push, back to 7.
8. **Report** in four lines:
   - `<version> is out: <release link>`, or `On main, out with the next release`, or what failed
   - `Changed:` what Serj will notice, in his words where he gave them
   - `Checked:` what CI and you verified
   - `Try on the phone:` what to try (after ⋮ > Check for updates, once released), and what is untried
9. **Memory**: if Serj picked or decided something new, save it in the project memory note for that subject.
