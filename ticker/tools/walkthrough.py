#!/usr/bin/env python3
"""Drive the same D-pad walkthrough of Core Line on any device and write a report.

The Core launcher's release gate (launcher/tools/walkthrough.py), for Core
Line: one path, the same on the emulator and on a real TV, so screenshots and
numbers line up from build to build.

    python tools/walkthrough.py --serial emulator-5562 --fresh --apk android/app/build/outputs/apk/debug/app-debug.apk
    python tools/walkthrough.py --serial 192.168.50.202:5555 --device-ok --package dev.corebuilds.line

--fresh clears Core Line's data first and walks first-run setup; --apk installs
a build first; --grant-overlay allows "Display over other apps" so the score
pill can be seen over the launcher. All three are refused on anything but an
emulator. On a real TV the script never clears data, never installs and never
force-stops Core Line: it brings it to the front with its launch intent, walks
Home, search, Settings and the crawl, and leaves it on Home. Pass --device-ok
only when the TV is free (no one using the remote), because the key presses
move focus on screen.

Output (default: walkthrough-out/<serial>-<time>/): one PNG per step and
report.md with the start time, frame timings (dumpsys gfxinfo), and every error
line Core Line's own process logged during the run. Exit code 1 if Core Line
crashed or logged an ANR.
"""
from __future__ import annotations

import argparse
import datetime as dt
import pathlib
import re
import subprocess
import sys
import time

DEFAULT_PACKAGE = "dev.corebuilds.line.debug"
ACTIVITY = "dev.corebuilds.line.MainActivity"

# (step name, keys to press, seconds to wait after). Keys are adb keyevent names.
SETUP_STEPS = [
    ("setup-leagues", [], 0),
    # Down through the league chips lands on Next; Down past it stays there.
    ("setup-teams", ["DPAD_DOWN"] * 5 + ["DPAD_CENTER"], 4),
    # Star the first team. The list can run to every college team, so the run
    # leaves setup with Back, which finishes it exactly as Skip does.
    ("setup-team-starred", ["DPAD_CENTER"], 1),
    ("home-first", ["BACK"], 4),
]
HOME_STEPS = [
    ("home-top", [], 0),
    ("home-row-2", ["DPAD_DOWN"], 1),
    ("home-row-3", ["DPAD_DOWN"], 1),
    ("home-row-3-right", ["DPAD_RIGHT"] * 3, 1),
    ("home-back-top", ["DPAD_UP"] * 6, 1),
    ("search", ["SLASH"], 3),
    # On a TV the search field takes focus and raises the keyboard: the first
    # Back lowers it, the second closes search. With one Back, the S below was
    # typed into the search field.
    ("search-closed", ["BACK", "BACK"], 2),
    ("settings-teams", ["S"], 3),
    ("settings-display", ["DPAD_DOWN"], 2),
    ("settings-overlays", ["DPAD_DOWN"], 2),
    ("settings-sources", ["DPAD_DOWN"], 2),
    ("settings-about", ["DPAD_DOWN"], 3),
    ("settings-closed", ["BACK"], 2),
    # Ticker-only mode: the big clock and the next game (the crawl itself is
    # off by default; Settings › Home & display › Scrolling ticker).
    ("ticker-only", ["T"], 4),
    ("ticker-only-closed", ["T"], 2),
]
# Lines every debuggable WebView app logs on start, not Core Line faults.
KNOWN_NOISE = (
    "Not starting debugger since process cannot load the jdwp agent",
    "Unable to determine Safe Browsing user opt-in preference",
    "Unable to determine if restricted content blocking is required",
    "Failed to initialize 101010-2 format",
)
ERROR_PATTERNS = re.compile(r"(^[EF]/|FATAL EXCEPTION|ANR in|Uncaught|Exception)")


def adb(serial: str, *args: str, binary: bool = False, check: bool = True, timeout: int = 60):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, timeout=timeout)
    if check and out.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} failed: {out.stderr.decode(errors='replace').strip()}")
    return out.stdout if binary else out.stdout.decode(errors="replace")


def is_emulator(serial: str) -> bool:
    return serial.startswith("emulator-") or adb(serial, "shell", "getprop", "ro.kernel.qemu", check=False).strip() == "1"


def front_is(serial: str, package: str) -> bool:
    # The resumed activity, not `dumpsys window`'s mCurrentFocus: that can list
    # a stale launcher window first and say Core Line is behind when it is not.
    acts = adb(serial, "shell", "dumpsys", "activity", "activities", check=False)
    line = next((l for l in acts.splitlines() if "topResumedActivity" in l or "mResumedActivity" in l), "")
    return f"{package}/" in line


def decline_permission(serial: str) -> bool:
    """A system permission prompt in front gets "Don't allow", never Allow: the walkthrough grants nothing."""
    focus = adb(serial, "shell", "dumpsys", "window", "displays", check=False)
    if "permissioncontroller" not in focus.split("mCurrentFocus", 1)[-1].split("\n", 1)[0]:
        return False
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/coreline-walk.xml", check=False)
    xml = adb(serial, "shell", "cat", "/sdcard/coreline-walk.xml", check=False)
    m = re.search(r'text="Don(?:’|&apos;|\')t allow"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        raise SystemExit("a permission prompt is in front and its Don't allow button was not found: stopping rather than pressing keys at it")
    x1, y1, x2, y2 = map(int, m.groups())
    adb(serial, "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(2)
    return True


def keys(serial: str, names: list[str]) -> None:
    # One keyevent per call, spaced: TV apps drop presses that arrive in a burst.
    for name in names:
        adb(serial, "shell", "input", "keyevent", f"KEYCODE_{name}")
        time.sleep(0.6)


def shot(serial: str, path: pathlib.Path) -> None:
    path.write_bytes(adb(serial, "exec-out", "screencap", "-p", binary=True))


def app_pid(serial: str, package: str) -> str:
    return adb(serial, "shell", "pidof", package, check=False).strip().split(" ")[0]


def gfx(serial: str, package: str) -> dict[str, str]:
    text = adb(serial, "shell", "dumpsys", "gfxinfo", package, check=False)
    found = {}
    for label in ("Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile"):
        m = re.search(rf"{re.escape(label)}: ([^\n]+)", text)
        if m:
            found[label] = m.group(1).strip()
    return found


def launch(serial: str, package: str) -> str:
    start = adb(serial, "shell", "am", "start", "-W", "-n", f"{package}/{ACTIVITY}")
    return " ".join(l.strip() for l in start.splitlines() if "TotalTime" in l or "WaitTime" in l)


def wait_front(serial: str, package: str, seconds: int) -> float:
    """Core Line's WebView can take ~25 s to show after an install on a busy emulator: keys sent before go to the launcher.

    Right after `pm clear` the system home can take the front back from a
    launch already under way (seen on gtv_1080p): the launch is sent again
    every 20 s, the way a viewer would press the app's tile again.
    """
    t0 = time.monotonic()
    last = t0
    while time.monotonic() - t0 < seconds:
        if front_is(serial, package):
            return time.monotonic() - t0
        if time.monotonic() - last > 20:
            launch(serial, package)
            last = time.monotonic()
        time.sleep(1)
    raise SystemExit(f"{package} did not come to the front within {seconds} s")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", default=DEFAULT_PACKAGE)
    ap.add_argument("--apk", help="install this APK first (emulators only)")
    ap.add_argument("--fresh", action="store_true", help="clear Core Line's data and walk first-run setup (emulators only)")
    ap.add_argument("--grant-overlay", action="store_true", help="allow Display over other apps for the test install (emulators only)")
    ap.add_argument("--device-ok", action="store_true", help="allow a real TV; only when no one is using it")
    ap.add_argument("--settle", type=int, default=25, help="seconds for the page to load after launch (default 25)")
    ap.add_argument("--out", type=pathlib.Path, default=pathlib.Path("walkthrough-out"))
    a = ap.parse_args()

    emu = is_emulator(a.serial)
    if not emu and not a.device_ok:
        raise SystemExit(f"{a.serial} is a real device: pass --device-ok when it is free")
    if not emu and (a.fresh or a.apk or a.grant_overlay):
        raise SystemExit("--fresh, --apk and --grant-overlay are for emulators only: a real TV keeps its data, its build and its permissions")

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    out = a.out / f"{a.serial.replace(':', '_')}-{stamp}"
    out.mkdir(parents=True)

    model = adb(a.serial, "shell", "getprop", "ro.product.model").strip()
    size = adb(a.serial, "shell", "wm", "size").strip().replace("\n", "; ")
    if a.apk:
        adb(a.serial, "install", "-r", a.apk, timeout=300)
    version = re.search(r"versionName=(\S+)", adb(a.serial, "shell", "dumpsys", "package", a.package, check=False))
    adb(a.serial, "logcat", "-c", check=False)

    steps = list(HOME_STEPS)
    if a.fresh:
        adb(a.serial, "shell", "pm", "clear", a.package)
        steps = SETUP_STEPS + HOME_STEPS
    if a.grant_overlay:
        adb(a.serial, "shell", "appops", "set", a.package, "SYSTEM_ALERT_WINDOW", "allow")
    # Bring Core Line forward the way the remote would; never force-stop it.
    start_line = launch(a.serial, a.package)
    took = wait_front(a.serial, a.package, 90)
    time.sleep(a.settle)

    adb(a.serial, "shell", "dumpsys", "gfxinfo", a.package, "reset", check=False)
    rows = []
    for i, (name, presses, wait) in enumerate(steps, 1):
        decline_permission(a.serial)
        if not front_is(a.serial, a.package):
            raise SystemExit(f"step {name}: {a.package} is no longer in front; stopping rather than pressing keys at another app")
        keys(a.serial, presses)
        time.sleep(wait)
        if decline_permission(a.serial):
            time.sleep(1)
        png = out / f"{i:02d}-{name}.png"
        shot(a.serial, png)
        rows.append((i, name, " ".join(presses) or "-", png.name))

    frames = gfx(a.serial, a.package)
    pid = app_pid(a.serial, a.package)

    # The score pill over another app: Home, look, then back to Core Line.
    if a.grant_overlay or not emu:
        keys(a.serial, ["HOME"])
        time.sleep(6)
        png = out / f"{len(rows) + 1:02d}-pill-over-home.png"
        shot(a.serial, png)
        rows.append((len(rows) + 1, "pill-over-home", "HOME", png.name))
        launch(a.serial, a.package)
        time.sleep(4)

    log = adb(a.serial, "logcat", "-d", "-v", "brief", check=False, timeout=120)
    # Core Line's own process only: other apps name its package in their own errors.
    own = [l for l in log.splitlines() if pid and f"({pid.rjust(5)})" in l]
    errors = [l for l in own if ERROR_PATTERNS.search(l) and not any(n in l for n in KNOWN_NOISE)]
    crashed = any("FATAL EXCEPTION" in l or "ANR in" in l for l in log.splitlines() if a.package in l or (pid and pid in l))

    report = [
        f"# Core Line walkthrough — {model}",
        "",
        f"- Device: `{a.serial}` ({'emulator' if emu else 'real TV'}), {size}",
        f"- Core Line: `{a.package}` {version.group(1) if version else '(not installed)'}",
        f"- Run: {stamp}, {'fresh data, first-run setup' if a.fresh else 'existing data'}",
        f"- Start: {start_line or 'n/a'}; in front after {took:.0f} s",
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
        "> Emulator frame times come from software drawing on the PC; only a real TV's numbers say how fast Core Line is.",
        "",
        f"## Core Line log errors ({len(errors)})",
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
