# Krafty Recorder (Диктофон)

A voice and music recorder for Android 12 and newer: one big button, a home-screen widget, and recordings
kept as ordinary files on the phone. No accounts, no cloud, no ads. English and Ukrainian, light and dark.

<p>
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/Recording_895d713e_0.png" width="240" alt="Recording screen">
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/LibraryPlaying_895d713e_0.png" width="240" alt="Recordings list">
</p>

## Recording

- **Tap** the red button to record; tap again to save. A large timer and a live waveform show while it
  records, with Pause and Discard.
- **Hold** it for a 3, 2, 1 countdown that then waits for sound: recording starts when a voice or music is
  heard, without the quiet before it.
- **Swipe up** from it to set how long to record (up to 5 hours); the recording stops and saves itself.
- **Widget** (2×1): starts and stops a recording without opening the app, with the timer on it. Long-press
  the app icon for a "New recording" shortcut.
- Recording goes on with the screen off or the app closed; the notification has Pause and Stop. A phone call
  pauses it, and it waits for you to resume.
- **Recording options:** Music mode (the microphone's sound unprocessed, at a higher bitrate, for rehearsals
  and gigs), WAV, and a wired or USB microphone.

## Recordings

Grouped by day, with search and a filter by what was heard. Play (at any speed, or on a loop), rename,
share, delete, bookmark with a swipe right, or select several at once. From a recording's ⋮ menu:

- **Trim** its start and end over its waveform, without re-encoding. Quiet ends are marked in red.
- **Overdub:** record a new part while the recording plays underneath. The two are mixed into a new
  recording, balanced by whether the new part is sung or played, with the speaker's sound taken out of it.
- **Copy**, to try a trim or an overdub on a spare.

## Sound recognition

The app uses [YAMNet](https://www.kaggle.com/models/google/yamnet), Google's open sound classifier, on the
phone. It tags each recording as voice, music, noise or silence (vox, mus, nse, slc), tells Hold-to-record
when sound begins, marks the quiet ends in Trim, and tells Overdub whether a part is sung or played.
The sound never leaves the phone. YAMNet runs on Google Play services' engine (LiteRT), which sends Google
its own usage statistics, without any sound; without Play services the app works the same, without tags.
Details: [PRIVACY.md](PRIVACY.md).

## Files

Recordings are saved in `Recordings/Recorder` on the phone: any file manager sees them, and they stay if the
app is uninstalled. Formats:

- `.m4a` (AAC, 48 kHz, stereo, 256 kbit/s, about 115 MB an hour); up to twice that in Music mode.
- `.wav` (16-bit, 48 kHz) when WAV is on.

A recording is written to a safe raw copy first, so a crash, a kill or a full phone keeps what was recorded;
an unfinished save or trim is completed on the next start. The first start opens one setup screen
(microphone, notifications, background work, and access to earlier recordings after a reinstall). After
that, nothing asks.

## Versions

- **GitHub** ([Releases](https://github.com/serhiikazarian/recorder/releases)): an APK that goes online only
  when you tap ⋮ > Check for updates, then downloads the newest release and opens Android's installer.
- **Google Play**: the same app without the update check, and with no internet permission.

## For developers

Kotlin and Jetpack Compose, one module `app`. Building needs JDK 17+, the Android SDK (platform 36) and
internet access: the YAMNet model is downloaded and hash-checked during the build.

```bash
./gradlew assembleRelease              # APK in app/build/outputs/apk/release/
./gradlew bundlePlay                   # Google Play bundle
./gradlew testDebugUnitTest            # unit tests
./gradlew validateDebugScreenshotTest  # screens against app/src/screenshotTestDebug/reference
./gradlew ktlintCheck                  # code style (ktlintFormat fixes most of it)
```

GitHub Actions runs the tests and the style and screen checks on every push to `main`; a new version also
gets Android lint and a phone test on an emulator, then is built, signed and published. Unit tests cover what could lose a
recording (saving, recovery, trimming), and a sound print keeps the overdub mix from changing by accident.
Release builds are signed with a key kept outside this repo; see [SIGNING.md](SIGNING.md). Without it, the
build uses the debug key and warns. The Play listing is in [store/](store/listing.md).
