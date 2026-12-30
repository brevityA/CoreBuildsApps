#!/usr/bin/env python3
"""Does Core start, work and let go of Home on a real Android? One emulator, no person needed.

    python3 launcher/tools/emulator_check.py --serial emulator-5554 --core core.apk --keys keys.apk --out out

It installs both APKs and runs three checks:

1. setup    first-run setup, the favourites picker, Home and Customise (walkthrough.py --fresh)
2. screens  focus on every screen and Customise page (walkthrough.py --screens)
3. home     Home opens Core with Core Keys on; Core comes back after a crash; after the third
            crash Home stays the TV's own; putting Core in again gives Home back to Core

core-launcher-prototype-ci.yml runs it on Android 9 and Android 14 for every launcher push.
Emulators only: it clears Core's data, switches Core Keys on and crashes Core on purpose.
It does not measure speed, and it cannot hold the Home button: both need a real TV.
Exit code 1 if any check failed.
"""
from __future__ import annotations

import argparse
import os
import pathlib
import subprocess
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import walkthrough as walk  # noqa: E402

KEYS_SERVICE = "tv.corebuilds.launcher.CoreKeysService"
# HomeEscape.LIMIT: this many failed starts and Home goes to the TV's own Home.
CRASHES = 3
WALK = pathlib.Path(__file__).with_name("walkthrough.py")


class Failed(Exception):
    pass


def until(what: str, ok, seconds: float = 40) -> None:
    """Waits for something to be true; a CI emulator can take many seconds over it."""
    end = time.monotonic() + seconds
    while not ok():
        if time.monotonic() > end:
            raise Failed(f"{what}: not after {seconds:.0f} s")
        time.sleep(1)


class HomeCheck:
    def __init__(self, serial: str, package: str, core: str, out: pathlib.Path):
        self.serial, self.package, self.core, self.out = serial, package, core, out

    def sh(self, *args: str) -> str:
        return walk.adb(self.serial, "shell", *args, check=False)

    def core_in_front(self) -> bool:
        return f"{self.package}/{walk.ACTIVITY}" in walk.front_window(self.serial)

    def tv_home_in_front(self) -> bool:
        window = walk.front_window(self.serial)
        return window != "nothing" and f"{self.package}/" not in window

    def press_home_from_an_app(self) -> None:
        self.sh("am", "start", "-a", "android.settings.SETTINGS")
        time.sleep(4)
        self.sh("input", "keyevent", "HOME")

    def crash(self) -> str:
        """Ends Core the way an error does; gives back the process that ended."""
        pid = walk.core_pid(self.serial, self.package)
        if not pid:
            raise Failed("Core was not running")
        self.sh("am", "crash", self.package)
        until("Core ends when it is crashed", lambda: walk.core_pid(self.serial, self.package) != pid, 20)
        return pid

    def run(self) -> None:
        self.sh("settings", "put", "secure", "enabled_accessibility_services", f"{self.package}.keys/{KEYS_SERVICE}")
        self.sh("settings", "put", "secure", "accessibility_enabled", "1")
        until("Core Keys runs", lambda: walk.core_pid(self.serial, f"{self.package}.keys") != "")
        time.sleep(3)
        self.press_home_from_an_app()
        until("Home opens Core", self.core_in_front)
        for n in range(1, CRASHES):
            time.sleep(6)  # a crash just after opening is a different failure from one in use: this is in use
            self.crash()
            until(f"Core comes back after crash {n}", self.core_in_front)
        time.sleep(6)
        self.crash()
        until(f"the TV's own Home after crash {CRASHES}", self.tv_home_in_front)
        time.sleep(8)
        if not self.tv_home_in_front():
            raise Failed(f"Core took Home back after crash {CRASHES}: a Core that cannot start would leave no way out")
        self.press_home_from_an_app()
        time.sleep(8)
        if not self.tv_home_in_front():
            raise Failed("Home opened Core again although it had failed too often")
        walk.shot(self.serial, self.out / "home-is-the-tvs.png")
        walk.adb(self.serial, "install", "-r", self.core, timeout=300)
        time.sleep(5)
        self.press_home_from_an_app()
        until("Home opens Core again once it is put in again", self.core_in_front)


def walkthrough(serial: str, package: str, out: pathlib.Path, *args: str) -> None:
    run = subprocess.run([sys.executable, str(WALK), "--serial", serial, "--package", package, "--scrcpy", "", "--out", str(out), *args],
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    print(run.stdout, flush=True)
    if run.returncode:
        lines = run.stdout.strip().splitlines()
        start = lines.index("PROBLEMS") + 1 if "PROBLEMS" in lines else -1
        raise Failed("; ".join(lines[start:]) or f"exit code {run.returncode}")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", default=walk.DEFAULT_PACKAGE)
    ap.add_argument("--core", required=True, help="Core's APK")
    ap.add_argument("--keys", required=True, help="Core Keys' APK, signed with the same key")
    ap.add_argument("--out", type=pathlib.Path, default=pathlib.Path("walkthrough-out"))
    ap.add_argument("--depth", default="1", help="how many pages deep the screens check goes into Customise")
    ap.add_argument("--only", choices=("setup", "screens", "home"), help="just this check")
    a = ap.parse_args()
    if not walk.is_emulator(a.serial):
        raise SystemExit(f"{a.serial} is a real device: this clears Core's data and crashes it, so it runs on emulators only")
    a.out.mkdir(parents=True, exist_ok=True)

    for apk in (a.core, a.keys):
        walk.adb(a.serial, "install", "-r", apk, timeout=300)
    android = walk.adb(a.serial, "shell", "getprop", "ro.build.version.release").strip()
    checks = {
        "setup": lambda: walkthrough(a.serial, a.package, a.out / "setup", "--fresh"),
        "screens": lambda: walkthrough(a.serial, a.package, a.out / "screens", "--screens", "--depth", a.depth),
        "home": lambda: HomeCheck(a.serial, a.package, a.core, a.out).run(),
    }
    results = []
    for name, check in checks.items():
        if a.only and name != a.only:
            continue
        began = time.monotonic()
        try:
            check()
            why = ""
        except (Failed, SystemExit, subprocess.TimeoutExpired) as e:
            why = str(e) or type(e).__name__
            try:
                walk.shot(a.serial, a.out / f"failed-{name}.png")
                log = walk.adb(a.serial, "logcat", "-d", check=False, timeout=120)
                (a.out / f"failed-{name}-logcat.txt").write_text(log, encoding="utf-8")
                if name != "home" and walk.crash_in(log, a.package):  # the home check crashes it on purpose
                    why = f"Core crashed or froze ({why})"
            except (SystemExit, subprocess.TimeoutExpired):
                pass  # the emulator itself is gone
        results.append((name, why))
        print(f"{name}: {'FAILED: ' + why if why else 'ok'} ({time.monotonic() - began:.0f} s)", flush=True)
        if why and os.environ.get("GITHUB_ACTIONS"):
            print(f"::error title=Core on Android {android}, {name}::{why}", flush=True)

    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as f:
            f.write(f"### Core on Android {android}\n\n" + "".join(f"- {n}: {'**failed**, ' + w if w else 'ok'}\n" for n, w in results))
    return 1 if any(why for _, why in results) else 0


if __name__ == "__main__":
    sys.exit(main())
