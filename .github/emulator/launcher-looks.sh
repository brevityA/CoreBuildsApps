# Sourced by launcher-probe.sh once Home is up, with LAUNCHER, activity, OUT and shot().
# Screenshots Behind icons and Card opacity across the four layouts, then the Artwork
# pages: every app, the apps the pack misses, copying art from a pack, putting it back.
# Settings are written straight into the debug build's preferences (run-as), so this
# needs a launcher CI run's debug APK; the beta is not debuggable and is skipped.
# Panels are opened the way a rebuild of Home reopens them: Customise plus a route.

prefs=shared_prefs/launcher_private_preferences.xml
if ! adb shell run-as "$LAUNCHER" true > /dev/null 2>&1; then
  echo "looks: $LAUNCHER is not debuggable, skipped" | tee "$OUT/looks.txt"
  return 0
fi
: > "$OUT/looks.txt"
note() { echo "$*" | tee -a "$OUT/looks.txt"; }

set_prefs() {  # key=type:value ...; restarts Core cold with them
  adb shell am force-stop "$LAUNCHER"
  adb exec-out run-as "$LAUNCHER" cat "$prefs" > "$OUT/prefs.xml" 2>/dev/null || : > "$OUT/prefs.xml"
  python3 .github/emulator/setprefs.py "$OUT/prefs.xml" "$@" >> "$OUT/looks.txt"
  adb push "$OUT/prefs.xml" /data/local/tmp/core-prefs.xml > /dev/null
  adb shell "cat /data/local/tmp/core-prefs.xml | run-as $LAUNCHER sh -c 'cat > $prefs'"
  adb shell am start -W -n "$activity" > /dev/null 2>&1
  sleep 14
}

route() {  # screenshot name, item path, page titles (comma separated): Customise opened down that path
  local name="$1" path="$2" titles="$3"
  adb shell am start -n "$activity" --ez tv.corebuilds.launcher.OPEN_CUSTOMISE true \
    --eia tv.corebuilds.launcher.PANEL_PATH "$path" --esa tv.corebuilds.launcher.PANEL_TITLES "'$titles'" > /dev/null 2>&1
  sleep 4
  shot "$name"
  note "$name: route $path ($titles)"
}

key() { adb shell input keyevent "$1"; sleep "${2:-2}"; }

# Behind icons and Card opacity. Rows first: the Core Builds banners pack is in use,
# and its banners are mostly clear, so Glass and Transparent should show through.
for plate in SOLID GLASS NONE; do
  set_prefs home_layout=string:ROWS icon_plate=string:$plate card_opacity=int:100
  shot "looks-rows-$plate"
done
for layout in CONTROL_ROOM NOW_LINE HIVE; do
  for plate in SOLID NONE; do
    set_prefs home_layout=string:$layout icon_plate=string:$plate card_opacity=int:50
    shot "looks-$layout-$plate-50"
  done
done
set_prefs home_layout=string:HIVE icon_plate=string:GLASS card_opacity=int:100
shot "looks-HIVE-GLASS-100"

# Artwork. Item paths assume both packs are installed: Artwork lists the two packs,
# App artwork, then Every app (3), Not in the pack (4), Copy art (5). Apps lists
# Artwork at 7 and Custom artwork at 8. A title that does not match stops the walk.
set_prefs home_layout=string:ROWS icon_plate=string:SOLID card_opacity=int:100
route artwork-1-page '3,7,3' 'Home screen,Apps,Artwork'
route artwork-2-every-app '3,7,3,0' 'Home screen,Apps,Artwork,Artwork for each app'
key KEYCODE_DPAD_CENTER 3; shot artwork-3-picker
key KEYCODE_DPAD_CENTER 1; shot artwork-4-after-default
route artwork-5-not-in '3,7,4,0' 'Home screen,Apps,Artwork,Not in Core Builds banners'
route artwork-6-copy '3,7,5,0' 'Home screen,Apps,Artwork,Copy art from a pack'
key KEYCODE_DPAD_CENTER 2; shot artwork-7-copied
sleep 5; shot artwork-8-home-after-copy
route artwork-9-custom '3,8,0' 'Home screen,Apps,Custom artwork'
key KEYCODE_DPAD_CENTER 2; shot artwork-10-put-back-confirm
key KEYCODE_BACK 2
note "custom art after copy: $(adb exec-out run-as "$LAUNCHER" cat "$prefs" | grep -o 'name="custom_art"[^<]*' | head -c 400)"
