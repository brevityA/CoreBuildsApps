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

Output (default: walkthrough-out/<serial>-<time>/): one PNG per step,
report.md with frame timings (dumpsys gfxinfo) and every error line Core
logged during the run. Exit code 1 if Core crashed or logged an ANR.
"""
from __future__ import annotations

import argparse
import datetime as dt
import pathlib
import re
import subprocess
import sys
import time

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
# Home on Control Room (new installs), its banner sources, then the rows below it.
HOME_STEPS = [
    ("home-top", [], 0),
    ("home-cut", ["DPAD_RIGHT"] * 2, 1),
    ("home-rows-below", ["DPAD_DOWN"], 2),
    ("home-rows-row-2", ["DPAD_DOWN"], 1),
    ("home-rows-right", ["DPAD_RIGHT"] * 3, 1),
    ("home-rows-up", ["DPAD_UP"] * 6, 2),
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


def decline_permission(serial: str) -> bool:
    """A system permission prompt in front gets "Don't allow", never Allow: the walkthrough grants nothing."""
    focus = adb(serial, "shell", "dumpsys", "window", "displays", check=False)
    if "permissioncontroller" not in focus.split("mCurrentFocus", 1)[-1].split("\n", 1)[0]:
        return False
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/core-walk.xml", check=False)
    xml = adb(serial, "shell", "cat", "/sdcard/core-walk.xml", check=False)
    m = re.search(r'text="Don(?:\u2019|&apos;|\')t allow"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        raise SystemExit("a permission prompt is in front and its Don't allow button was not found: stopping rather than pressing keys at it")
    x1, y1, x2, y2 = map(int, m.groups())
    adb(serial, "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(2)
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


def gfx(serial: str, package: str) -> dict[str, str]:
    text = adb(serial, "shell", "dumpsys", "gfxinfo", package, check=False)
    found = {}
    for label in ("Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile"):
        m = re.search(rf"{re.escape(label)}: ([^\n]+)", text)
        if m:
            found[label] = m.group(1).strip()
    return found


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", default=DEFAULT_PACKAGE)
    ap.add_argument("--apk", help="install this APK first (emulators only)")
    ap.add_argument("--fresh", action="store_true", help="clear Core's data and walk first-run setup (emulators only)")
    ap.add_argument("--device-ok", action="store_true", help="allow a real TV; only when no one is using it")
    ap.add_argument("--out", type=pathlib.Path, default=pathlib.Path("walkthrough-out"))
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
    for i, (name, presses, wait) in enumerate(steps, 1):
        decline_permission(a.serial)
        keys(a.serial, presses)
        time.sleep(wait)
        if decline_permission(a.serial):
            time.sleep(1)
        png = out / f"{i:02d}-{name}.png"
        shot(a.serial, png)
        rows.append((i, name, " ".join(presses) or "-", png.name))

    frames = gfx(a.serial, a.package)
    pid = core_pid(a.serial, a.package)
    log = adb(a.serial, "logcat", "-d", "-v", "brief", check=False, timeout=120)
    # Core's own process only: other apps (the Play Store) name Core's package in their own errors.
    core_lines = [l for l in log.splitlines() if pid and f"({pid.rjust(5)})" in l]
    errors = [l for l in core_lines if ERROR_PATTERNS.search(l) and not any(n in l for n in KNOWN_NOISE)]
    crashed = any("FATAL EXCEPTION" in l or "ANR in" in l for l in log.splitlines() if a.package in l or (pid and pid in l))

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
        "| # | Step | Keys | Screenshot |",
        "|---|---|---|---|",
        *[f"| {i} | {n} | `{k}` | {p} |" for i, n, k, p in rows],
        "",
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
    return 1 if crashed else 0


if __name__ == "__main__":
    sys.exit(main())
