# Recorder

Plain voice recorder for Android (OnePlus 15, ColorOS 17): record button, home-screen widget, a list with Loop, Trim,
Overdub, Copy. Kotlin + Compose, module `app`, package `io.github.serhiikazarian.recorder`, English and Ukrainian.
Version: `versionName` in `app/build.gradle.kts`.

## Working with Serj
- He does not code: plain, short, he/him. Report progress; at the end say what changed, what was checked and what to
  try on the phone. Before anything slow, say what runs and how long (Check and release together ~2½ min).
- Do just what he asked. If it reads more than one way (look, sound, behaviour, workflow), ask once with options first.
  Offer other ideas separately; quote his feedback faithfully, never in words he did not use.
- He wants a simple workflow, interactive buttons and automation wherever possible.

## Screens and journey
One screen (`RecorderScreen`), the round record button fixed at the bottom; turned sideways the controls stand in a
column at the side. Every dialog is an `AppDialog` (rounded, follows the back swipe); the timer alone is a bottom sheet.
- Library pane: at the top of an upright list the title sits low under empty space (about a quarter of the list's
  height), so the rows start in the thumb's reach; scrolling up takes the space away with the finger until the title is
  at the top, and a scroll let go part-way goes on to the nearer end (none sideways). Title "Recorder" + ⋮ (Record with the screen off, Microphone options, Music mode (glows red while on), Bookmarks only, Check for updates, Tips: always
  last; in any ⋮ menu the item under a finger is shaded, the shade moves with a tick on each item as the finger drags, and
  letting go chooses it, off the menu nothing);
  background banner while setup is needed; day labels (Today, Yesterday, 2 December) over cards. Card: play disc
  (red when current; its play sign turns into the pause sign and back, the disc dipping a touch; a press on the disc
  shows as a shade round it, a press elsewhere on the card as a faint even shade across the whole card), name (+ yellow bookmark, loop sign), length, ⋮ (a tap spreads a faint round shade from the dots; Loop, Overdub, Trim, Rename, Copy, Share,
  Delete). Current card unfolds a seek bar (its thumb glides while playing and is drawn bigger while a finger is on the bar) with scrub sound, times and a speed pill (outlined, centred on the times' line)
  (1×, 1.3×, 1.5×, 2×, each springing in). Swipe right: bookmark (tick, ding). Long-press:
  selection mode, the bar slides over the title (count, select all, share, delete; back leaves). Tap empty space:
  player closes. Bottom fade above the button.
- Recording pane: pulsing RECORDING/PAUSED label, big timer, edge-to-edge live waveform; discard (asks) left,
  stop (disc folds to square) centre, pause/resume right. A bar's height is its level, dots to tall bars; where loud
  sound holds over a second, bars turn yellow at the tips, then orange over yellow, then red.
  Long-press record: 3-2-1 countdown veil, tap cancels. Swipe up from the record button (idle): the timer dial opens;
  a tap always records at once. A timed recording shows "Stops after" under the timer. Every recording stops and saves itself at 5 hours (paused time not counted).
  Overdub keeps the library on screen, its backing card locked and marked.
- Dialogs: Timer (a bottom sheet: Record alone and centred, no title or Cancel (a tap outside or Back closes it), "Turn the dial", and the top half of a black dome standing on the screen's
  bottom edge; white pointer line, click-stops 1, 3, 5, 15, 30, 55 min and Other fanned over it; at Other (from 1 h)
  minute marks turn under a red mark, a sweep across adds an hour, up to 5 h; pushed past 5 h it knocks once, firmer than a click, and bounces a touch: `atFreeLimit`, `DialFeel`), Microphone options (Automatic or a wired/USB mic; a plain WAV switch), Trim (waveform bar, two handles, red playhead dot; the card's speed pill, preview, loop switch in a row (a loop repeats the kept part); two fingers zoom up to 8× (never under 2 s in view, a finer waveform read on opening) and move along, let go nearly all out it snaps back; Save/Cancel), Rename, Delete confirm,
  Update (notes, download bar, install), Tips (a small card: bulb, one tip, page dots, swiped; a ● in a tip's text is drawn
  as a red dot; a tap outside or Back closes it), screen-off setup guide (a row per setting), microphone permission.
  Snackbars for errors.
- Outside: notification (Pause/Resume, Stop; static icon), home-screen widget (record/stop), launcher shortcut.
- Journey: record (tap, long-press for 3-2-1, or swipe up for the timer) → stop → the card drops into Today with a bounce (a long take's comes down slowly while it is saved) → tap to play,
  scrub → ⋮ for Loop/Trim/Overdub/Rename/Copy/Share/Delete → swipe to bookmark, ⋮ Bookmarks only to filter →
  long-press to select several, share or delete.

## Code
- Search, read only around the hit: `rg -n` in `app/src`; history in `release-notes/` and `git log -S`, only for a
  why/when question or a likely regression. Skip reference pictures, `res/raw` and build output.
- Edit the file that owns the behaviour: `Recorder` (state), `RecordingService` (service, notification),
  `BackingTrack` (overdub), `Player`, `AudioFocus` (speaker, unplugged headphones), `Recordings` (MediaStore: save,
  rename, copy, delete, trim; bookmark = `IS_FAVORITE`), `Recovery` (crash rules, pure: per-file `Journal`, `settle`,
  `trimInSteps`; `RecoveryTest` injects failures), `Adts` (a raw take's frames, pure), `Peaks`/`Waveforms`, `Updater`, `Sounds` (UI sounds;
  `ScrubGrains` paces the scrub), `RecorderWidget`, `Format` (times, names), `BackgroundSetup` (battery and background
  checks), `AudioInput` (chosen mic, music mode, WAV), `WavTake` (records a WAV take with AudioRecord), `Wav` (WAV header,
  layout, cut, peaks; pure, `WavTest`), `RecorderApp` (startup, jobs that outlive screens), `MainActivity`/`MainViewModel` (wiring, screen state).
  `ui/`: `RecorderScreen` (panes, recording pane), `Controls` (record, pause, discard; swipe up for the timer), `Library` (list, day labels,
  dialogs, "Bookmarks only" filter), `Arrival` (a new recording's drop and the day label's cover), `TitleSpace` (the empty space above the title, the
  list's scroll through it, where a let-go scroll rests), `SelectionBar`,
  `RecordingCard` (row, seek bar, menu), `SeekGlide` (the seek bar's thumb on its own clock while playing), `SwipeToBookmark` (row swipe), `TrimDialog` (window, preview), `TimerDialog` (the timer's sheet and panel), `Tips` (⋮ > Tips card), `TimerDial` (half-dome knob: state, click-stops, drawing; its maths in `TimedRecording`), `TrimBar`
  (handles, dot on `SeekGlide`, `DotTicks`, drawing; a second finger puts back the first one's move and pinches), `TrimZoom` (`TrimView` maths, `WaveDetail`, snap back), `Dialogs`, `UpdateDialog`, `BackgroundSetup`, `Countdown`,
  `BackPreview`, `Waveform` (live waveform; its heights and colour steps in `WaveShape`), `MicrophoneDialog`, `SpeedButton`, `Menu` (`AppMenu`, `MenuItem`, `MenuTicks`, `MoreButton`: every ⋮ and its round press shade, `toggle`: the on/off haptic of Music mode, WAV, play/pause),
  `PlainRipple` (a press's shade: a ring round the play disc or out from a ⋮, or even across a card; the system ripple draws a sparkle
  of noise, grainy on a held card), `PlayPauseGlyph` (the play sign turning into the pause sign),
  `Theme` (colours), `Type` (text styles: Title, Heading, Name, Body, Note, Small; `Digits`), `Motion` (easing,
  `reduceMotion()`, red gloss).
  Release key: `SIGNING.md`.
- Tuning numbers are named constants at the top of their file, with a one-line comment: `SCREAMING_CASE` for a
  `const val`, `PascalCase` for sizes and colours (`RowGap`). Never retype shared values: colours from
  `MaterialTheme.colorScheme` or `RecordRed` and its shades or `BookmarkYellow` in `ui/Theme.kt`, text styles from
  `ui/Type.kt` (no `fontSize` at a call site; the dp-sized clock digits excepted), easing from `ui/Motion.kt`. Small
  icons need no 48 dp padding: Compose widens their tap area by itself. The `LargeFont` pictures (font 2×) must show
  every word whole. Decorative motion is off under `reduceMotion()`. Every word on screen is a string in both `values/`
  and `values-uk/`.

## Check and ship
- No Android SDK here: CI is the only build. Every push runs `check.yml` as one Gradle run (`--continue`, configuration
  cache), so one push reports every failure: function length (none of 68+ lines, `tools/long-functions.py [N]`, split
  by meaning), unit tests (lean: pure logic only, no Android or Compose; fragile timing and gesture rules live in small
  classes for that, `ScrubGrains`, `DotTicks`, `SeekGlide`, `TrimView`, `DialTicks`, `heldStop`, `dropRowHeight`, `waveShape`, `titleRest`), lint (skips test code and the release build's repeat
  pass), debug build, ktlint (`android_studio`, 120 columns, a blank line around a local `fun`), screen pictures. Main
  saves the Gradle cache; every run restores the newest. On main the signed APK builds alongside, so a release is out
  ~2½ min after the push.
- Save tokens: push once with every fix, then run `python3 tools/ci.py [branch]` in the background and leave CI alone
  until it exits. It prints only the verdict, the error lines, files a failed Check left (`--take` saves them) and, on
  main, the release link. Never poll, dump a log or build output, re-run a passed Check or re-read a file just edited;
  if the error lines are not enough, `grep -m20` the job log (`gh api .../actions/jobs/{id}/logs`).
- `--take` applies a style failure's ktlint fix. A changed screen fails the pictures check: a refactor must leave the
  pictures unchanged. A meant screen change ships in one run: put `[new pictures]` in the pushed commit's message, the
  Check draws them afresh instead of comparing; after the release, `--take` saves them, look them over, commit them
  (not a new version). An unexpected screen among them is a bug: fix it in the next version.
- No pull requests, no force-push: push straight to `main` (a failed Check publishes nothing); a work branch's Check
  first only for a refactor or a build/CI change. Never push the same commit to a branch and main.
  Every change Serj should get, a follow-up fix or a `git revert` included, is a new version (a docs or CI-only change
  is not): `versionCode` +1, `versionName` +0.01 unless he names one, `release-notes/<version>.md` shaped like the
  last; subject `<version>: <what changed>`.
- When Check passes on `main` for a version not yet released, `check.yml` publishes `v<version>` with its APK; trust
  it, `ci.py` prints the link. A failed Check publishes nothing; fix it in the next commit. Report in four lines:
  `<version> is out: <link>` (or what failed), `Changed:`, `Checked:`, `Try on the phone:` (after ⋮ > Check for
  updates).
- Update this file once, at the end of a task, if a rule, file or step changed.

## Rules that bite
- Trim is crash-safe: a spare file and a `TrimNote` first, so a crash mid-trim is finished on the next start. Never set
  `IS_PENDING` on a saved recording, only on a new one (`insertPending`). 1.40 lost every trim that way; `LessonsTest`
  guards it.
- A trim locks its recording app-wide (`Recordings.isTrimming`, held from the tap until done, also while a cut-off trim
  is finished at start); the trim runs in `appScope`, so it outlives the screen. Check `usable()` before anything opens
  a recording.
- Music mode (raw or speech-recognition source, 256 kbps a channel, no start buzz) must never stop a recording: if the
  phone refuses it, `startRecorder` records as usual and says so. Raw sound as a switch of its own was removed (1.90).
- Recovery (1.86): every recording file has its own journal entry (RECORDING, PUBLISH, DELETE), written with
  `commit()` and checked before the risky step; a discard is noted before the recorder stops. Delete or forget only
  what is confirmed gone; anything unsure (provider down, null descriptor) stays for the next start. A trim note
  must reach the disk before the overwrite; the spare goes only after the note is crossed out.
- Takes are kill-proof (2.03): the recorder writes a raw take (`Recordings.rawFile`, `filesDir/takes/<id>.aac`:
  ADTS frames, read by `Adts`, pure and tested), whole at every moment. The `.m4a` is written from it after Stop
  (`finishRecording` runs `settle`: `build`, `publish`, `dropRaw`) or, for a take cut off by a kill, at the next
  start. The raw take goes only once its file is published and checked for length; `build` never writes over a
  saved recording (it may have been trimmed); an empty raw take must never sit beside a recording (it reads as
  "nothing captured" and removes it). The service stays in the foreground while saving (`save`, `letGo`).
  While a long take is written out (400 ms or more) its card is already in the list (`Recordings.saving`,
  `MainViewModel.withSaving`) and comes down as the writing goes (`DropIn.sink`), then falls and bounces: Serj
  asked to "mask this time by making dropping down animation slower" (2.04). It stays shut until saved (`usable`).
  If the phone refuses a raw take, `startRecorder` records straight into the file as before 2.03 and says so; that
  file plays only once stopped properly, so an uncaught error closes the recorder first (2.01, `saveOnCrash`).
  Not tried on a phone before release: Serj tests it.
- WAV takes: with ⋮ > Microphone options > WAV on, `WavTake` writes 16-bit PCM at 48 kHz (stereo, else mono) into
  `Recordings.wavFile` (`takes/<id>.wav`, header lengths left 0, written unbuffered). `settle` treats it as the raw
  take: `build` copies it into the `.wav` recording (`audio/x-wav`) under a header with the right lengths. The kind is
  chosen before the file is created; a phone that refuses WAV records an .m4a and says so. Trim cuts a WAV by bytes
  (`wavCut`), the waveform reads it straight (`wavPeaks`); a WAV other than 16-bit PCM goes the .m4a way and fails
  cleanly. A 5-hour stereo take (3.5 GB) still fits the 4 GB WAV header.
- Out of view (`MainViewModel.inView`) the list ignores MediaStore changes and the player's position is not
  polled; `onStart` reads the list afresh (2.02). Nothing may loop per frame or per second while hidden.
- Waits are kept off the main thread and behind motion (2.20; Serj: "masks this occurrences with a tad slower but
  still smooth animation", "quietly preload whatever is sensible"). `Player` opens a file and closes a player on one
  background thread, in the order asked (`files`), so the card unfolds at once; until the file is open (`prepared`)
  nothing else may touch the `MediaPlayer`. A deleted recording leaves the list at the tap (`Deletes`) and comes
  back only if its file stayed. A copy that takes 400 ms or more comes down like a long take (`Recordings.saving`,
  `rememberDropIn`). `Waveforms.preload` passes over what it has seen to (`ready`), so a long list costs it nothing
  twice. Recording start and stop still do their work on the main thread, on purpose: the order of the safety steps
  stays simple. Not tried on a phone before release.
- The waveform reader steps through audio with `MediaExtractor.advance()`, never seeks (1.38: the waveform never
  finished). Trim's cut may seek once, to where the cut starts.
- Hidden overlays leave composition (`AnimatedVisibility`): an invisible clickable one swallows touches (1.31).
- `BackPreview.Follow()` must be composed inside the dialog window, so every dialog goes through `AppDialog` (the Tips card has its own `Dialog` and calls `Follow` inside it). The timer's
  `ModalBottomSheet` follows the back swipe by itself; its picture draws `TimerPanel` without the sheet.
- UI sounds: about -24 dBFS, normal ringer mode only, never while recording.
- The player's position is read 20 times a second (`MainActivity`), never per frame, and the phone reads it badly:
  unevenly at speeds other than 1×, and wrongly for a moment after a start, a resume or a change of speed (2.12-2.16
  followed the readings: the thumb jittered and jumped back). So the seek bar's thumb runs on its own clock
  (`SeekGlide`, 2.24): at the playback speed from where it is, a reading only bends its pace by a tenth at most, it
  jumps only to a player that stays a second off, and a loop turns by the clock. Paused, the thumb stays where it
  stopped while the player rests near it (`SeekGlideEffect`). It redraws no oftener than half a pixel of travel
  (`glideWaitMs`). Trim's dot runs on the same `SeekGlide` (2.30), at the playback speed; grabbing it silences playback (`Player.hold`, 2.29); a looped preview turns at the end handle back to the start one (`Player.scheduleStop`, `SeekGlide`'s `from`, 2.31). Not measured on
  the phone: the size of its misreadings is a guess, the design does not depend on it. At the end (2.27) the thumb
  waits, never jumps back; `Player.tick` lets go of a play read at its end, since the phone's own word can come a
  second late at 2×; the folding row keeps its recording and thumb, not an empty bar. Not tried on a phone.
- The seek bar's scrub is a fake sound (`Sounds.scrub`); the player only pauses once per drag. Calls into
  `MediaPlayer` on every drag step made the drag lag (1.60-1.61).
- A mask that hides a moving row belongs to the still thing it protects (the top day label's `cover`, drawn above the
  rows by `zIndex`), never to the moving row: tied to the row it shifted every frame (1.64-1.70). It exists only while
  the card drops (`Arrival.cover`), never solid under the label (1.71 left a black block). Every path through `DropIn`
  ends `started` and `landed`, motion or not (1.72-1.73 left a new row with no height under reduce motion). To prove
  an animation, a temporary Robolectric test (`createAndroidComposeRule`, `mainClock.autoAdvance = false`, draw the
  window every 16 ms) prints each frame as a `=== build/frames/<n>.png` block for `ci.py --take`; remove it and its
  test dependencies after.
- The phone pins ordinary close speech at the ceiling: `maxAmplitude` reads full scale for most levels (1.94 drew a
  red wall). The live waveform must not colour a bar by its peak alone; `WaveShape` weighs how long loud sound
  holds, and `WaveShapeTest` keeps Serj's own talk almost white. The colour changes gently from bar to bar: judged
  by each bar's own level it left white bars between red ones (2.00). Heights stay the plain level: he wants that
  range (1.97-1.98 smoothed them into hills, which he took back).
- Online only for the update check, and only when tapped.
- Outside the app, nothing animates: the notification has a static icon (ColorOS ignores timers and animation; paused
  shows the time), and the widget records via `PendingIntent.getForegroundService`, so the launcher plays none. The
  widget has no screen picture: the renderer can't draw its taps.
