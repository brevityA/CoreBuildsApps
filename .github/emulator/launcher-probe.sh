#!/usr/bin/env bash
# Runs inside the Android TV emulator started by core-launcher-emulator.yml.
# Installs the published launcher beta (and an optional extra APK), records which
# apps answer Live TV's Play with links, and screenshots setup and Home.
# An emulator is not a TV: nothing here counts as a hardware check.
set -uo pipefail

OUT="${OUT:-emulator-results}"
aapt2="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/aapt2"
# The beta, or a CI run's debug build (its own package): read it off the APK.
LAUNCHER="$("$aapt2" dump packagename launcher.apk 2>/dev/null | tr -d '\r')"
LAUNCHER="${LAUNCHER:-tv.corebuilds.launcher.prototype.beta}"
mkdir -p "$OUT"
summary() { printf '%s\n' "$*" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" && echo "screenshot $1.png"; }

adb wait-for-device
{
  echo "release: $(adb shell getprop ro.build.version.release | tr -d '\r')"
  echo "sdk: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
  echo "characteristics: $(adb shell getprop ro.build.characteristics | tr -d '\r')"
  echo "leanback: $(adb shell pm has-feature android.software.leanback | tr -d '\r')"
  echo "launcher: $LAUNCHER"
} | tee "$OUT/device.txt"

failed=0
install() {
  if adb install -r -g "$1" > "$OUT/install-$2.txt" 2>&1; then echo "installed $2"
  else echo "::error::adb install failed for $2: $(tail -1 "$OUT/install-$2.txt")"; failed=1; fi
}
install launcher.apk launcher
[ -f keys.apk ] && install keys.apk core-keys
# Icon packs from pack-apk-urls.txt, installed before Core first looks for packs.
for p in pack-*.apk; do [ -f "$p" ] && install "$p" "${p%.apk}"; done

extra_pkg=""
if [ -f extra.apk ]; then
  install extra.apk extra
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
  # Behind icons, Card opacity and Artwork (needs the debug build).
  [ -f .github/emulator/launcher-looks.sh ] && source .github/emulator/launcher-looks.sh
else
  echo "::error::no TV launcher activity for $LAUNCHER (got: $activity)"; failed=1
fi
adb logcat -d -b crash > "$OUT/crashes.txt" 2>&1
adb logcat -d > "$OUT/logcat.txt" 2>&1
crashes=$(grep -c "FATAL EXCEPTION" "$OUT/crashes.txt" || true)

# Hand the extra app a stream link on its own launcher screen, even though it declares no
# VIEW filter: if it plays, Core could special-case it. Each try starts it cold, waits,
# screenshots, and keeps what its process logged.
direct_results=""
if [ -n "$extra_pkg" ]; then
  STREAM_URL="${STREAM_URL:-https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8}"
  main="$(adb shell cmd package resolve-activity --brief -c android.intent.category.LEANBACK_LAUNCHER "$extra_pkg" | tr -d '\r' | tail -1)"
  echo "stream: $STREAM_URL, main screen: $main" | tee "$OUT/direct.txt"
  try_direct() {  # name, then am start arguments
    local name="$1"; shift
    adb shell am force-stop "$extra_pkg"; adb logcat -c
    adb shell am start -W -n "$main" "$@" >> "$OUT/direct.txt" 2>&1
    sleep 20
    shot "direct-$name"
    local pid; pid="$(adb shell pidof "$extra_pkg" | tr -d '\r')"
    if [ -n "$pid" ]; then adb logcat -d --pid="$pid" > "$OUT/direct-$name-logcat.txt"; else : > "$OUT/direct-$name-logcat.txt"; fi
    local top; top="$(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r' | sed 's/^ *//')"
    local codec; codec=$(grep -ciE 'MediaCodec|ExoPlayer|c2\.android|Codec2|media3' "$OUT/direct-$name-logcat.txt" || true)
    local fetched; fetched=$(grep -ci 'mux.dev' "$OUT/direct-$name-logcat.txt" || true)
    local died; died=$(adb logcat -d -b crash | grep -c "$extra_pkg" || true)
    direct_results+="$name: running=$([ -n "$pid" ] && echo yes || echo no), decoder log lines=$codec, stream host in log=$fetched, crash lines=$died | $top"$'\n'
  }
  try_direct hls  -a android.intent.action.VIEW -d "$STREAM_URL" -t application/vnd.apple.mpegurl --es title "Core test" --es android.intent.extra.TITLE "Core test"
  try_direct notype -a android.intent.action.VIEW -d "$STREAM_URL"
  try_direct extras -a android.intent.action.MAIN --es url "$STREAM_URL" --es uri "$STREAM_URL" --es stream "$STREAM_URL"
  printf '%s' "$direct_results" | tee -a "$OUT/direct.txt"
fi

summary "### Core Launcher on the Android TV emulator"
summary "Emulator run, not a TV: no HDMI inputs, no box hardware."
summary '```'; summary "$(cat "$OUT/device.txt")"; summary '```'
summary "Crashes in the crash log: $crashes"
[ -n "$extra_pkg" ] && summary "Extra APK \`$extra_pkg\` $extra_verdict."
if [ -n "$direct_results" ]; then
  summary "Link sent straight to \`$extra_pkg\`'s main screen (screenshots direct-*.png):"
  summary '```'; summary "$direct_results"; summary '```'
fi
summary "Apps answering Play with's links:"
summary '```'; summary "$(cat "$OUT/players.txt")"; summary '```'

[ "$crashes" -eq 0 ] || { echo "::error::$crashes crash(es) in the crash log"; failed=1; }
exit $failed
