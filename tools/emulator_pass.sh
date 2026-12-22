#!/usr/bin/env bash
# Icon pack emulator pass: install, discover, launch and pick, on a running
# Android TV emulator (or a TV you own), before a v* release.
#
#   ./gradlew :app:assembleBannersDebug :glyphs:assembleDebug
#   tools/emulator_pass.sh emulator-5560 [PLAY_PACK_APK]
#
# Use an emulator kept for the pack (the maintainers' is the `iconpack_tv`
# AVD): this script installs and UNINSTALLS tv.corebuilds.iconpack and its
# glyphs twin, so never point it at a TV whose pack settings you want to keep.
#
# What .github/workflows/device-check.yml proves on CI (installs, launchers
# can discover it, it launches, the home screen's count line matches the
# catalog) plus what that job never touches:
#   - the glyphs twin: discovery, its home screen and its counts;
#   - a launcher's single-icon pick sent to the twin opens the icon pack's
#     picker (FLAG_ACTIVITY_FORWARD_RESULT hand-off);
#   - with the icon pack missing, that pick opens the twin's own picker
#     (its glyph grid), D-pad down and OK choose a glyph and close it, and
#     Back closes it too;
#   - with PLAY_PACK_APK (the Google Play icon pack, tv.corebuilds.iconpack.play),
#     the twin falls back to it;
#   - no FATAL EXCEPTION or ANR from either package along the way.
#
# Prints PASS/FAIL per check and exits non-zero on the first failure.
set -eu

SERIAL="${1:?usage: tools/emulator_pass.sh SERIAL [PLAY_PACK_APK]}"
PLAY_APK="${2:-}"
export MSYS_NO_PATHCONV=1
ADB="${ADB:-adb}"
if ! command -v "$ADB" >/dev/null 2>&1 && [ -n "${LOCALAPPDATA:-}" ]; then
  ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
fi
adb_() { "$ADB" -s "$SERIAL" "$@"; }
sh_() { adb_ shell "$@" | tr -d '\r'; }

# pwd -W: Git Bash on Windows, where adb.exe cannot read /d/... paths.
ROOT="$(cd "$(dirname "$0")/.." && { pwd -W 2>/dev/null || pwd; })"
PACK=tv.corebuilds.iconpack
TWIN=tv.corebuilds.iconpack.glyphs
PLAY=tv.corebuilds.iconpack.play
PACK_APK="$ROOT/app/build/outputs/apk/banners/debug/app-banners-debug.apk"
TWIN_APK="$ROOT/glyphs/build/outputs/apk/debug/glyphs-debug.apk"
PICK=org.adw.launcher.icons.ACTION_PICK_ICON
OUT="${TMPDIR:-/tmp}/iconpack-pass"
mkdir -p "$OUT"

pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*"; exit 1; }

for f in "$PACK_APK" "$TWIN_APK"; do
  [ -f "$f" ] || fail "missing $f: run ./gradlew :app:assembleBannersDebug :glyphs:assembleDebug"
done
[ "$(sh_ getprop sys.boot_completed)" = 1 ] || fail "$SERIAL has not finished booting"

# The same count line device-check.yml derives: the format string filled with
# the catalog's icons and the bundled appfilter's components.
EXPECTED_LINE=$(cd "$ROOT" && python -c 'import json,re,pathlib; fmt=re.search(r"""name="pack_stats_fmt">([^<]+)<""",pathlib.Path("app/src/main/res/values/strings.xml").read_text(encoding="utf-8")).group(1); icons=len(json.load(open("tools/catalog.json",encoding="utf-8"))["icons"]); comps=pathlib.Path("app/src/main/assets/appfilter.xml").read_text(encoding="utf-8").count("component="); print(fmt.replace("%1$d",str(icons)).replace("%2$d",str(comps)))')

focus() { sh_ dumpsys window | grep -m1 mCurrentFocus | sed 's/.* u0 //; s/}$//'; }
ui_text() {
  adb_ shell uiautomator dump /sdcard/iconpack-ui.xml >/dev/null 2>&1 || true
  adb_ exec-out cat /sdcard/iconpack-ui.xml > "$OUT/ui.xml" 2>/dev/null || true
  grep -o 'text="[^"]*"' "$OUT/ui.xml" | sed 's/^text="//; s/"$//' || true
}
home() { adb_ shell input keyevent HOME; sleep 1; }
crashes() {
  adb_ logcat -d -b crash 2>/dev/null | grep -E "$PACK|$TWIN" || true
  adb_ logcat -d -s ActivityManager:E 2>/dev/null | grep -E "ANR in ($PACK|$TWIN)" || true
}
discovered() {
  local pkg="$1" dump action
  dump=$(sh_ dumpsys package "$pkg")
  # Filters launchers scan for. (Projectivy's APPLY_ICONPACK is not one: the
  # pack sends it, from its <queries>, so the twin rightly lacks it.)
  for action in org.adw.launcher.THEMES com.novalauncher.THEME \
                com.spocky.projengmenu.icons.ACTION_PICK_ICON $PICK; do
    echo "$dump" | grep -q "$action" || fail "$pkg does not declare $action"
  done
  pass "$pkg declares the launcher discovery and pick actions"
}
pick_via() {
  # A launcher's pick, as Projectivy and Core send it. `am start` has no
  # caller waiting on a result; what is checked is where it lands.
  sh_ am start -W -a "$PICK" -p "$1" >/dev/null 2>&1 || true
  sleep 3
}

adb_ logcat -c
adb_ uninstall "$PACK" >/dev/null 2>&1 || true
adb_ uninstall "$TWIN" >/dev/null 2>&1 || true
adb_ uninstall "$PLAY" >/dev/null 2>&1 || true

echo "== Icon pack"
adb_ install -r "$PACK_APK" >/dev/null || fail "install $PACK_APK"
sh_ pm list packages | grep -qx "package:$PACK" || fail "$PACK not installed"
pass "$PACK installs ($(sh_ dumpsys package $PACK | grep -m1 versionName | sed 's/ *versionName=//'))"
discovered "$PACK"
sh_ am start -W -n "$PACK/.MainActivity" | grep -q "Status: ok" || fail "$PACK/.MainActivity did not start"
sleep 3
ui_text | grep -qxF "$EXPECTED_LINE" || { ui_text | sort -u; fail "home screen does not read '$EXPECTED_LINE'"; }
pass "home screen reads '$EXPECTED_LINE'"
home
pick_via "$PACK"
case "$(focus)" in "$PACK/"*) pass "a pick sent to the pack opens its picker ($(focus))" ;; *) fail "pick to $PACK landed on $(focus)" ;; esac
home

echo "== Glyphs twin"
adb_ install -r "$TWIN_APK" >/dev/null || fail "install $TWIN_APK"
discovered "$TWIN"
sh_ am start -W -n "$TWIN/.GlyphsHomeActivity" | grep -q "Status: ok" || fail "$TWIN home did not start"
sleep 2
TEXT=$(ui_text)
echo "$TEXT" | grep -q "^Core Builds Glyphs Pack$" || fail "twin home has no title"
echo "$TEXT" | grep -qE "^[0-9]+ icons · [0-9]+ components$" || fail "twin home shows no counts"
pass "twin home: $(echo "$TEXT" | grep -E '^[0-9]+ icons')"
home
pick_via "$TWIN"
case "$(focus)" in "$PACK/"*) pass "a pick sent to the twin opens the icon pack's picker" ;; *) fail "pick via $TWIN landed on $(focus)" ;; esac
home

echo "== Twin without its icon pack"
adb_ uninstall "$PACK" >/dev/null || fail "uninstall $PACK"
pick_via "$TWIN"
case "$(focus)" in "$TWIN/"*GlyphsPickerActivity) ;; *) fail "pick with no icon pack landed on $(focus)" ;; esac
TEXT=$(ui_text)
echo "$TEXT" | grep -q "^Choose a glyph$" || fail "twin picker has no title"
GLYPHS=$(echo "$TEXT" | grep -E "^[0-9]+ glyphs$" || true)
[ -n "$GLYPHS" ] && [ "${GLYPHS%% *}" -gt 0 ] || fail "twin picker shows no glyph count"
pass "a pick with no icon pack opens the twin's own picker ($GLYPHS)"
# Focus starts on the All section; Down enters the grid, OK chooses.
adb_ shell input keyevent DPAD_DOWN; sleep 1
adb_ shell input keyevent DPAD_CENTER; sleep 2
case "$(focus)" in *GlyphsPickerActivity) fail "choosing a glyph left the picker open" ;; esac
pass "choosing a glyph closes the picker"
pick_via "$TWIN"
adb_ shell input keyevent BACK; sleep 2
case "$(focus)" in *GlyphsPickerActivity) fail "Back left the picker open" ;; esac
pass "Back closes the picker"
home

if [ -n "$PLAY_APK" ]; then
  echo "== Twin beside the Google Play icon pack"
  adb_ install -r "$PLAY_APK" >/dev/null || fail "install $PLAY_APK"
  pick_via "$TWIN"
  case "$(focus)" in "$PLAY/"*) pass "a pick falls back to $PLAY" ;; *) fail "pick beside $PLAY landed on $(focus)" ;; esac
  home
  adb_ uninstall "$PLAY" >/dev/null || true
else
  echo "SKIP  Play fallback (no PLAY_PACK_APK given)"
fi

CRASH=$(crashes)
[ -z "$CRASH" ] || { echo "$CRASH"; fail "crash or ANR from the pack or its twin"; }
pass "no crash or ANR from $PACK or $TWIN"
echo "Emulator pass OK on $SERIAL"
