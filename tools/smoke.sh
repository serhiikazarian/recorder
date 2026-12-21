#!/usr/bin/env bash
# The phone-side check: on an emulator, the release build records, stops and lists its take, a discarded take leaves
# nothing, each lets the microphone go, and a take cut off by the app being killed comes back at the next start. Run by check.yml's "phone" job, beside the other checks.
#   tools/smoke.sh path/to/app.apk
set -euo pipefail
apk=$1
pkg=io.github.serhiikazarian.recorder

# Recordings in the app's folder, finished ones only: "name duration" lines.
takes() {
  adb shell content query --uri content://media/external/audio/media \
    --projection _display_name:duration --where "relative_path=\'Recordings/Recorder/\'" |
    sed -n 's/.*_display_name=\(.*\), duration=\(.*\)$/\1 \2/p'
}

# Where the on-screen control labelled or reading $1 is: "left top right bottom", or nothing. With $2 "text", only
# one whose own text reads it, as a dialog's button.
find_control() {
  adb shell uiautomator dump /sdcard/screen.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/screen.xml 2>/dev/null | tr '>' '\n' | grep -m1 -E "(${2:-content-desc|text})=\"$1\"" |
    sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' || true
}

# What the app logged, and the room left: said when a step fails.
tell() {
  echo "--- on screen:"
  adb shell uiautomator dump /sdcard/screen.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/screen.xml 2>/dev/null | grep -o 'content-desc="[^"]*"\|text="[^"]*"' | grep -v '""' || true
  echo "--- the app's log:"
  # Not the launcher's: its app list names Recorder on every redraw and filled the 30 lines with nothing (5.41).
  adb logcat -d | grep -E "RecordingService|Recorder|Takes|WavTake|AndroidRuntime" |
    grep -vE "AlphabeticalAppsList|AlphabeticIndexCompat" | tail -30 || true
  echo "--- the recording service, as Android holds it:"
  adb shell dumpsys activity services $pkg/.RecordingService |
    grep -E "ServiceRecord|isForeground|startRequested|bindings|executeNesting" || true
  adb shell df -h /data /sdcard || true
}

# Starts a take as a person does, since no other app may start one (Recorder.RECORD_SHORTCUT): the app opened, the
# Setup a first start shows closed, Record tapped. Waits for its Stop button; once more if the first one does not
# start (a microphone still waking up on a fresh emulator), with what the app said.
record() {
  for try in 1 2; do
    adb logcat -c || true
    adb shell am start -W -n $pkg/.MainActivity >/dev/null
    for _ in $(seq 10); do
      [ -n "$(find_control "Back")" ] && { tap "Back" || true; }
      if [ -n "$(find_control "Start recording")" ]; then tap "Start recording" || true; break; fi
      calm
      sleep 1
    done
    for _ in $(seq 10); do
      [ -n "$(find_control "Stop and save")" ] && return 0
      calm
      sleep 1
    done
    echo "::warning::Try $try: recording did not start"
    adb exec-out screencap -p >"not-started-$try.png" || true
    tell
  done
  echo "::error::Recording did not start"; return 1
}

# The Android 12 emulator's own "System UI isn't responding" box, which covered the app and failed the check with
# nothing wrong in Recorder: waited out, as a person would.
# Its "Wait" is Android's word, not Recorder's, so it is held in a name: LessonsTest checks only the quoted ones.
ANDROID_WAIT="Wait"
calm() {
  [ -z "$(find_control "$ANDROID_WAIT" text)" ] || tap "$ANDROID_WAIT" text || true
}

# Taps the on-screen control labelled $1 (with $2, as find_control).
tap() {
  bounds=$(find_control "$1" "${2:-}")
  [ -n "$bounds" ] || { echo "::error::No \"$1\" on screen"; tell; return 1; }
  read -r l t r b <<<"$bounds"
  adb shell input tap $(((l + r) / 2)) $(((t + b) / 2))
}

# Waits up to $1 seconds for the recording service to let go: the microphone off, the pill gone.
expect_let_go() {
  for _ in $(seq "$1"); do
    adb shell dumpsys activity services $pkg/.RecordingService | grep -q ServiceRecord || return 0
    sleep 1
  done
  echo "::error::The recording service still runs after the take ended"; tell; return 1
}

# Waits up to $2 seconds for $1 finished recordings, each playing at least $3 ms.
expect_takes() {
  for _ in $(seq "$2"); do
    if [ "$(takes | awk -v min="$3" '$NF >= min' | wc -l)" -ge "$1" ]; then return 0; fi
    sleep 1
  done
  echo "::error::Expected $1 recording(s) of at least $3 ms; found:"; takes; return 1
}

adb install -r "$apk"
adb shell pm grant $pkg android.permission.RECORD_AUDIO
# Android 13 on; before it, notifications need no asking.
adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true

echo "Another app's START opens the app and records nothing"
adb shell am start -W -n $pkg/.MainActivity -a $pkg.action.START >/dev/null
sleep 3
[ -z "$(find_control "Stop and save")" ] || { echo "::error::Another app started a take"; tell; exit 1; }

echo "Record 6 s, then Stop"
record
sleep 6
tap "Stop and save"
expect_takes 1 30 4000
expect_let_go 30

echo "Record 4 s, then Discard: nothing kept, the microphone let go"
record
sleep 4
tap "Discard"
for _ in $(seq 5); do [ -n "$(find_control "Discard this recording.")" ] && break; sleep 1; done
tap "Discard" text
expect_let_go 30
sleep 3
[ "$(takes | wc -l)" -eq 1 ] || { echo "::error::A discarded take was kept:"; takes; tell; exit 1; }

echo "Record 6 s, then the app is killed: the next start brings the take back"
record
sleep 6
adb shell am force-stop $pkg
adb shell am start -W -n $pkg/.MainActivity
expect_takes 2 60 4000

echo "Passed:"; takes
