#!/usr/bin/env python3
"""Drive the same D-pad walkthrough of Core on any device and write a report.

One path, the same on the emulator and on a real TV, so screenshots and
numbers line up:

    python tools/walkthrough.py --serial emulator-5556 --fresh
    python tools/walkthrough.py --serial 192.168.50.236:5555 --device-ok

--fresh clears Core's data first and walks first-run setup; it is refused on
anything but an emulator. On a real TV the script never clears data and never
force-stops Core: it brings Core to the front with the Home intent, walks Home
and Customise, and goes back Home. Pass --device-ok only when the TV is free
(no one using the remote), because the key presses move focus on screen.

    python tools/walkthrough.py --serial emulator-5556 --screens

--screens checks instead of only photographing: it opens the app switcher, the
live guide, Status and every Customise page, walks each list with the real
Down key, and fails when nothing has focus, a row on screen cannot be reached
or sits off the edge, a page does not open, or Back loses your place. It only
presses OK on rows that open a page (they end in an arrow), so it changes no
setting. --depth 2 also opens the pages inside those pages.

--scrcpy PATH (or scrcpy on PATH) records a video of an emulator run.

Output (default: walkthrough-out/<serial>-<time>/): one PNG per step,
report.md with frame timings (dumpsys gfxinfo) and every error line Core
logged during the run. Exit code 1 if Core crashed, logged an ANR, or
--screens found a problem.
"""
from __future__ import annotations

import argparse
import dataclasses
import datetime as dt
import os
import pathlib
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

DEFAULT_PACKAGE = "tv.corebuilds.launcher.prototype.beta"
ACTIVITY = "tv.corebuilds.launcher.LauncherActivity"

# (step name, keys to press, seconds to wait after). Keys are adb keyevent names.
# Setup as of 0.13.0, 12 steps: welcome, Simple or full, Make it yours' four questions, look, layout, who
# watches, extras, freeing memory, the tour. A question's answer moves on by itself; the
# other pages' Next sits under their list, and Down past the end stays on it.
DOWN_TO_NEXT = ["DPAD_DOWN"] * 12
# The last answer on each Make it yours question is "Keep as it is": the defaults stay.
KEEP = ["DPAD_DOWN"] * 8 + ["DPAD_CENTER"]
SETUP_STEPS = [
    ("setup-welcome", [], 0),
    # Full, the first answer: Simple skips the four questions, look, layout and who watches.
    ("setup-how-much", ["DPAD_CENTER"], 2),
    ("setup-tv-for", ["DPAD_CENTER"], 2),
    ("setup-busy", KEEP, 2),
    ("setup-motion", KEEP, 2),
    ("setup-behind", KEEP, 2),
    ("setup-look", KEEP, 2),
    ("setup-layout", DOWN_TO_NEXT + ["DPAD_CENTER"], 2),
    ("setup-profiles", DOWN_TO_NEXT + ["DPAD_CENTER"], 2),
    # "Just me", the first answer: "A few of us" asks for names with the keyboard.
    ("setup-extras", ["DPAD_CENTER"], 2),
    ("setup-memory", DOWN_TO_NEXT + ["DPAD_CENTER"], 2),
    ("setup-tour", DOWN_TO_NEXT + ["DPAD_CENTER"], 2),
    # With no favourites the tour's focus starts on "Choose favourite apps", which opens the picker.
    ("favourites-picker", ["DPAD_CENTER"], 4),
    ("home-first", ["DPAD_CENTER", "DPAD_DOWN", "DPAD_DOWN", "DPAD_CENTER", "BACK"], 3),
]
# Home on Control Room (new installs), its banner sources, then Down, which stays on the layout.
HOME_STEPS = [
    ("home-top", [], 0),
    ("home-cut", ["DPAD_RIGHT"] * 2, 1),
    ("home-down-stays", ["DPAD_DOWN"], 2),
    ("home-down-again", ["DPAD_DOWN"], 1),
    ("home-right", ["DPAD_RIGHT"] * 3, 1),
    ("home-up", ["DPAD_UP"] * 6, 2),
    ("home-rows-again", ["DPAD_DOWN"], 2),
    ("home-back-to-layout", ["BACK"], 2),
    # Up through the Preview column to the top bar's last button, Customise.
    ("customise", ["DPAD_UP"] * 5 + ["DPAD_CENTER"], 2),
    ("customise-down", ["DPAD_DOWN"] * 3, 1),
    ("home-after-back", ["BACK", "BACK"], 2),
]
# Brief log lines read "E/Tag(  pid): message"; errors, fatals and a few known troublemakers.
# Lines every debuggable build logs at start, not Core faults.
KNOWN_NOISE = ("Not starting debugger since process cannot load the jdwp agent",)
ERROR_PATTERNS = re.compile(r"(^[EF]/|FATAL EXCEPTION|ANR in|CursorWindow|Exception)")


def adb(serial: str, *args: str, binary: bool = False, check: bool = True, timeout: int = 60):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, timeout=timeout)
    if check and out.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} failed: {out.stderr.decode(errors='replace').strip()}")
    return out.stdout if binary else out.stdout.decode(errors="replace")


def is_emulator(serial: str) -> bool:
    return serial.startswith("emulator-") or adb(serial, "shell", "getprop", "ro.kernel.qemu", check=False).strip() == "1"


def front_window(serial: str) -> str:
    """The window that gets the keys. scrcpy adds a display of its own, whose focus is null: that one is skipped."""
    # Android 9 names it in the list of windows, later versions with the displays.
    for part in ("displays", "windows"):
        dump = adb(serial, "shell", "dumpsys", "window", part, check=False)
        for window in re.findall(r"mCurrentFocus=(.*)", dump):
            if not window.startswith("null"):
                return window
    return "nothing"


def refusal(window: str) -> str | None:
    """How to say no to the system prompt in this window, or None when it is not one."""
    if "permissioncontroller" in window:
        return "Don(?:\u2019|&apos;|')t allow"
    if "UsbDebuggingActivity" in window or "WifiDebuggingActivity" in window:
        return "(?i:cancel)"  # Core's app switcher asks to pair with the TV's own adb
    return None


def decline_permission(serial: str) -> bool:
    """A system prompt in front gets "Don't allow" or Cancel, never Allow: the walkthrough grants nothing."""
    prompt = refusal(front_window(serial))
    if prompt is None:
        return False
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/core-walk.xml", check=False)
    xml = adb(serial, "shell", "cat", "/sdcard/core-walk.xml", check=False)
    m = re.search(rf'text="{prompt}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        raise SystemExit("a permission prompt is in front and its refuse button was not found: stopping rather than pressing keys at it")
    x1, y1, x2, y2 = map(int, m.groups())
    adb(serial, "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(1)
    # A tap puts Android in touch mode, where most views cannot hold focus; a remote key ends it, as on a TV.
    adb(serial, "shell", "input", "keyevent", "DPAD_UP")
    time.sleep(1)
    return True


def keys(serial: str, names: list[str]) -> None:
    # One keyevent per call, spaced: TV apps drop presses that arrive in a burst.
    for name in names:
        adb(serial, "shell", "input", "keyevent", name)
        time.sleep(0.45)


def shot(serial: str, path: pathlib.Path) -> None:
    path.write_bytes(adb(serial, "exec-out", "screencap", "-p", binary=True))


def core_pid(serial: str, package: str) -> str:
    return adb(serial, "shell", "pidof", package, check=False).strip().split(" ")[0]


def crash_in(log: str, package: str) -> bool:
    """Core crashed, froze or died in native code. By name: Android starts it again under another process number."""
    p = re.escape(package)
    return re.search(rf"Process: {p}[,\s]|ANR in {p}[\s(]|ANR in {p}$|>>> {p} <<<", log, re.M) is not None


def gfx(serial: str, package: str) -> dict[str, str]:
    text = adb(serial, "shell", "dumpsys", "gfxinfo", package, check=False)
    found = {}
    for label in ("Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile"):
        m = re.search(rf"{re.escape(label)}: ([^\n]+)", text)
        if m:
            found[label] = m.group(1).strip()
    return found


# ---------------------------------------------------------------- --screens

@dataclasses.dataclass(frozen=True)
class Row:
    title: str
    opens: bool  # ends in an arrow: OK opens a page and changes nothing
    focused: bool
    box: tuple[int, int, int, int]


def focused_view(dump: str, package: str) -> str | None:
    """From `dumpsys activity <Core's activity>` (every app's takes seconds when one is slow to answer): Core's focused view. The second group of flags starts P (pressed), F (focused)."""
    for part in dump.split("  ACTIVITY ")[1:]:
        if part.startswith(package + "/"):
            # Android can list a second, closed Core first ("pid=(not running)"): it has no views to read.
            hits = re.findall(r"\S+\{(\w+) [A-Za-z.]{9} \.F", part)
            if hits:
                return hits[-1]
    return None


def box_of(node: ET.Element) -> tuple[int, int, int, int]:
    x0, y0, x1, y1 = map(int, re.findall(r"-?\d+", node.get("bounds", "[0,0][0,0]")))
    return x0, y0, x1, y1


def panel_rows(xml: str) -> list[Row]:
    """The rows of the panel that has focus, top to bottom: focusable views as wide as the focused one.

    A row cut by the edge of its list is left out unless it has focus: its name may be the part cut off.
    """
    end = xml.rfind("</hierarchy>")
    if end < 0:
        return []
    root = ET.fromstring(xml[xml.index("<hierarchy"):end + 12])
    parents = {child: parent for parent in root.iter("node") for child in parent}
    nodes = [n for n in root.iter("node") if n.get("focusable") == "true"]
    held = next((n for n in nodes if n.get("focused") == "true"), None)
    if held is None:
        return []
    left, _, right, _ = box_of(held)
    scroll = parents.get(held)
    while scroll is not None and "ScrollView" not in scroll.get("class", ""):
        scroll = parents.get(scroll)
    top, bottom = (box_of(scroll)[1], box_of(scroll)[3]) if scroll is not None else (-1, 1 << 30)
    rows = []
    for n in nodes:
        box = box_of(n)
        if abs(box[0] - left) > 24 or abs(box[2] - right) > 24:
            continue  # Home behind the panel
        if any(c is not n and c.get("focusable") == "true" for c in n.iter("node")):
            continue  # the list itself
        if n is not held and (box[1] <= top or box[3] >= bottom):
            continue
        words = [c.get("text", "") for c in n.iter("node") if c.get("text")]
        title = next((w for w in words if w != "›"), n.get("content-desc", ""))
        # ‹ value › is a setting that OK steps on: it opens nothing.
        rows.append(Row(title, "›" in words and "‹" not in words, n is held, box))
    return sorted(rows, key=lambda row: row.box[1])


def off_screen(row: Row, width: int, height: int) -> bool:
    x0, y0, x1, y1 = row.box
    return x0 < 0 or y0 < 0 or x1 > width or y1 > height or x1 - x0 < 20 or y1 - y0 < 20


class ScreenWalk:
    def __init__(self, serial: str, package: str, out: pathlib.Path, depth: int, only: str = ""):
        self.only = only.lower()
        self.serial, self.package, self.out, self.depth = serial, package, out, depth
        self.problems: list[str] = []
        self.rows: list[tuple[int, str, str, str]] = []
        size = re.findall(r"(\d+)x(\d+)", adb(serial, "shell", "wm", "size"))[-1]
        self.width, self.height = int(size[0]), int(size[1])

    def focus(self) -> str | None:
        return focused_view(adb(self.serial, "shell", "dumpsys", "activity", f"{self.package}/{ACTIVITY}", check=False), self.package)

    def press(self, key: str, wait: float = 0.15) -> str | None:
        """One key, then what has focus. One round trip, so a long list is quick."""
        return focused_view(adb(self.serial, "shell", f"input keyevent {key}; sleep {wait}; dumpsys activity {self.package}/{ACTIVITY}", check=False), self.package)

    def settle(self) -> str | None:
        """The focus once a screen is up; a busy PC draws it late."""
        until = time.monotonic() + 4
        while time.monotonic() < until:
            now = self.focus()
            if now:
                return now
            time.sleep(0.3)
        return None

    def read(self) -> list[Row]:
        for _ in range(3):  # uiautomator gives up while something is still moving
            rows = panel_rows(adb(self.serial, "exec-out", "uiautomator", "dump", "/dev/tty", check=False))
            if rows:
                return rows
            time.sleep(0.5)
        return []

    def note(self, name: str, reached: str) -> None:
        window = front_window(self.serial)
        if self.package + "/" not in window:
            self.problems.append(f"{name}: not checked, something else is in front: {window.strip()}")
        png = f"{len(self.rows) + 1:02d}-{re.sub(r'[^a-z0-9]+', '-', name.lower()).strip('-')[:60]}.png"
        shot(self.serial, self.out / png)
        self.rows.append((len(self.rows) + 1, name, reached, png))
        print(f"{name}: {reached}", flush=True)

    def open(self, extra: str | None) -> None:
        more = ["--ez", f"tv.corebuilds.launcher.{extra}", "true"] if extra else []
        adb(self.serial, "shell", "am", "start", "-W", "-n", f"{self.package}/{ACTIVITY}", *more)
        time.sleep(1.5)

    def other(self, name: str, extra: str) -> None:
        self.open(extra)
        waited = False
        for _ in range(4):
            first = self.settle()
            seen = {first} | {self.press(key) for key in ["DPAD_DOWN"] * 3 + ["DPAD_RIGHT"] * 2 + ["DPAD_LEFT"] * 2 + ["DPAD_UP"] * 3}
            # A prompt can follow the screen that asks for it by seconds; what was read behind it does not count.
            if decline_permission(self.serial):
                time.sleep(1)
            elif len(seen) == 1 and not waited:
                # Perhaps still loading: the app switcher gives the TV 30 seconds to answer.
                waited = True
                until = time.monotonic() + 35
                while time.monotonic() < until and self.focus() == first and not decline_permission(self.serial):
                    time.sleep(0.5)
            else:
                break
        if first is None:
            self.problems.append(f"{name}: nothing has focus when it opens")
        if None in seen and first is not None:
            self.problems.append(f"{name}: the focus disappeared")
        self.note(name, f"{len(seen - {None})} places reached")
        self.press("BACK", 1)
        if self.settle() is None:
            self.problems.append(f"{name}: nothing has focus on Home after Back")

    def page(self, name: str, depth: int, rows: list[Row] | None = None) -> None:
        """Walk one Customise page from its first row to its last, then open the pages in it."""
        rows = rows or self.read()
        reached: list[Row] = []
        shown: dict[str, Row] = {}
        holds = self.focus()
        while len(reached) < 100:
            at = next((i for i, row in enumerate(rows) if row.focused), None)
            if at is None:
                self.problems.append(f"{name}: nothing has focus {'after ' + reached[-1].title if reached else 'when it opens'}")
                break
            shown.update({row.title: row for row in rows})
            if off_screen(rows[at], self.width, self.height):
                self.problems.append(f"{name}: {rows[at].title} is off the edge of the screen")
            # Core redraws a page when its apps finish loading: the row in focus is then a new view, which
            # the loop below took for the next row. What is on screen says which row it is.
            if not reached or reached[-1].title != rows[at].title:
                reached.append(rows[at])
            # The rows below are on screen already: step through them on focus alone, and look again past the last.
            below = rows[at + 1:]
            ended = False
            for row in [*below, None]:
                now = self.press("DPAD_DOWN")
                if now == holds:
                    time.sleep(0.6)  # a busy emulator moves the focus late: the end of a page looks the same
                    now = self.focus()
                if now is None or now == holds:
                    ended = True
                    break
                holds = now
                if row is not None:
                    reached.append(row)
            if ended:
                if now is None:
                    self.problems.append(f"{name}: the focus disappeared after {reached[-1].title}")
                break
            rows = self.read()
        titles = [row.title for row in reached]
        for missed in [t for t in shown if t and t not in titles]:
            self.problems.append(f"{name}: Down never reaches {missed}")
        self.note(name, f"{len(reached)} rows")
        # At the last depth, still the rest of this page.
        last = depth >= self.depth
        at = len(reached) - 1
        # Bottom to top: focus is at the end already, and each Back should leave it where it was.
        for index in range(len(reached) - 1, -1, -1):
            if reached[index].opens and (not last or titles[index] == "More"):
                at = self.enter(name, titles, at, index, depth)

    def enter(self, parent: str, titles: list[str], at: int, index: int, depth: int) -> int:
        """Open row [index] from row [at] and walk it. Returns the row focus should be on after Back."""
        title = titles[index]
        for _ in range(abs(index - at)):
            self.press("DPAD_UP" if index < at else "DPAD_DOWN", 0.05)
        before = self.read()
        held = next((row.title for row in before if row.focused), None)
        if held != title:
            self.problems.append(f"{parent}: expected to be on {title}, but focus is on {held or 'nothing'}: Back lost the place")
            if held not in titles:
                return at
            return titles.index(held)
        self.press("DPAD_CENTER", 0.8)
        if decline_permission(self.serial):
            time.sleep(1)
        rows = self.read()
        # Whole rows, not titles: a page can start with a switch named like the row that opened it.
        if rows == before:
            self.problems.append(f"{parent}: OK on {title} opened nothing")
            return index
        # More is the rest of the page it is on, so the pages in it are no deeper than the ones beside it.
        self.page(f"{parent} / {title}", depth if title == "More" else depth + 1, rows)
        self.press("BACK", 0.8)
        return index

    def run(self) -> None:
        self.open(None)
        if self.settle() is None:
            self.problems.append("Home: nothing has focus")
        self.note("Home", "open")
        for name, extra in (("App switcher", "OPEN_SWITCHER"), ("Live guide", "OPEN_LIVE"), ("Status", "OPEN_STATUS")):
            if self.only in name.lower():
                self.other(name, extra)
        if self.only not in "customise":
            return
        self.open("OPEN_CUSTOMISE")
        self.page("Customise", 0)
        self.press("BACK", 1)
        if self.settle() is None:
            self.problems.append("Home: nothing has focus after Customise closes")


def record(scrcpy: str | None, serial: str, path: pathlib.Path) -> subprocess.Popen | None:
    """scrcpy without a window: it never takes the mouse or the keyboard."""
    if not scrcpy:
        return None
    return subprocess.Popen(
        [scrcpy, "-s", serial, "--no-window", "--no-audio", "--no-control", "--max-fps=30", "--time-limit=1800", f"--record={path}"],
        env={**os.environ, "ADB": shutil.which("adb") or "adb"}, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def stop_recording(process: subprocess.Popen | None, serial: str) -> None:
    """End scrcpy's helper on the device: scrcpy then closes the video properly, which killing it would not."""
    if process and process.poll() is None:
        adb(serial, "shell", "pkill", "-f", "com.genymobile.scrcpy.Server", check=False)
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.terminate()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", default=DEFAULT_PACKAGE)
    ap.add_argument("--apk", help="install this APK first (emulators only)")
    ap.add_argument("--fresh", action="store_true", help="clear Core's data and walk first-run setup (emulators only)")
    ap.add_argument("--device-ok", action="store_true", help="allow a real TV; only when no one is using it")
    ap.add_argument("--out", type=pathlib.Path, default=pathlib.Path("walkthrough-out"))
    ap.add_argument("--screens", action="store_true", help="check focus on every screen instead of the fixed path")
    ap.add_argument("--depth", type=int, default=1, help="with --screens: how many pages deep to go into Customise")
    ap.add_argument("--only", default="", help="with --screens: just the screen with this in its name, such as switcher")
    ap.add_argument("--scrcpy", default=shutil.which("scrcpy"), help="record emulator runs with this scrcpy")
    a = ap.parse_args()

    emu = is_emulator(a.serial)
    if not emu and not a.device_ok:
        raise SystemExit(f"{a.serial} is a real device: pass --device-ok when it is free")
    if not emu and (a.fresh or a.apk):
        raise SystemExit("--fresh and --apk are for emulators only: a real TV keeps its data and its build")

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    out = a.out / f"{a.serial.replace(':', '_')}-{stamp}"
    out.mkdir(parents=True)

    model = adb(a.serial, "shell", "getprop", "ro.product.model").strip()
    size = adb(a.serial, "shell", "wm", "size").strip().replace("\n", "; ")
    if a.apk:
        adb(a.serial, "install", "-r", a.apk, timeout=300)
    version = re.search(r"versionName=(\S+)", adb(a.serial, "shell", "dumpsys", "package", a.package, check=False))
    adb(a.serial, "logcat", "-c", check=False)

    start_line = ""
    steps = list(HOME_STEPS)
    if a.fresh:
        adb(a.serial, "shell", "pm", "clear", a.package)
        start = adb(a.serial, "shell", "am", "start", "-W", "-n", f"{a.package}/{ACTIVITY}")
        start_line = " ".join(l.strip() for l in start.splitlines() if "TotalTime" in l or "WaitTime" in l)
        time.sleep(8)
        steps = SETUP_STEPS + HOME_STEPS
    else:
        # Bring Core forward the way the remote would; never force-stop it.
        start = adb(a.serial, "shell", "am", "start", "-W", "-n", f"{a.package}/{ACTIVITY}")
        start_line = " ".join(l.strip() for l in start.splitlines() if "TotalTime" in l or "WaitTime" in l)
        time.sleep(4)

    adb(a.serial, "shell", "dumpsys", "gfxinfo", a.package, "reset", check=False)
    rows = []
    problems: list[str] = []
    video = record(a.scrcpy if emu else None, a.serial, out / "walk.mp4")
    if a.screens:
        walk = ScreenWalk(a.serial, a.package, out, a.depth, a.only)
        walk.run()
        rows, problems, steps = walk.rows, walk.problems, []
    for i, (name, presses, wait) in enumerate(steps, 1):
        decline_permission(a.serial)
        keys(a.serial, presses)
        time.sleep(wait)
        if decline_permission(a.serial):
            time.sleep(1)
        png = out / f"{i:02d}-{name}.png"
        shot(a.serial, png)
        rows.append((i, name, " ".join(presses) or "-", png.name))

    stop_recording(video, a.serial)
    frames = gfx(a.serial, a.package)
    pid = core_pid(a.serial, a.package)
    log = adb(a.serial, "logcat", "-d", "-v", "brief", check=False, timeout=120)
    # Core's own process only: other apps (the Play Store) name Core's package in their own errors.
    core_lines = [l for l in log.splitlines() if pid and f"({pid.rjust(5)})" in l]
    errors = [l for l in core_lines if ERROR_PATTERNS.search(l) and not any(n in l for n in KNOWN_NOISE)]
    crashed = crash_in(log, a.package)

    report = [
        f"# Core walkthrough — {model}",
        "",
        f"- Device: `{a.serial}` ({'emulator' if emu else 'real TV'}), {size}",
        f"- Core: `{a.package}` {version.group(1) if version else '(not installed)'}",
        f"- Run: {stamp}, {'fresh data, first-run setup' if a.fresh else 'existing data'}",
        f"- Start: {start_line or 'n/a'}",
        "",
        "## Steps",
        "",
        f"| # | Step | {'Reached' if a.screens else 'Keys'} | Screenshot |",
        "|---|---|---|---|",
        *[f"| {i} | {n} | `{k}` | {p} |" for i, n, k, p in rows],
        "",
        *(["## Problems", "", *([f"- {p}" for p in problems] or ["- none"]), ""] if a.screens else []),
        "## Frames (dumpsys gfxinfo, since the first step)",
        "",
        *([f"- {k}: {v}" for k, v in frames.items()] or ["- none reported"]),
        "",
        "> Emulator frame times come from software drawing on the PC; only a real TV's numbers say how fast Core is.",
        "",
        f"## Core log errors ({len(errors)})",
        "",
        "```",
        *(errors[:200] or ["none"]),
        "```",
        "",
        f"Result: {'CRASH or ANR' if crashed else 'no crash, no ANR'}",
    ]
    (out / "report.md").write_text("\n".join(report), encoding="utf-8")
    print(f"{out / 'report.md'}: {len(rows)} steps, {len(errors)} error lines, {'CRASH/ANR' if crashed else 'no crash'}")
    if a.screens:
        print("\n".join(["PROBLEMS", *problems]) if problems else "No problems found")
    return 1 if crashed or problems else 0


if __name__ == "__main__":
    sys.exit(main())
