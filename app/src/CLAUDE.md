# Recorder code (read before changing `app/src`)

Serj: "I prefer code to be tight and precise. Don't add spaghetti code."

## Code
- `rg -n` in `app/src` every place a change touches, every use of a removed or renamed name: CI is the first compile.
- Tuning numbers as named constants atop their file; colours `MaterialTheme.colorScheme`/`ui/Theme.kt`, text `ui/Type.kt`, easing `ui/Motion.kt`.
- Screen words in `values/` and `values-uk/` (Serj writes the Ukrainian). Motion off under `reduceMotion()`; dialogs via `AppDialog`; hidden overlays leave composition; phone-only calls behind `LocalInspectionMode`.
- Fragile rules in small pure classes with unit tests (no Android or Compose).

## Rules that bite (`LessonsTest` guards the media ones)
- **Never lose a recording.** Raw take first, deleted last; file built from it after Stop or next start (`settle`); journal before every risky step. Trim: spare + `TrimNote` first, cut's length checked, recording locked (`notBusy()`). `IS_PENDING` only on new files.
- **Flags by name.** Yes/no values side by side (`Recording`'s bookmarked/wav/overdub, `MixNote`'s loop/wav) passed by name (`FlagsByNameTest`).
- Record start/stop on main; every other wait off it, masked by motion. Hidden app: nothing loops but the recording notification's time (each second); outside the app nothing animates.
- Clean path (`WavTake`) for Music mode and overdub voice: a refused Music-mode part drops silently, a refused WAV is said, no clean path means no overdub. Overdub mix sound is Serj's approved baseline: refactors must not change a sample (`SoundPrintTest`; an approved change updates its print).
- New cards bounce until saved, slide to top by pixels, never fade or jump. Seek thumb on `SeekGlide`. `Peaks` never seeks (`advance()`). UI sounds quiet, never while recording. Online only for the tapped update check.

## Map
Saving `RecordingService`, `Takes` (raw take, journal), `SaveAhead`, `TakeCopy`, `Recovery.kt` (`settle`, `trimInSteps`, `lengthAgrees`), `Trims`, `Recordings` (MediaStore). Mic `AudioInput`, `TakeWays`, `WavTake`. Overdub `Mixdown`, `Mix`, `Lead`, `Sung`, `Heard`, `Bleed`, `Echo`, `BackingTrack`, `SpeakerVolume`. YAMNet (fetched, hash-checked at build) `Yamnet`, `Hearing`, `SoundTags`. Start on sound `SoundStart`, `StartRules`. Trim ends `EdgeRules`, `EmptyEdges`, `ui/TrimEdges`, `ui/TrimZoom`. Play `Player`, `PlayRules`, `PlaySession`. Build type `play` has no updater (`store/`, `PRIVACY.md`, `SIGNING.md`).
