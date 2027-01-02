#!/usr/bin/env python3
"""
`tools/core_eq_walk.py`, without a device.

What this proves: the tool reads focus, the pairing code and the TV's stored
choice from real output, refuses a real device unless told, and names screens
and views that still exist, so a rename breaks here and not in front of an
emulator. What it does not prove: that the app works. Only a walk does that,
and CI has no emulators.

Run: `python3 tests/test_core_eq_walk.py`
"""
from __future__ import annotations

import importlib.util
import re
import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools/core_eq_walk.py"
MAIN = ROOT / "coreeq/app/src/main"

spec = importlib.util.spec_from_file_location("core_eq_walk", TOOL)
walk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(walk)

DUMP = """
  ACTIVITY com.other/.Main 1111 pid=1
      android.widget.Button{aaaaaaa VFED..C.. .F...... 0,0-10,10 #1}
  ACTIVITY tv.corebuilds.eq.debug/tv.corebuilds.eq.MainActivity 2222 pid=2
      android.widget.LinearLayout{bbbbbbb V.E...... ......ID 0,0-960,540}
      android.widget.Button{ccccccc VFED..C.. .F....ID 32,40-400,90 #7f0a app:id/start}
"""


def modes(mode: str | None = None, kind: str | None = None) -> str:
    rows = ['<string name="selected_mode">everyday</string>',
            '<string name="app_type_rules">{&quot;some.app&quot;:&quot;news&quot;}</string>']
    if mode:
        rows.append(f'<string name="manual_override_mode">{mode}</string>')
    if kind:
        rows.append(f'<string name="manual_override_type">{kind}</string>')
    return "\n".join(rows)


class WalkTests(unittest.TestCase):
    def test_focus_is_read_from_core_eq_only(self) -> None:
        self.assertEqual(walk.focused(DUMP), "android.widget.Button{ccccccc 32,40-400,90")
        self.assertIsNone(walk.focused(DUMP.replace("VFED..C.. .F....ID", "VFED..C.. ......ID")))

    def test_pairing_details(self) -> None:
        shown = "b747 897f 8b00 3f35\n0cee 5ecb cb61 6ff2"
        self.assertEqual(walk.pairing_details(["Phone", "Port: 29517", shown]),
                         ("29517", "b747897f8b003f350cee5ecbcb616ff2"))
        self.assertEqual(walk.pairing_details(["Phone"]), (None, None))

    def test_stored_choice(self) -> None:
        for mode, kind, want in [("movie_tv", "movie", "movie"), ("gaming", "gaming", "gaming"),
                                 ("everyday", "music", "music"), ("everyday", "news", "news"),
                                 ("everyday", "general", "everyday"), (None, None, "everyday")]:
            with self.subTest(mode=mode, kind=kind):
                self.assertEqual(walk.stored_choice(modes(mode, kind), ""), want)

    def test_a_real_device_needs_a_flag(self) -> None:
        done = subprocess.run([sys.executable, str(TOOL), "--tv", "192.168.1.20:5555", "--adb", "no-such-adb"],
                              capture_output=True, text=True)
        self.assertEqual(done.returncode, 2)
        self.assertIn("emulators only", done.stderr)

    def test_every_view_it_looks_for_exists(self) -> None:
        source = TOOL.read_text(encoding="utf-8")
        ids = (MAIN / "res/values/ids.xml").read_text(encoding="utf-8")
        code = (MAIN / "kotlin/tv/corebuilds/eq/companion/PhoneCompanionActivity.kt").read_text(encoding="utf-8")
        wanted = set(re.findall(r'"(phone_[a-z_]+)"', source))
        wanted |= {f"phone_mode_{chip}" for chip in ("music", "news", "gaming", "movie", "everyday")}
        self.assertGreater(len(wanted), 10)
        for name in sorted(wanted):
            with self.subTest(name=name):
                self.assertIn(f'name="{name}"', ids)
                self.assertIn(f"R.id.{name}", code)

    def test_the_words_and_files_it_reads_exist(self) -> None:
        strings = "".join((MAIN / "res/values" / f).read_text(encoding="utf-8")
                          for f in ("strings.xml", "strings_phone.xml"))
        for name in walk.RAIL + ["What this TV supports", "Set-up check"]:
            with self.subTest(name=name):
                self.assertIn(f">{name}<", strings)
        self.assertRegex(strings, r">Port: %")
        self.assertRegex(strings, r">Connected to %")
        kotlin = "".join(p.read_text(encoding="utf-8") for p in (MAIN / "kotlin").rglob("*.kt"))
        for name in ("core_eq_modes", "core_eq_content_type", "core_eq_profiles", "active_profile_id",
                     "correction_enabled", "manual_override_mode", "manual_override_type"):
            with self.subTest(name=name):
                self.assertIn(f'"{name}"', kotlin)


if __name__ == "__main__":
    unittest.main()
