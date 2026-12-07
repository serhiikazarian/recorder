#!/usr/bin/env bash
# The phone-side check: on an emulator, the release build records, stops and lists its take, and a take cut off by
# the app being killed comes back at the next start. Run by check.yml's "phone" job, beside the other checks.
#   tools/smoke.sh path/to/app.apk
set -Eeuo pipefail
apk=$1
pkg=io.github.serhiikazarian.recorder
start_action=$pkg.action.START

# Recordings in the app's folder, finished ones only: "name duration" lines.
takes() {
  adb shell content query --uri content://media/external/audio/media \
    --projection _display_name:duration --where "relative_path=\'Recordings/Recorder/\'" |
    sed -n 's/.*_display_name=\(.*\), duration=\(.*\)$/\1 \2/p'
}

# Taps the on-screen control whose accessibility label is $1.
tap() {
  adb shell uiautomator dump /sdcard/screen.xml >/dev/null || true
  screen=$(adb shell cat /sdcard/screen.xml || true)
  bounds=$(echo "$screen" | tr '>' '\n' | grep -m1 "content-desc=\"$1\"" |
    sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' || true)
  if [ -z "$bounds" ]; then
    echo "::error::No \"$1\" on screen. What is there:"
    echo "$screen" | grep -o 'content-desc="[^"]*"\|text="[^"]*"' | grep -v '""' || true
    return 1
  fi
  read -r l t r b <<<"$bounds"
  adb shell input tap $(((l + r) / 2)) $(((t + b) / 2))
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
# On failure, what the app said.
trap 'echo "--- the app'"'"'s log"; adb logcat -d | grep -iE "recorder|AndroidRuntime" | tail -40' ERR

echo "Record 6 s, then Stop"
adb shell am start -W -n $pkg/.MainActivity -a $start_action
sleep 6
tap "Stop and save"
expect_takes 1 30 4000

echo "Record 6 s, then the app is killed: the next start brings the take back"
adb shell am start -W -n $pkg/.MainActivity -a $start_action
sleep 6
adb shell am force-stop $pkg
adb shell am start -W -n $pkg/.MainActivity
expect_takes 2 60 4000

echo "Passed:"; takes
