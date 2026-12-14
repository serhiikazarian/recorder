# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17). Kotlin + Compose, one module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian. Version: `versionName`/`versionCode` in `app/build.gradle.kts`.

Only what a new session needs: one rule in one place, no history (that goes in commits and `release-notes/`).

## Working with Serj
- Serj does not code (he/him). Plain, concise, step by step; say before anything slow how long it takes.
- Before building, offer ways to do it on a card (best first, "Other" included; previews for looks) and wait for his pick.
- Quote him only in his own words. He tests on the phone: say what is untried.
- Report in four lines: `<version> is out: <link>` (no release: `On main, out with the next release`; or what failed), `Changed:`, `Checked:`, `Try on the phone:` (after ⋮ > Check for updates, once released).

## Code (Serj: "I prefer code to be tight and precise. Don't add spaghetti code.")
- Smallest surgical change; reuse; one home per piece of logic; delete what goes dead. Find the owner with `rg -n` in `app/src`.
- Tuning numbers: named constants atop their file. Colours from `MaterialTheme.colorScheme`/`ui/Theme.kt`, text styles from `ui/Type.kt`, easing from `ui/Motion.kt`.
- Every word on screen in `values/` and `values-uk/` (Serj writes the Ukrainian). Motion off under `reduceMotion()`; dialogs via `AppDialog`; hidden overlays leave composition; phone-only calls behind `LocalInspectionMode`.
- Fragile rules live in small pure classes with unit tests (no Android or Compose in unit tests).

## Map (where a name doesn't say it)
- `RecordingService` runs and saves a take. Saving: `Takes` (raw take, journal), `SaveAhead` (file written while recording), `TakeCopy`, `Recovery.kt` (pure rules: `settle`, `trimInSteps`, `lengthAgrees`), `Trims`, `Recordings` (MediaStore). `RecordingNotification`. `Peaks.decodeAudio` is the shared decoder. Mic: `AudioInput`, `TakeWays`, `WavTake` (clean path).
- YAMNet (Play services' LiteRT; model fetched and hash-checked at build, `fetchYamnet`): `Yamnet` (`hearsSound`, the one voice-or-music check), `SoundTag` + `Hearing` (what a take holds), `SoundTags` (list tags).
- Overdub: `Mixdown`, `Mix` (`MixNote`), `Lead` (the balance table of ratios), `Sung`, `Heard` (K-weighted loudness), `Bleed` + `Echo` (song's speaker copy and room echo out), `BackingTrack`.
- Start on sound: `SoundStart` + `StartRules`. Trim's empty ends: `EdgeRules`, `EmptyEdges`, `ui/TrimEdges`, `ui/TrimZoom`.
- `Player` + `PlayRules`, `PlaySession`; `RecorderApp` (startup, long jobs), `MainViewModel`; `ui/Controls` (record button).
- Google Play: build type `play` (`src/play`, no updater), `store/` via `tools/store.py`, `PRIVACY.md`. Release key: `SIGNING.md`.

## Check and release
- CI is the only build (cloud sessions can't reach `dl.google.com` or Hugging Face). Each push to `main` runs `check.yml`, ~3 min: function length (<68 lines), unit tests (sound print, flags, lessons), debug build, ktlint (sorted imports, 120 columns, blank line around a local `fun`), screen pictures. Check these by eye first.
- Slow checks only at release (Serj): Android lint (`apk` job) and the phone test (`tools/smoke.sh`, ~6 min). Other branches: by hand only.
- Push straight to `main`, no PRs or force-push; `git log HEAD..origin/main` first. Then `python3 tools/ci.py main` once, in the background (~4 min, ~10 for a release); `--take` saves fresh pictures and applies the ktlint fix. Failed: fix in the next commit.
- Releases only for a new feature, a sound change, or when Serj asks. Small changes take the quick path (visual tweak, wording, small fix, cleanup, test: change, style, push, CI once, report; about 10 minutes, no release, no reviewers): a line in `release-notes/next.md`, out with the next release. Docs or CI only: no line. Unsure: no release, say so.
- A release is yours to run, Serj never goes to GitHub: lines in `next.md`, stage, `python3 tools/release.py "<what changed>" -m "<trailers>"` (version +1/+0.01, notes renamed, one commit), push. CI publishes after the checks.
- Pictures: refactors leave them unchanged; a meant change names them in the commit (`[new pictures: Setup]`), then `--take`, look, commit.
- Before each push: `python3 tools/style.py` (~5 s; ktlint fixes what it can, lists the rest and long functions). `/ship` runs this section in order. Reviewers only at release, once, on everything since the last one: `recording-safety-reviewer` if it touches recording, saving, trim or the mix, `screen-rules-reviewer` if the screens. `.claude/settings.json` (style after each edit, push guard, Google's EGM plugin) works only in Remote Control or local sessions: cloud threads skip repo hooks and plugins.
- Stalls: queued 5+ min, tell Serj and dispatch `check.yml` by hand. A failure the change can't explain: re-run failed jobs once; if it comes back, fix or remove the check, never work around it (Serj: no false alarms). Never poll; `grep -m20` the log.

## Rules that bite (each one broke before; `LessonsTest` reads the source to guard the media ones)
- **Never lose a recording.** Raw take first, file built from it after Stop or next start (`settle`); journal before every risky step; raw take deleted last. Trim: spare + `TrimNote` first, cut's length checked, recording locked (`notBusy()`). `IS_PENDING` only on new files.
- **Flags by name.** Yes/no values side by side (`Recording`'s bookmarked/wav/overdub, `MixNote`'s loop/wav) always passed by name: swapped, they compile (`FlagsByNameTest`).
- **Threads.** Record start/stop on main; every other wait off it, masked by motion.
- **Hidden app:** nothing loops; outside the app nothing animates.
- **Seek thumb** on its own clock (`SeekGlide`), never the raw position.
- **Audio.** Music mode and overdub voice on the clean path (`WavTake`); a refused Music-mode part drops silently, a refused WAV is said, an overdub without the clean path does not start. Overdub mix sound is Serj's approved baseline: refactors must not change a sample (`SoundPrintTest`; a change Serj approved updates its print).
- **List:** new cards bounce until saved; slide to top by pixels, never a fade or jump.
- Waveform reader never seeks (`advance()`). UI sounds quiet, never while recording. Online only for the tapped update check.
- **CI.** Test tasks need 2 GB (at 512 MB the picture run broke down). Dependencies from Google's copy of Maven Central first (Maven Central answers CI 429). Never make CI pass a broken picture check.
