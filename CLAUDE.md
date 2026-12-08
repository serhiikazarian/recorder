# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17). Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian. Version: `versionName` in `app/build.gradle.kts`.

## Working with Serj
- Serj does not code (he/him). Plain, concise, step-by-step. Say before anything slow what runs and how long.
- If what he asked reads more than one way (look, sound, behaviour), ask once with options, best first; for looks, draw previews. Other ideas go separately, in one line.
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
- Sound: `AudioInput` (mic, Music mode, WAV switch), `TakeWays` (fallback order), `WavTake`, `Mixdown` (decode, mix, write, `raise`), `Mix` (levels, `MixNote`), `Bleed` (speaker copy), `BackingTrack`.
- Playback: `Player` + `PlayRules`; `PlaySession` (headphones). App: `RecorderApp` (startup, long jobs), `MainViewModel` (screen state).
- Google Play: build type `play` (`src/play`: manifest without updater/battery prompt, own words), `Updater.ENABLED`; `store/` (listing, graphics) remade by `tools/store.py` after its pictures change; `PRIVACY.md`.
- `ui/`: `Controls` (record button), `Library` (list, dialogs), `RecordingCard` + `PlaybackRow`, `Arrival` (new card's drop), `TitleSpace` (list top), `Trim*`, `Menu`, `Motion` (easing, `reduceMotion`).

## Check and ship
- No Android SDK or ktlint here: CI is the only build. Every push runs `check.yml`: function length (under 68 lines, `tools/long-functions.py`), unit tests, lint, debug build, ktlint (`android_studio`: imports in lexicographic order, 120 columns, a blank line around a local `fun`), screen pictures, and the phone job (`tools/smoke.sh`: the release build records, stops, and recovers a killed take on emulators, Android 12 and 16; ~6 min, so only when a push touches recording, the manifest, the build or CI, listed in the `recording` job. Serj: checks within 2-3 minutes unless essential). Check those by eye before pushing.
- Push straight to `main`: no pull requests, no force-push. Check `git log HEAD..origin/main` first; several threads ship in parallel.
- Versions come in batches (Serj, 7 Dec 2026). A small fix goes to `main` without a version: commit subject `<what changed>`, and its lines added under the same headings in `release-notes/next.md` (create it if missing; append, never rewrite another thread's lines).
- A release only for a big change, a batch of small ones, or when Serj asks: `versionCode` +1, `versionName` +0.01 (unless he names one), `git mv release-notes/next.md release-notes/<version>.md` shaped like the last, commit subject `<version>: <what changed>`. Docs- or CI-only changes are not versions and go in no notes.
- After every push, run `python3 tools/ci.py main` once and wait for it. It prints the verdict, error lines and, when it passes, the release link (Check passing on an unreleased version publishes `v<version>` with its APK, ~3 min). A failed Check publishes nothing: fix it in the next commit, same version. `--take` saves pictures and applies a ktlint fix. Never poll or dump logs; if needed, `grep -m20` the job log. A download refused by a server (429) is transient: re-run failed jobs once.
- Never leave Serj waiting (Serj, 7 Dec 2026: "30+ min is unacceptable"). A run still queued after 5 min: tell him, then start it by hand (`gh api -X POST repos/serhiikazarian/recorder/actions/workflows/check.yml/dispatches -f ref=main`). Run `ci.py` with a 9-minute timeout; past it, check the run and say what it waits on.
- Pictures: a changed screen fails the check, so a refactor must leave them unchanged. A meant screen change names its pictures in the commit message, `[new pictures: MicrophoneNone, Setup]` (a name or its start); any other picture that changed still fails (`tools/pictures.py`). Then `ci.py --take`, look at them, commit them.
- To prove an animation: a temporary Robolectric test prints frames for `ci.py --take`; remove it after.
- Update this file at the end of a task only if a rule or step changed. Keep it short.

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
