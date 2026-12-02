# Recorder (Диктофон)

A plain voice recorder for Android: one big button, a home-screen widget, nothing else.
No accounts, no cloud, no AI, no internet permission.

<p>
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/Recording_895d713e_0.png" width="240" alt="Recording screen">
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/LibraryPlaying_895d713e_0.png" width="240" alt="Recordings list">
  <img src="app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt/Widget_1626d68c_0.png" width="150" alt="Widget states">
</p>

## What it does

- **Widget** (2×1 pill): tap the red button to start recording at once, without opening
  the app; tap again to stop and save. The timer runs on the widget itself.
  Tapping the timer opens the app.
- **App**: the same red button, a large timer and a live level display while recording,
  with pause and discard. Below it, the list of recordings: play, seek, rename, share, delete.
- **In the background**: recording continues with the screen off or the app closed,
  with a notification that has Pause and Stop.
- Long-press the app icon for a "New recording" shortcut.
- Interface in English and Ukrainian, light and dark.

## Where the files are

Recordings are saved to the shared folder `Recordings/Recorder` as `.m4a`
(AAC, 48 kHz, stereo, 256 kbit/s, about 115 MB per hour). They show up in any file manager
and stay on the phone if the app is uninstalled.

The app lists the recordings it made itself. After a reinstall, older files are still in
the folder but no longer appear in the app's list.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Without a
`keystore.properties` file it is signed with the local debug key. For a stable signature
(so that updates install over the previous version), create `keystore.properties` in the
project root; it is git-ignored:

```properties
storeFile=/path/to/recorder.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Checking the look without a phone

```bash
./gradlew updateDebugScreenshotTest
```

renders the screens and the widget to `app/src/screenshotTestDebug/reference`.
