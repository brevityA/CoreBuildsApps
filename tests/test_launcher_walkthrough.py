#!/usr/bin/env python3
"""
`launcher/tools/walkthrough.py`, without a device.

What this proves: the walk reads focus and rows from real output, presses OK
only on rows that open a page, says no to system prompts, refuses a real TV
unless told, and opens screens by names the launcher still has. What it does
not prove: that the launcher works. Only a walk does: the emulators job of
core-launcher-prototype-ci.yml runs one on Android 9 and 14.

Run: `python3 tests/test_launcher_walkthrough.py`
"""
from __future__ import annotations

import importlib.util
import re
import sys
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "launcher/tools/walkthrough.py"
CODE = ROOT / "launcher/app/src/main/java/tv/corebuilds/launcher"

spec = importlib.util.spec_from_file_location("walkthrough", TOOL)
walk = importlib.util.module_from_spec(spec)
sys.modules["walkthrough"] = walk  # dataclasses looks its module up
spec.loader.exec_module(walk)

DUMP = """
  ACTIVITY com.other/.Home 1111 pid=1
      android.widget.Button{aaaaaaa VFED..C.. .F....ID 0,0-10,10}
  ACTIVITY pkg/tv.corebuilds.launcher.LauncherActivity 2222 pid=2
      android.widget.LinearLayout{bbbbbbb VFE...C.. ........ 0,8-616,163}
      android.widget.LinearLayout{ccccccc VFE...C.. .F...... 0,171-616,326}
"""


def row(title: str, y0: int, y1: int, focused: bool = False, arrow: bool = False) -> str:
    texts = [title] + (["\u203a"] if arrow else [])
    inner = "".join(f'<node text="{t}" class="android.widget.TextView" focusable="false" focused="false" bounds="[1230,{y0}][1500,{y1}]" />' for t in texts)
    return (f'<node text="" class="android.widget.LinearLayout" focusable="true" focused="{str(focused).lower()}" '
            f'bounds="[1208,{y0}][1824,{y1}]">{inner}</node>')


def screen(*rows: str) -> str:
    home = '<node text="" class="android.view.View" focusable="true" focused="false" bounds="[40,300][500,500]" />'
    return ('junk<?xml version="1.0"?><hierarchy rotation="0"><node class="android.widget.FrameLayout" focusable="false" bounds="[0,0][1920,1080]">'
            + home + '<node class="android.widget.ScrollView" focusable="true" focused="false" bounds="[1208,247][1824,900]">'
            + "".join(rows) + "</node></node></hierarchy>UI hierchary dumped to: /dev/tty")


class WalkthroughTests(unittest.TestCase):
    def test_focus_is_read_from_core_only(self) -> None:
        self.assertEqual(walk.focused_view(DUMP, "pkg"), "ccccccc")
        self.assertIsNone(walk.focused_view(DUMP, "missing"))

    def test_a_closed_core_listed_first_is_passed_over(self) -> None:
        # Android 14 kept an old task of Core's: every screen was reported as having no focus.
        closed = "  ACTIVITY pkg/pkg.Main 1 pid=(not running)\n"
        self.assertEqual(walk.focused_view(closed + DUMP, "pkg"), "ccccccc")
        self.assertIsNone(walk.focused_view(closed, "pkg"))

    def test_rows_leave_out_the_list_home_and_cut_rows(self) -> None:
        rows = walk.panel_rows(screen(row("Cut off", 247, 260), row("Look", 270, 400, arrow=True),
                                      row("Clock", 410, 540, focused=True), row("Half", 850, 900)))
        self.assertEqual([(r.title, r.opens, r.focused) for r in rows], [("Look", True, False), ("Clock", False, True)])
        self.assertEqual(walk.panel_rows(screen(row("Look", 270, 400))), [], "no focus, no rows")
        self.assertEqual(walk.panel_rows("ERROR: could not get idle state."), [])

    def test_a_setting_that_steps_is_not_a_page(self) -> None:
        # Pressing OK on one changed it, and the Back after it left the page it was on.
        cycle = row("Run", 270, 400, focused=True, arrow=True).replace('<node text="\u203a"', '<node text="\u2039" bounds="[0,0][1,1]" /><node text="\u203a"')
        self.assertEqual([(r.title, r.opens) for r in walk.panel_rows(screen(cycle, row("Open", 410, 540, arrow=True)))],
                         [("Run", False), ("Open", True)])

    def test_a_page_may_start_with_the_name_of_its_row(self) -> None:
        with mock.patch.object(walk, "adb", return_value="Physical size: 1920x1080"):
            it = walk.ScreenWalk("emulator-1", "pkg", Path("."), 1)
        shown = [[walk.Row("Free memory", True, True, (1208, 270, 1824, 400))], [walk.Row("Free memory", False, True, (1208, 540, 1824, 727))]]
        with mock.patch.object(it, "read", side_effect=shown), mock.patch.object(it, "press"), mock.patch.object(it, "page") as page, \
                mock.patch.object(walk, "decline_permission", return_value=False):
            it.enter("System", ["Free memory"], 0, 0, 0)
        page.assert_called_once()
        self.assertEqual(it.problems, [])

    def test_the_front_window_is_found_on_android_9(self) -> None:
        # There the displays list has no focus line, and the windows list does.
        answers = {"displays": "Display: mDisplayId=0", "windows": "  mCurrentFocus=Window{1 u0 pkg/.Home}"}
        with mock.patch.object(walk, "adb", side_effect=lambda *a, **k: answers[a[-1]]):
            self.assertIn("pkg/", walk.front_window("emulator-1"))

    def test_off_screen(self) -> None:
        self.assertFalse(walk.off_screen(walk.Row("a", False, True, (1208, 270, 1824, 400)), 1920, 1080))
        self.assertTrue(walk.off_screen(walk.Row("a", False, True, (1208, 1000, 1824, 1100)), 1920, 1080))

    def test_prompts_are_refused(self) -> None:
        no = walk.refusal("Window{1 u0 com.android.permissioncontroller/.GrantPermissionsActivity}")
        self.assertRegex("Don\u2019t allow", no)
        self.assertNotRegex("Allow", no)
        no = walk.refusal("Window{1 u0 com.android.systemui/com.android.systemui.usb.UsbDebuggingActivity}")
        self.assertRegex("Cancel", no)
        self.assertNotRegex("Allow", no)
        self.assertIsNone(walk.refusal("Window{1 u0 pkg/tv.corebuilds.launcher.LauncherActivity}"))

    def test_only_rows_that_open_a_page_are_pressed(self) -> None:
        with mock.patch.object(walk, "adb", return_value="Physical size: 1920x1080"):
            it = walk.ScreenWalk("emulator-1", "pkg", Path("."), 1)
        rows = walk.panel_rows(screen(row("Look", 270, 400, focused=True, arrow=True), row("Animations", 410, 540),
                                      row("Apps", 550, 680, arrow=True)))
        focus = iter(["b", "c", "c"])
        entered = []
        with mock.patch.object(it, "focus", side_effect=["a", "c"]), mock.patch.object(it, "press", side_effect=lambda *_: next(focus)), \
                mock.patch.object(it, "note"), mock.patch.object(walk.time, "sleep"), \
                mock.patch.object(it, "enter", side_effect=lambda parent, titles, at, index, depth: entered.append(titles[index]) or index):
            it.page("Customise", 0, rows)
        self.assertEqual(entered, ["Apps", "Look"])
        self.assertEqual(it.problems, [])

    def test_a_row_down_cannot_reach_is_a_problem(self) -> None:
        with mock.patch.object(walk, "adb", return_value="Physical size: 1920x1080"):
            it = walk.ScreenWalk("emulator-1", "pkg", Path("."), 0)
        rows = walk.panel_rows(screen(row("Look", 270, 400, focused=True), row("Stuck", 410, 540)))
        with mock.patch.object(it, "focus", return_value="a"), mock.patch.object(it, "press", return_value="a"), mock.patch.object(it, "note"), \
                mock.patch.object(walk.time, "sleep"):
            it.page("Customise", 0, rows)
        self.assertEqual(it.problems, ["Customise: Down never reaches Stuck"])

    def walk_down(self, presses: list[str], late: list[str], then: list[str]) -> tuple[list[str], list[str]]:
        """Walks Look, Apps, More; gives the rows opened and the problems. [late] is the focus read again after a press that moved nothing."""
        with mock.patch.object(walk, "adb", return_value="Physical size: 1920x1080"):
            it = walk.ScreenWalk("emulator-1", "pkg", Path("."), 1)
        def at(title: str) -> str:
            return screen(*(row(t, y, y + 130, focused=t == title, arrow=t == "More") for t, y in (("Look", 270), ("Apps", 410), ("More", 550))))
        opened: list[str] = []
        with mock.patch.object(it, "focus", side_effect=["a", *late]), mock.patch.object(it, "press", side_effect=presses), \
                mock.patch.object(it, "read", side_effect=[walk.panel_rows(at(t)) for t in then]), \
                mock.patch.object(it, "note"), mock.patch.object(walk.time, "sleep"), \
                mock.patch.object(it, "enter", side_effect=lambda parent, titles, at, index, depth: opened.append(f"{titles[index]} {at - index}") or index):
            it.page("Customise", 0, walk.panel_rows(at("Look")))
        return opened, it.problems

    def test_a_page_redrawn_while_it_is_walked_does_not_count_a_row_twice(self) -> None:
        # Apps is drawn again (b, then b2): three new views for two rows, and More is reached a press later.
        self.assertEqual(self.walk_down(["b", "b2", "c", "c"], ["c"], ["More"]), (["More 0"], []))

    def test_a_late_press_is_not_the_end_of_the_page(self) -> None:
        self.assertEqual(self.walk_down(["a", "c", "c"], ["b", "c"], []), (["More 0"], []))

    def test_a_screen_behind_something_else_is_a_problem(self) -> None:
        prompt = "  mCurrentFocus=Window{1 u0 com.android.systemui/com.android.systemui.usb.UsbDebuggingActivity}\n"
        core = "  mCurrentFocus=Window{1 u0 pkg/tv.corebuilds.launcher.LauncherActivity}\n"
        recording = "  mCurrentFocus=null\n"  # scrcpy's own display
        for window, problems in ((prompt, 1), (core, 0), (recording + core, 0), (recording + prompt, 1), (recording, 1)):
            with mock.patch.object(walk, "adb", side_effect=lambda *a, **k: window if "window" in a else "Physical size: 1920x1080"), \
                    mock.patch.object(walk, "shot"):
                it = walk.ScreenWalk("emulator-1", "pkg", Path("."), 1)
                it.note("App switcher", "1 places reached")
            self.assertEqual(len(it.problems), problems, it.problems)

    def test_a_crash_is_seen_after_core_has_started_again(self) -> None:
        # Its new process has another number, and the line that says FATAL EXCEPTION names no app.
        crash = "E/AndroidRuntime( 1234): FATAL EXCEPTION: main\nE/AndroidRuntime( 1234): Process: {}, PID: 1234\n"
        self.assertTrue(walk.crash_in(crash.format("tv.core.beta"), "tv.core.beta"))
        self.assertFalse(walk.crash_in(crash.format("com.android.tv"), "tv.core.beta"))
        self.assertFalse(walk.crash_in(crash.format("tv.core.beta.keys"), "tv.core.beta"))
        self.assertTrue(walk.crash_in("E/ActivityManager(  536): ANR in tv.core.beta (tv.core.beta/.Home)\n", "tv.core.beta"))
        self.assertTrue(walk.crash_in("F/DEBUG   ( 9): pid: 7, tid: 7, name: main  >>> tv.core.beta <<<\n", "tv.core.beta"))
        self.assertFalse(walk.crash_in("I/ActivityManager(  536): Start proc 1234:tv.core.beta/u0a1\n", "tv.core.beta"))

    def test_the_emulator_check_matches_the_launcher(self) -> None:
        check = (ROOT / "launcher/tools/emulator_check.py").read_text(encoding="utf-8")
        limit = re.search(r"const val LIMIT = (\d+)", (CODE / "HomeEscape.kt").read_text(encoding="utf-8"))[1]
        self.assertIn(f"\nCRASHES = {limit}\n", check)
        self.assertTrue((CODE / "CoreKeysService.kt").is_file())
        self.assertIn('KEYS_SERVICE = "tv.corebuilds.launcher.CoreKeysService"', check)

    def test_the_emulator_check_refuses_a_real_tv(self) -> None:
        sys.path.insert(0, str(TOOL.parent))
        import emulator_check
        with mock.patch.object(walk, "adb", return_value=""), \
                mock.patch.object(sys, "argv", ["emulator_check.py", "--serial", "192.168.1.20:5555", "--core", "a", "--keys", "b"]):
            with self.assertRaisesRegex(SystemExit, "real device"):
                emulator_check.main()

    def test_a_real_tv_needs_a_flag(self) -> None:
        with mock.patch.object(walk, "adb", return_value=""), \
                mock.patch.object(sys, "argv", ["walkthrough.py", "--serial", "192.168.1.20:5555", "--screens"]):
            with self.assertRaisesRegex(SystemExit, "real device"):
                walk.main()

    def test_the_screens_it_opens_exist(self) -> None:
        code = "".join(p.read_text(encoding="utf-8") for p in CODE.glob("*.kt"))
        names = set(re.findall(r'"(OPEN_[A-Z]+)"', TOOL.read_text(encoding="utf-8")))
        self.assertEqual(len(names), 4)
        for name in sorted(names):
            self.assertIn(f'"tv.corebuilds.launcher.{name}"', code)


if __name__ == "__main__":
    unittest.main()
