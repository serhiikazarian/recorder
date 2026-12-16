---
name: ship
description: Push finished Recorder work to main, released or not (or release on Serj's ask), and report to Serj.
---

# Ship a change

CLAUDE.md "Push" in order; skip no step. Releases are yours to run: Serj never goes to GitHub.

1. **Look over the diff** for what CI checks (`check.yml`, ~3 min on each push to main): functions under 68 lines,
   sorted imports, 120 columns, blank line around a local `fun`, new words in both `values/` and `values-uk/`. Then
   `python3 tools/style.py` (~5 s): fixes Kotlin style, lists the rest and long functions.
2. **Release or not.** New feature, sound change, or Serj asks (also a feature he asked to release after each
   change, see project memory): release. Small (visual tweak, wording, small fix, cleanup, test): quick path, ~10
   min, a line in `release-notes/next.md`. Docs or CI only: no line. Unsure: no release, say so.
3. **Reviewers, release only**, once, on everything since the last tag:
   `git fetch -q --tags origin; git diff $(git describe --tags --abbrev=0)..HEAD`. `recording-safety-reviewer` if it
   touches recording, saving, trim or the mix; `screen-rules-reviewer` if `ui/`, `res/`, widget or notification.
   Fix findings first.
4. **Catch up**: `git fetch origin main && git log --oneline HEAD..origin/main`; rebase onto anything there and look
   at what it changed near your work.
5. **Commit.** Pictures: a refactor leaves them unchanged; a meant change names them, `[new pictures: Setup, Menu]`.
   - No release: `git commit` with the session's trailers.
   - Release: `next.md` lines in Serj's plain words (what he hears or sees), `git add` all, then
     `python3 tools/release.py "<what changed>" -m "<trailers>"` (bumps version, renames notes, one commit).
6. **Push**: `git push origin HEAD:main` (never force), retry network errors up to 4 times.
7. **CI once**: `python3 tools/ci.py main` in the background (~4 min; ~10 for a release, which adds Android lint and
   the phone test `tools/smoke.sh`; CI publishes after the checks). Never poll; `grep -m20` the log.
   - Queued 5+ min: tell Serj, dispatch `check.yml` by hand.
   - Pictures changed on purpose or a style failure: `python3 tools/ci.py main --take`, look at each picture, commit.
   - Failure the change can't explain (pictures with nothing named, Maven 429, emulator freeze): real until the
     log proves otherwise, never re-run (CLAUDE.md "Push"); fix that check in its own commit.
   - Real failure: fix in the next commit, push, back to 7.
8. **Report** in at most three lines, one short sentence each, nothing else: `Changed:` what Serj will notice, and
   `<version> is out: <link>` or `out with the next release`; `Checked:` what CI and you verified, the screens and
   features it could affect, any check changed or failed; `Try on the phone:` what to try (after ⋮ > Check for
   updates, once released). Leave out a line with nothing to say.
9. **Memory**: save anything Serj newly picked or decided in the project memory note for that subject.

Note: `.claude/settings.json` hooks (style after edits, push guard) run only in local or Remote Control sessions;
cloud threads skip them, so steps 1, 4 and 6 are yours there.
