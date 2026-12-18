#!/usr/bin/env bash
# Runs inside the Android TV emulator started by core-launcher-emulator.yml.
# Installs the published launcher beta (and an optional extra APK), records which
# apps answer Live TV's Play with links, and screenshots setup and Home.
# An emulator is not a TV: nothing here counts as a hardware check.
set -uo pipefail

OUT="${OUT:-emulator-results}"
LAUNCHER=tv.corebuilds.launcher.prototype.beta
mkdir -p "$OUT"
summary() { printf '%s\n' "$*" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" && echo "screenshot $1.png"; }

adb wait-for-device
{
  echo "release: $(adb shell getprop ro.build.version.release | tr -d '\r')"
  echo "sdk: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
  echo "characteristics: $(adb shell getprop ro.build.characteristics | tr -d '\r')"
  echo "leanback: $(adb shell pm has-feature android.software.leanback | tr -d '\r')"
} | tee "$OUT/device.txt"

failed=0
install() {
  if adb install -r -g "$1" > "$OUT/install-$2.txt" 2>&1; then echo "installed $2"
  else echo "::error::adb install failed for $2: $(tail -1 "$OUT/install-$2.txt")"; failed=1; fi
}
install launcher.apk launcher
[ -f keys.apk ] && install keys.apk core-keys

extra_pkg=""
if [ -f extra.apk ]; then
  install extra.apk extra
  aapt2="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/aapt2"
  extra_pkg="$("$aapt2" dump packagename extra.apk 2>/dev/null | tr -d '\r')"
  echo "extra package: ${extra_pkg:-unknown}" | tee -a "$OUT/device.txt"
fi

# The same two links LiveTv.players() asks about, plus https twins: a player that
# only declares https never shows in Play with, and this is where that shows up.
probe() {
  adb shell pm query-activities --brief -a android.intent.action.VIEW -d "$1" -t "$2" \
    | tr -d '\r' | grep '/' | sort -u
}
{
  echo "## http .ts as video/*";                              probe http://example.invalid/live/1.ts 'video/*'
  echo "## http .m3u8 as application/vnd.apple.mpegurl";      probe http://example.invalid/live/1.m3u8 application/vnd.apple.mpegurl
  echo "## https .ts as video/*";                             probe https://example.invalid/live/1.ts 'video/*'
  echo "## https .m3u8 as application/vnd.apple.mpegurl";     probe https://example.invalid/live/1.m3u8 application/vnd.apple.mpegurl
  echo "## http .m3u8 as application/x-mpegurl";              probe http://example.invalid/live/1.m3u8 application/x-mpegurl
} > "$OUT/players.txt"
cat "$OUT/players.txt"

if [ -n "$extra_pkg" ]; then
  adb shell dumpsys package "$extra_pkg" \
    | sed -n '/Activity Resolver Table:/,/Receiver Resolver Table:/p' > "$OUT/extra-intent-filters.txt"
  if grep -q "^$extra_pkg/" <(grep -v '^##' "$OUT/players.txt"); then extra_verdict="answers Play with's links"
  else extra_verdict="answers none of Play with's links (see extra-intent-filters.txt)"; fi
fi

# Open Core the way the TV's launcher row does, then leave setup for Home.
activity="$(adb shell cmd package resolve-activity --brief -c android.intent.category.LEANBACK_LAUNCHER "$LAUNCHER" | tr -d '\r' | tail -1)"
adb logcat -c
if [[ "$activity" == */* ]]; then
  adb shell am start -W -n "$activity" > "$OUT/start.txt" 2>&1
  sleep 15; shot 1-setup
  adb shell input keyevent KEYCODE_DPAD_DOWN; adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 8; shot 2-home
else
  echo "::error::no TV launcher activity for $LAUNCHER (got: $activity)"; failed=1
fi
adb logcat -d -b crash > "$OUT/crashes.txt" 2>&1
adb logcat -d > "$OUT/logcat.txt" 2>&1
crashes=$(grep -c "FATAL EXCEPTION" "$OUT/crashes.txt" || true)

summary "### Core Launcher on the Android TV emulator"
summary "Emulator run, not a TV: no HDMI inputs, no box hardware."
summary '```'; summary "$(cat "$OUT/device.txt")"; summary '```'
summary "Crashes in the crash log: $crashes"
[ -n "$extra_pkg" ] && summary "Extra APK \`$extra_pkg\` $extra_verdict."
summary "Apps answering Play with's links:"
summary '```'; summary "$(cat "$OUT/players.txt")"; summary '```'

[ "$crashes" -eq 0 ] || { echo "::error::$crashes crash(es) in the crash log"; failed=1; }
exit $failed
