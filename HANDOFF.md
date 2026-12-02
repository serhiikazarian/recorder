# Handoff: Recorder app (state at end of session 1)

Paste this file, or point to it, at the start of a new chat so work can continue
without re-deriving anything.

## What the owner wants

A plain, fast voice recorder for a **OnePlus 15 on ColorOS 17** (Android 16).
- Big, modern, clean interface. **No AI features**, no accounts, no cloud.
- A home-screen **widget shaped like a pill**: timer + label on the left, red round
  button on the right, matching the stock ColorOS "Диктофон" widget.
- One tap on the widget starts recording immediately, without opening the app.

The owner is not a programmer. Explain results plainly, test before saying
something works, and say clearly what was and wasn't verified.

## Where things are

- Repo: `serhiikazarian/recorder`, branch `claude/confident-gates-cgbsh4`
  (no pull request opened; `main` is empty).
- Stack: Kotlin, Jetpack Compose, minSdk 31, target/compile SDK 36.
- Package: `io.github.serhiikazarian.recorder`.
- `README.md` explains features, file locations and how to build.

Code map (`app/src/main/java/io/github/serhiikazarian/recorder/`):

| File | Role |
|---|---|
| `Recorder.kt` | Shared recording state (Idle / Active), actions, user messages |
| `RecordingService.kt` | Foreground microphone service: MediaRecorder, pause/resume, notification, wake lock, low-storage and shutdown handling |
| `Recordings.kt` | MediaStore storage in `Recordings/Recorder/` (create, list, rename, delete) |
| `RecorderWidget.kt` | Home-screen widget + receiver for its stop tap |
| `QuickRecordActivity.kt` | Invisible activity behind the widget's record button (lets the mic start from the home screen) |
| `MainActivity.kt`, `MainViewModel.kt`, `Player.kt` | App screen, list loading, playback |
| `ui/` | Compose UI: theme, main screen, big timer, waveform, list, dialogs. `Motion.kt` holds the shared easings, the glossy red brush and the reduce-motion check |

Strings exist in English (`values/`) and Ukrainian (`values-uk/`).

## Test results (Android 16 emulator, software mode)

Driven by real taps on a virtual phone. Recorded files were pulled off and checked
with ffprobe: valid AAC `.m4a` that decodes cleanly.

| Feature | Result |
|---|---|
| App launch | Works (after the fix below) |
| Mic + notification permission prompts | Appear and work |
| Record from the app's big button | Works; timer and UI correct |
| Pause / resume in the app | Works; timer freezes while paused |
| Stop and save | Works; file appears in list with duration and size |
| Playback with seek bar | Works |
| Widget appears in launcher's widget picker (2×1, preview correct) | Works |
| **Widget tap starts recording from the home screen** | **Works**; widget shows running timer + stop button |
| Widget stop button | Works; file saved, widget returns to 00:00 |
| Notification with Pause / Stop | Works |
| App killed mid-recording, then widget tapped | Widget recovers to idle instead of getting stuck |
| Rename | Works (file renamed on disk) |
| Share | Opens the system share sheet |
| Delete, Discard (trash button while recording) | **Not tested** |
| Waveform movement | Not verifiable: the emulator has no real microphone (it fed silence) |
| Anything on the actual OnePlus / ColorOS | **Not tested.** ColorOS battery management may need "Allow background activity" for long recordings |

### Bug found and fixed during testing
On first launch the app **crashed** if shared storage wasn't ready yet
(`IllegalArgumentException: Volume external_primary not found`, seen on a freshly
booted emulator). Fix in `MainViewModel.refresh()`: catch the error, show an empty
list, retry every 2 s. Committed in the second commit on the branch.

### Emulator quirk (not an app bug)
After granting the mic permission via `pm grant` / dialog on a heavily loaded
emulator, Android's audio server sometimes kept rejecting the app ("missing perms").
Uninstall + reinstall + granting through the dialog fixed it. A real phone is not
expected to show this, but if recording fails right after first install on the phone,
the first thing to try is force-stop the app and open it again.

## The APK

- Built: `app/build/outputs/apk/release/app-release.apk` (≈2.3 MB), includes the crash fix.
- **Signed with this session's throwaway debug key**
  (cert SHA-256 `a49ed396…e80519`). A new session generates a different key, so a
  newly built APK **will not install over this one**: Android refuses with a
  signature conflict. Either uninstall first (recordings stay in
  `Recordings/Recorder/`, but drop out of the app's list), or set up a permanent
  key (next steps).

## Open items / next steps (suggested order)

1. **Stable signing key.** Generate a keystore once, keep it outside the public repo
   (the repo is public; `keystore.properties` and `*.jks` are git-ignored). Ask the
   owner where to keep it (e.g. their Google Drive). Without this, every update
   means uninstalling.
2. **Test on the real phone**, especially: widget tap on ColorOS's launcher, a long
   (30+ min) recording with the screen off, and whether ColorOS kills the service.
3. Test Delete and Discard.
4. Known limitation: after reinstalling, older files stay in the folder but aren't
   listed (MediaStore only shows the app files it created). A "show all files in
   the folder" option would need the user to pick the folder once (SAF).
5. Playback stops when leaving the app (no background playback). Fine for now.
6. An abrupt power loss mid-recording leaves an unplayable `.m4a` (format limit).
   Normal shutdown is handled.

## Build environment notes (for the next session)

- Cloud environment **`recorder`** (personal) allows `dl.google.com`; its setup
  script installs the Android SDK to `/opt/android-sdk` and writes
  `local.properties`. Unproven until a fresh session starts on it.
- Build: `./gradlew assembleRelease`. Screenshots without a device:
  `./gradlew updateDebugScreenshotTest` → `app/src/screenshotTestDebug/reference/`.
- **Maven Central rate-limits this network (HTTP 429).** Retrying with
  `--max-workers=2` and 30 s pauses eventually works. Pointing Gradle at Google's
  Maven Central mirror via `~/.gradle/init.d` was **blocked by the permission
  system**, so it wasn't used. Ask the owner before trying it again.
- Robolectric/Roborazzi were dropped (their large jars kept hitting the 429).
  Screenshot tests use Google's `com.android.compose.screenshot` plugin instead.
  Its preview draws the widget's running Chronometer as `${MINUTES}:$`, a
  renderer quirk only.
- **Emulator** (not in the setup script, ~2 GB): no KVM here, so it needs forced
  software mode and ~10 minutes to boot:
  ```bash
  sdkmanager "emulator" "system-images;android-36;default;x86_64"
  avdmanager create avd -n test -k "system-images;android-36;default;x86_64" -d pixel_6
  ANDROID_I_WANT_MY_TCG=yes emulator -avd test -no-window -accel off \
    -gpu swiftshader_indirect -no-snapshot -no-boot-anim -noaudio -memory 4096 -cores 4
  ```
  Then disable animations and wait for the load to drop below ~4 before testing;
  expect "System UI isn't responding" dialogs (`settings put global hide_error_dialogs 1`).

## Visual polish (branch `claude/project-thread-ema4q9`, 2 Dec 2026)

Same layout and features; only gloss and motion. Compiled and rendered on 2 Dec 2026 in
the `recorder` environment with no code changes needed; the screenshot references in
`app/src/screenshotTestDebug/reference` now show the polished look (old ones: commit
`e8931d2`). The release APK was signed with the permanent project key (kept only in the
project's private files, never in this repo). Animations are not verified on a device yet.

- Record button: vertical red gradient, a faint top sheen, a soft red glow, a ring that
  fades slightly toward the bottom, a bouncier press and a gentle overshoot when the disc
  folds into the stop square.
- Recording screen: the status dot pulses softly instead of blinking; the timer digits
  breathe while paused; the waveform glides between samples (every 60 ms) and the newest
  bar grows from the centre line; paused/recording colours crossfade.
- Pause/play and discard buttons: press bounce, icon swap with a short scale-and-fade.
- List: cards fade in/out and slide into place on a spring; the play disc of the current
  recording turns glossy red with a crossfade; the seek bar expands on a spring.
- Widget: the red button drawables got the same static gradient and sheen (no animation).
- Reduced motion: when "Remove animations" is on (animator scale 0), the looping pulse,
  breathing and waveform glide are skipped entirely.
- New screenshot previews: `PausedLight`, `LibraryPlayingLight`.
