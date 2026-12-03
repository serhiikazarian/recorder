# Recorder

A plain voice recorder for Android (Serj's OnePlus 15, ColorOS 17): one big button, a home-screen widget, a list of
recordings with Loop, Trim, Overdub and Copy. Kotlin and Jetpack Compose, one module (`app`), package
`io.github.serhiikazarian.recorder`. English and Ukrainian. It goes online only when the user taps Check for updates.
Current version: `versionName` in `app/build.gradle.kts`. What each version changed: `release-notes/<version>.md` and
`git log`; open them only when asked why or when, or for a likely regression, and search them (`rg`, `git log -S`).

## Working with Serj
- Serj does not code: plain language, short, he/him. Say what changed, what was checked, and what to try on the phone.
  Report progress as you go.
- Change only what he asked. Fix exactly the thing he named (too loud → volume, not pitch too). Offer any other idea
  separately. Quote his feedback faithfully, never in words he did not use.
- A look, sound, behaviour or workflow request that can be read more than one way: ask once, with options, first.
- Before anything slow, one line on what runs and how long (Check about 5 minutes, a release about 3 more).
- No pull requests: commit straight to `main`. A push to `main` with a new version publishes it (see Ship).
- His standing wish: a simple workflow, interactive buttons and automation wherever possible.

## Where things are
- `Recorder.kt` (recording state, start/stop), `RecordingService.kt` (the foreground service, notification),
  `BackingTrack.kt` (the overdub's backing), `Player.kt` (listening), `Recordings.kt` (MediaStore: save, rename,
  copy, delete, trim), `Peaks.kt` and `Waveforms.kt` (reading and caching waveforms), `Updater.kt`, `Sounds.kt`,
  `RecorderWidget.kt`, `MainActivity.kt`, `MainViewModel.kt`.
- `ui/`: `RecorderScreen.kt` (timer, waveform, controls), `Library.kt` (the list, selection, dialogs),
  `RecordingCard.kt`, `TrimDialog.kt`, `Dialogs.kt` (`AppDialog` wraps every dialog), `Countdown.kt`, `BackPreview.kt`.
- `app/src/test`: unit tests. `app/src/screenshotTest`: the screens, pictured in
  `app/src/screenshotTestDebug/reference`.
- `tools/long-functions.py`: the function length check. `SIGNING.md`: the release key.

## Code
- Find with `rg -n "name" app/src` and read around the hit; never open the reference pictures, `res/raw` sounds or
  build output. Targeted edits in the file that owns the behaviour.
- Name numbers: tuning values are named constants at the top of their file, each with a one-line comment.
- Never retype shared values: colours come from `MaterialTheme.colorScheme` or `RecordRed` (`ui/Theme.kt`), easing
  from `ui/Motion.kt` (`EaseOutSoft`). Decorative motion (a swell, a ripple, a glide) is off under `reduceMotion()`.
- Every word on screen is a string resource, in both `values/` and `values-uk/`.
- A refactor changes no behaviour: the screen pictures must stay the same.

## Checks (CI only)
- Cloud threads have no Android SDK, so nothing builds here: GitHub Actions is the only build. Every push runs
  `.github/workflows/check.yml`: function length, unit tests, Android lint, a debug build, ktlint, screen pictures.
- Code style: ktlint `android_studio`, 120 columns (`.editorconfig`). A style failure leaves `ktlint-fix.patch` in the
  run's artifacts. A local `fun` inside a function needs a blank line before and after it.
- No function of 68 lines or more (`python3 tools/long-functions.py`; `... 20` lists the 20 longest). Split by meaning:
  a layout, a drawing step, a gesture, a dialog.
- A changed screen fails the pictures check. After Serj's yes to the new look, refresh the references with
  `./gradlew updateDebugScreenshotTest`.
- This container cannot download CI artifacts (blob storage is blocked). To get files out of a run, add a temporary
  step that prints them as base64 into the log, read it with `gh api .../actions/jobs/{id}/logs`, then remove the step.
- Unit tests stay lean: the original suite plus `LessonsTest`. Keep them passing; add a test only when Serj asks.
- Wait for a run in the background; never poll it in a loop.

## Ship
- Every change Serj should get is a new version: bump `versionCode` (+1) and `versionName` (+0.01 unless he names
  one) in `app/build.gradle.kts`, and add `release-notes/<version>.md` in the same form as the last one (What's new,
  Installing). Commit subject: `<version>: <what changed>`.
- Push to `main`. Check runs once; when it passes and the version has no release yet, it publishes `v<version>` with
  `Recorder-<version>.apk` by itself (`release.yml`). Give Serj the release link; he installs from ⋮ > Check for
  updates.
- A failed Check publishes nothing: fix it in the next commit. A version already released is never published again,
  so a follow-up fix gets the next version.
- For a large or risky change, push the work branch first and let Check pass there before pushing `main`.
- Never force-push `main`. To undo a version: `git revert`, then ship it as the next version.
- Update this file once, at the end of a task, and only when a rule, a file or a step changed.

## Rules that bite
- Never set `IS_PENDING` on a recording that is already saved: only `insertPending` marks a new file unfinished
  (1.40 lost every trimmed recording this way). `LessonsTest` guards it.
- Never seek `MediaExtractor` to step through a file for progress; `advance()` (1.38: the waveform never finished).
- Trim writes a spare file and a note first (`TrimNote`), so a trim cut short by a crash is finished on the next start.
- Hidden overlays must leave composition (`AnimatedVisibility`): an invisible clickable one swallows touches (1.31).
- `BackPreview.Follow()` must be composed inside the dialog's window; every dialog goes through `AppDialog`.
- UI sounds are mastered very quiet (about -24 dBFS), play only in normal ringer mode, never while recording.
- Updates only when tapped: no automatic or daily check.
- Notification: no timer or animation in the ColorOS pill (it ignores them); a static icon. While paused it shows the
  time.
- The widget starts recording through `PendingIntent.getForegroundService`, so the launcher plays no animation.
- The screenshot renderer cannot draw the widget (its taps), so the widget has no picture.
