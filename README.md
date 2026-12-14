# Recorder (Диктофон)

A plain voice recorder for Android: one big button, a home-screen widget, nothing else.
No accounts, no cloud, no AI. It goes online only when you tap **Check for updates**.

<p>
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/Recording_895d713e_0.png" width="240" alt="Recording screen">
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/LibraryPlaying_895d713e_0.png" width="240" alt="Recordings list">
</p>

## What it does

- **Widget** (2×1 pill): tap the red button to start recording at once, without opening
  the app; tap again to stop and save. The timer runs on the widget itself.
  Tapping the timer opens the app.
- **App**: the same red button, a large timer and a live level display while recording,
  with pause and discard. Long-press the button to record after a 3, 2, 1 countdown.
  Turned sideways, the buttons move to the side, like a camera's.
  Below it, the recordings grouped by day: play, seek, rename, share, delete, and from each
  recording's ⋮ menu:
  - **Loop** plays it on repeat until the app closes.
  - **Trim** cuts off its start and end, losslessly, over its waveform. A trim cut short
    by a crash is finished on the next start, so the recording is never left half written.
  - **Overdub** records a new part while it plays quietly underneath, on and on with the screen
    locked or the app closed. If the backing stops on its own (a call, headphones unplugged),
    the recording pauses with it.
  - **Copy** makes a second recording with the same sound, to try out a trim or an overdub.
- **In the background**: recording continues with the screen off or the app closed,
  with a notification that shows the take's time and has Pause and Stop.
- Long-press the app icon for a "New recording" shortcut.
- Updates: ⋮ > **Check for updates** downloads the newest release and opens Android's installer.
  Nothing checks on its own.
- Interface in English and Ukrainian, light and dark.

## Where the files are

Recordings are saved to the shared folder `Recordings/Recorder` as `.m4a`
(AAC, 48 kHz, stereo, 256 kbit/s, about 115 MB per hour). They show up in any file manager
and stay on the phone if the app is uninstalled.

The app lists the recordings in that folder. Its first start opens one setup screen with everything it
needs allowed: the microphone, notifications, the background work, and after a reinstall or on a new
phone, the earlier recordings (read access and Media management, so they list again and delete without
a prompt). After that, nothing asks.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Release builds
are signed with the project's permanent key, which is kept outside this public repo.
[SIGNING.md](SIGNING.md) explains how a build finds it and how to back it up. Without
the key, the build falls back to the local debug key and prints a warning.

## Releases

Ready-to-install APKs are on the [Releases page](https://github.com/serhiikazarian/recorder/releases).
GitHub Actions builds and publishes them (see "Making a release" in [SIGNING.md](SIGNING.md)).

## Google Play

`./gradlew bundlePlay` builds the Google Play bundle: the same app without Check for updates (Play alone
updates its apps) and without the direct battery prompt. Every release carries it next to the APK.
The store listing's words and graphics are in [store/](store/listing.md) (`python3 tools/store.py` remakes
the graphics from the screen pictures); the privacy policy is [PRIVACY.md](PRIVACY.md).

## Tests

```bash
./gradlew testDebugUnitTest
```

Quick tests in `app/src/test` cover what can lose a recording or break the app: trimming (the
cut, its crash-safe note, the handles), file names, the update check, the waveform reader and its
saved copies, and the timer. Three of them guard the mistakes that once cost recordings. They run
on every push and before every release, so a failing test stops a release from going out.

## Checking the look without a phone

```bash
./gradlew updateDebugScreenshotTest
```

renders the screens, in Ukrainian and English, dark and light, to
`app/src/screenshotTestDebug/reference`. The widget is not pictured: the renderer cannot build its taps.
Every push checks the screens against those pictures (`./gradlew validateDebugScreenshotTest`),
and checks the code style (`./gradlew ktlintCheck`; `./gradlew ktlintFormat` fixes most of it).
