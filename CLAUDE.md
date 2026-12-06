# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17). Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian. Version: `versionName` in `app/build.gradle.kts`.

## Working with Serj
- Serj does not code (he/him). Plain, short, step-by-step. Say before anything slow what runs and how long.
- Do what he asked. If it reads more than one way (look, sound, behaviour), ask once with options, best first; for looks, draw previews. Other ideas go separately, in one line.
- He wants a simple workflow, automation and interactive controls wherever possible.
- Quote his feedback in his own words, never in words he did not use.
- Report in four lines: `<version> is out: <link>` (or what failed), `Changed:`, `Checked:`, `Try on the phone:` (after ⋮ > Check for updates).

## Code (Serj, standing)
"I prefer code to be tight and precise. Don't add spaghetti code." Tight, focused, stable:
- The smallest surgical change. Reuse what exists. One home per piece of logic. Delete what a change makes dead.
- Edit the file that owns the behaviour; find it with `rg -n` in `app/src`, read around the hit. History (`release-notes/`, `git log -S`) only for a why or a regression.
- Tuning numbers: named constants at the top of their file, one-line comment (`SCREAMING_CASE` const, `PascalCase` sizes/colours). Shared values never retyped: colours from `MaterialTheme.colorScheme` and `ui/Theme.kt` (`RecordRed`, `BookmarkYellow`), text styles from `ui/Type.kt` (no `fontSize` at a call site), easing from `ui/Motion.kt`.
- Every word on screen is a string in `values/` and `values-uk/`; Serj writes the Ukrainian, English follows it.
- Decorative motion is off under `reduceMotion()`. Every dialog goes through `AppDialog` (back swipe); hidden overlays leave composition (an invisible clickable one swallows touches).
- Screen pictures draw composables with no phone: anything that asks the phone (package info) sits behind `LocalInspectionMode`.
- Fragile timing and gesture rules live in small pure classes with unit tests (`PlayRules`, `SeekGlide`, `TrimView`, `waveShape`, `notePose`, ...). Unit tests are pure logic only, no Android or Compose.

## Check and ship
- No Android SDK or ktlint here: CI is the only build. Every push runs `check.yml`: function length (under 68 lines, `tools/long-functions.py`), unit tests, lint, debug build, ktlint (`android_studio`: imports in lexicographic order, 120 columns, a blank line around a local `fun`), screen pictures. Check those by eye before pushing.
- Push straight to `main`: no pull requests, no force-push. Check `git log HEAD..origin/main` first; several threads ship in parallel.
- Every change Serj should get is a new version: `versionCode` +1, `versionName` +0.01 (unless he names one), `release-notes/<version>.md` shaped like the last, commit subject `<version>: <what changed>`. Docs- or CI-only changes are not versions.
- After pushing, run `python3 tools/ci.py main` once and wait for it. It prints the verdict, error lines and, when it passes, the release link (Check passing on an unreleased version publishes `v<version>` with its APK, ~3 min). A failed Check publishes nothing: fix it in the next commit, same version. `--take` saves pictures and applies a ktlint fix. Never poll or dump logs; if needed, `grep -m20` the job log. A download refused by a server (429) is transient: re-run failed jobs once.
- Pictures: a changed screen fails the check, so a refactor must leave them unchanged. A meant screen change: `[new pictures]` in the commit message, then `ci.py --take`, look at them, commit them.
- To prove an animation: a temporary Robolectric test prints frames for `ci.py --take`; remove it after.
- Update this file at the end of a task only if a rule or step changed. Keep it short.

## Rules that bite (each one broke before)
- **Never lose a recording.** Takes write a raw file first (`Takes`, kill-proof, whole at every moment); the `.m4a`/`.wav` is built from it after Stop or at the next start (`Recovery.settle`). Every file has a journal entry (`commit()`) written before the risky step; delete only what is confirmed gone; the raw take goes last, after its file is published and checked. Trim writes a spare and a `TrimNote` first (`Trims`), locks its recording app-wide (`isTrimming`, check `usable()`). `IS_PENDING` only on a new file, never a saved one (1.40 lost every trim). An empty raw take must never sit beside a recording.
- **Threads.** Recording start/stop on the main thread, on purpose (keeps the safety order simple). Every other wait off it and masked by motion (Serj: "a tad slower but still smooth"). `Player` opens and closes files on one background thread, in order.
- **Nothing loops while hidden** (`MainViewModel.inView`); outside the app nothing animates (ColorOS ignores it).
- **Seek thumb** runs on its own clock (`SeekGlide`) at playback speed, never on the raw position, which the phone reads badly; never jumps back at the end. Position read 20×/s, never per frame. Scrub is a fake sound (`Sounds.scrub`), `MediaPlayer` paused once per drag.
- **Audio paths.** Music mode and overdub voice record on the clean path (`WavTake`, no automatic level); a refused part drops alone (`takeWays`), never stopping a take, and nothing is said about it. Music mode takes are raised evenly on Stop (`Mixdown`, `raise`). The overdub mix's sound (since 2.73; `PART_OVER_BACKING` is his balance by ear) is Serj's approved baseline: simplifying code must not change a sample. Read `Mix`/`Mixdown`/`Bleed` before touching it.
- **Waveform reader** steps with `MediaExtractor.advance()`, never seeks. Live waveform colours by how long loud sound holds, never by peak alone (the phone pins speech at full scale); keep `SMOOTHING` (Serj's pick).
- **The list**: a new card shows at once and bounces until saved (`DropIn`); the list slides to the top in one eased scroll by pixels (`TitleSpace.showTop`), never a fade or a jump (Serj: "no jarring fades"). A mask over a moving row belongs to the still thing it protects.
- **UI sounds** about -24 dBFS, normal ringer mode only, never while recording, one `Sounds` for the app.
- Online only for the update check, only when tapped. Release key: `SIGNING.md`.
- Serj tests on the phone; nothing here can. Say what is untried.
