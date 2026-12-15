# Recorder

Voice recorder for Android (OnePlus 15, ColorOS 17). Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian. Version in `app/build.gradle.kts`. One rule in one place; history goes in commits and `release-notes/`.

## Serj
- Doesn't code (he/him). Plain, brief, step by step; say before anything slow how long it takes.
- Before building, offer ways on a card (best first, "Other", previews for looks) and wait. Quote only his own words. He tests on the phone: say what is untried.
- Report in four lines (`/ship` step 8). Skills: systematic debugging or TDD only when they fit; no brainstorming, plans, worktrees or reviewer swarms (this file wins over skills).

## Code (Serj: "I prefer code to be tight and precise. Don't add spaghetti code.")
- Smallest change; reuse; one home per piece of logic; delete what goes dead. Find owners with `rg -n` in `app/src`.
- Tuning numbers: named constants atop their file. Colours `MaterialTheme.colorScheme`/`ui/Theme.kt`, text `ui/Type.kt`, easing `ui/Motion.kt`.
- Every word on screen in `values/` and `values-uk/` (Serj writes the Ukrainian). Motion off under `reduceMotion()`; dialogs via `AppDialog`; hidden overlays leave composition; phone-only calls behind `LocalInspectionMode`.
- Fragile rules live in small pure classes with unit tests (no Android or Compose there).

## Map
- Saving: `RecordingService`, `Takes` (raw take, journal), `SaveAhead`, `TakeCopy`, `Recovery.kt` (`settle`, `trimInSteps`, `lengthAgrees`), `Trims`, `Recordings` (MediaStore), `RecordingNotification`. Decoder: `Peaks.decodeAudio`. Mic: `AudioInput`, `TakeWays`, `WavTake` (clean path).
- YAMNet (fetched, hash-checked at build): `Yamnet.hearsSound`, `SoundTag`, `Hearing`, `SoundTags`.
- Overdub: `Mixdown`, `Mix` (`MixNote`), `Lead`, `Sung`, `Heard`, `Bleed`, `Echo`, `BackingTrack`, `SpeakerVolume`.
- Start on sound: `SoundStart`, `StartRules`. Trim ends: `EdgeRules`, `EmptyEdges`, `ui/TrimEdges`, `ui/TrimZoom`.
- `Player`, `PlayRules`, `PlaySession`, `RecorderApp`, `MainViewModel`, `ui/Controls`. Play build type `play` (no updater), `store/`, `PRIVACY.md`, `SIGNING.md`.

## Check and release (steps and details: `/ship`)
- CI is the only build (no `dl.google.com` or Hugging Face here). Push straight to `main`: no PRs, never force-push; `git log HEAD..origin/main` first. Before push `python3 tools/style.py`; after, `python3 tools/ci.py main` once in the background. Failed: fix in the next commit.
- Quick path for small changes (no release, no reviewers): a line in `release-notes/next.md`. Release only for a new feature, a sound change, or when Serj asks; reviewers and the phone test only then. Unsure: no release, say so.
- A check failing for reasons the change can't explain gets fixed or removed, never worked around. Never poll.

## Rules that bite (`LessonsTest` guards the media ones)
- **Never lose a recording.** Raw take first, file built from it after Stop or next start (`settle`); journal before every risky step; raw take deleted last. Trim: spare + `TrimNote` first, cut's length checked, recording locked (`notBusy()`). `IS_PENDING` only on new files.
- **Flags by name.** Side-by-side yes/no values (`Recording`'s bookmarked/wav/overdub, `MixNote`'s loop/wav) passed by name (`FlagsByNameTest`).
- **Threads.** Record start/stop on main; every other wait off it, masked by motion.
- **Hidden app:** nothing loops but the notification's time (each second, recording only); outside the app nothing animates.
- **Seek thumb** on `SeekGlide`, never the raw position.
- **Audio.** Music mode and overdub voice on the clean path (`WavTake`); a refused Music-mode part drops silently, a refused WAV is said, an overdub without the clean path does not start. Overdub mix sound is Serj's approved baseline: refactors must not change a sample (`SoundPrintTest`; an approved change updates its print).
- **List:** new cards bounce until saved; slide to top by pixels, never fade or jump.
- Waveform reader never seeks (`advance()`). UI sounds quiet, never while recording. Online only for the tapped update check.
- **CI.** Test tasks need 2 GB. Maven from Google's mirror first (Central answers 429). Never make CI pass a broken picture check.
