# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17). Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian. Version: `versionName` in `app/build.gradle.kts`.

## Keeping this file
- It may grow, but not bloat. One rule lives in one place: change or replace an existing rule rather than add a near-copy.
- No history, dates or stories here; they go in commit messages and `release-notes/`. Plain, short lines.
- Touch it at the end of a task only if a rule or step changed, and delete whatever that change makes obsolete.

## Working with Serj
- Serj does not code (he/him). Plain, concise, step-by-step. Say before anything slow what runs and how long.
- Before building anything, offer how to build it as options on a card (best first, "Other" included; for looks, draw previews) and wait for his pick. Other ideas go separately, in one line.
- He wants a simple workflow, automation and interactive controls wherever possible.
- Quote his feedback in his own words, never in words he did not use.
- Report in four lines: `<version> is out: <link>` (a small fix: `On main, out with the next version`; or what failed), `Changed:`, `Checked:`, `Try on the phone:` (after ⋮ > Check for updates, once released).

## Code (Serj, standing)
"I prefer code to be tight and precise. Don't add spaghetti code." Focused, solid, stable:
- The smallest surgical change. Reuse what exists. One home per piece of logic. Delete what a change makes dead.
- Edit the file that owns the behaviour; find it with `rg -n` in `app/src`, read around the hit. History (`release-notes/`, `git log -S`) only for a why or a regression.
- Tuning numbers: named constants at the top of their file, one-line comment (`SCREAMING_CASE` const, `PascalCase` sizes/colours). Shared values never retyped: colours from `MaterialTheme.colorScheme` and `ui/Theme.kt` (`RecordRed`, `BookmarkYellow`), text styles from `ui/Type.kt` (no `fontSize` at a call site), easing from `ui/Motion.kt`.
- Every word on screen is a string in `values/` and `values-uk/`; Serj writes the Ukrainian, English follows it.
- Decorative motion is off under `reduceMotion()`. Every dialog goes through `AppDialog` (back swipe); hidden overlays leave composition (an invisible clickable one swallows touches).
- Screen pictures draw composables with no phone: anything that asks the phone (package info) sits behind `LocalInspectionMode`.
- Fragile timing and gesture rules live in small pure classes with unit tests (`PlayRules`, `SeekGlide`, `TrimView`, `waveShape`, `notePose`, ...). Unit tests are pure logic only, no Android or Compose.

## Map (only where a file's name doesn't say it)
- Saving: `Takes` (raw take, `finishRecording`, journal), `TakeCopy` (raw take copied into its file, whole or ahead), `Recovery` (pure crash rules, `settle`, `TakeEnd`), `Trims`, `Recordings` (MediaStore; bookmark = `IS_FAVORITE`).
- Sound: `AudioInput` (mic, Music mode, WAV switch), `TakeWays` (fallback order), `WavTake`, `Mixdown` (decode, mix, write, `raise`), `Mix` (levels, `MixNote`), `Bleed` (speaker copy), `BackingTrack`, `SoundStart` + `StartRules` (countdown's start on a voice or music).
- Playback: `Player` + `PlayRules`; `PlaySession` (headphones). App: `RecorderApp` (startup, long jobs), `MainViewModel` (screen state).
- Google Play: build type `play` (`src/play`: manifest without updater/battery prompt, own words), `Updater.ENABLED`; `store/` (listing, graphics) remade by `tools/store.py` after its pictures change; `PRIVACY.md`.
- `ui/`: `Controls` (record button), `Library` (list, dialogs), `RecordingCard` + `PlaybackRow`, `Arrival` (new card's drop), `TitleSpace` (list top), `Trim*`, `Menu`, `Motion` (easing, `reduceMotion`).

## Check and ship
- CI is the only build. Every push runs `check.yml`: function length (<68 lines), unit tests, lint, debug build, ktlint (`android_studio`: sorted imports, 120 columns, blank line around a local `fun`), screen pictures. Check these by eye first.
- Phone test (`tools/smoke.sh`, ~5 min) runs only when a push touches recording, the service, manifest, build or CI (paths in the `recording` job).
- Push straight to `main`, no PRs or force-push; `git log HEAD..origin/main` first.
- Small fix: no version, lines appended to `release-notes/next.md`. Release (big change, a batch, or Serj asks): `versionCode` +1, `versionName` +0.01, `git mv release-notes/next.md release-notes/<version>.md`, subject `<version>: <what changed>`. Docs or CI only: no notes.
- Then `python3 tools/ci.py main` once (9-min timeout): verdict, errors, release link. Failed: fix in the next commit, same version. `--take` saves pictures, applies the ktlint fix.
- Stalls: queued 5+ min, tell Serj and dispatch `check.yml` on `main` by hand; a 429, re-run failed jobs once. Never poll; `grep -m20` the job log.
- Pictures: refactors leave them unchanged; a meant change names them in the commit (`[new pictures: Setup]`), then `--take`, look, commit.

## Rules that bite (each one broke before)
- **Never lose a recording.** Raw take first (`Takes`), file built from it after Stop or next start (`Recovery.settle`); journal entry before every risky step; raw take deleted last. Trim: spare + `TrimNote` first, recording locked (`usable()`). `IS_PENDING` only on new files.
- **Flags by name.** Yes/no values side by side (`Recording`'s bookmarked/wav/overdub, `MixNote`'s loop/wav) always passed by name: swapped, they compile (3.07).
- **Threads.** Record start/stop on main; every other wait off it, masked by motion.
- **Hidden app:** nothing loops; outside the app nothing animates.
- **Seek thumb** on its own clock (`SeekGlide`), never the raw position.
- **Audio.** Music mode and overdub voice on the clean path (`WavTake`); a refused part drops silently, never stops a take. Overdub mix sound is Serj's approved baseline: refactors must not change a sample.
- **List:** new cards bounce until saved; slide to top by pixels, never a fade or jump.
- Waveform reader never seeks (`advance()`). UI sounds quiet, never while recording. Online only for the tapped update check. Release key: `SIGNING.md`.
- Serj tests on the phone; say what is untried.
