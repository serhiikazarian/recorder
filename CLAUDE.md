# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17): record button, home-screen widget, a list with Loop, Trim,
Overdub, Copy. Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian.
Online only for the tapped update check. Version: `versionName` in `app/build.gradle.kts`. History: `release-notes/`,
`git log`; search them (`rg`, `git log -S`) only for a why/when question or a likely regression.

## Working with Serj
- He does not code: plain, short, he/him. Report progress; at the end say what changed, what was checked and what to
  try on the phone. Before anything slow, say what runs and how long (Check ~5 min, a release ~3 more).
- Do just what he asked; offer other ideas separately. Quote his feedback faithfully, never in words he did not use.
- A look, sound, behaviour or workflow request open to more than one reading: ask once, with options, first.
- He wants a simple workflow, interactive buttons and automation wherever possible.

## Code
- Find with `rg -n "name" app/src`, read around the hit; skip reference pictures, `res/raw` and build output. Edit the
  file that owns the behaviour: `Recorder` (state), `RecordingService` (service, notification), `BackingTrack`
  (overdub), `Player`, `Recordings` (MediaStore: save, rename, copy, delete, trim), `Peaks`/`Waveforms`, `Updater`,
  `Sounds`, `RecorderWidget`; `ui/`: `RecorderScreen`, `Library`, `RecordingCard`, `TrimDialog`, `Dialogs`,
  `Countdown`, `BackPreview`. Release key: `SIGNING.md`.
- Tuning numbers are named constants at the top of their file, with a one-line comment. Never retype shared values:
  colours from `MaterialTheme.colorScheme` or `RecordRed`, easing from `ui/Motion.kt`. Decorative motion is off under
  `reduceMotion()`. Every word on screen is a string in both `values/` and `values-uk/`.
- No function of 68+ lines (`python3 tools/long-functions.py [N]`): split by meaning. ktlint `android_studio`, 120
  columns; a local `fun` needs a blank line before and after. A refactor leaves the screen pictures unchanged.
- Tests stay lean: the original suite plus `LessonsTest`. Add one only when Serj asks.

## Check and ship
- No Android SDK here: CI is the only build. Every push runs `check.yml` (function length, unit tests, lint, debug
  build, ktlint, screen pictures). Wait for it in the background; never poll in a loop.
- A changed screen fails the pictures check: after Serj's yes, refresh them (`./gradlew updateDebugScreenshotTest`).
  CI artifacts can't be downloaded here: print files as base64 in a temporary step, read them with
  `gh api .../actions/jobs/{id}/logs`, then remove the step.
- No pull requests: commit to `main`. Each change Serj should get is a new version: `versionCode` +1, `versionName`
  +0.01 unless he names one, `release-notes/<version>.md` shaped like the last; subject `<version>: <what changed>`.
- When Check passes on `main` for a version not yet released, `release.yml` publishes `v<version>` with its APK. Give
  Serj the link; he installs from ⋮ > Check for updates. A failed Check publishes nothing; a released version never
  publishes again, so a follow-up fix gets the next one.
- Large or risky change: let Check pass on the work branch first. Never force-push `main`; undo with `git revert` and
  a new version. Update this file once, at the end of a task, if a rule, file or step changed.

## Rules that bite
- Only `insertPending` sets `IS_PENDING`, on a new file. Setting it on a saved recording lost every trim in 1.40;
  `LessonsTest` guards it.
- Step through audio with `MediaExtractor.advance()`, never seek (1.38: the waveform never finished).
- Trim writes a spare file and a `TrimNote` first, so a crash mid-trim is finished on the next start.
- Hidden overlays leave composition (`AnimatedVisibility`): an invisible clickable one swallows touches (1.31).
- `BackPreview.Follow()` must be composed inside the dialog window, so every dialog goes through `AppDialog`.
- UI sounds: about -24 dBFS, normal ringer mode only, never while recording.
- Updates only on tap, never automatic.
- Notification: static icon, no timer or animation (ColorOS ignores them); paused shows the time.
- The widget records via `PendingIntent.getForegroundService` (no launcher animation). It has no screen picture: the
  renderer can't draw its taps.
