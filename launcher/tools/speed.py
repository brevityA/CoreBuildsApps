#!/usr/bin/env python3
"""Core launcher speed gate: part of the release test.

Measures an installed Core build on an emulator and fails when it is over the limits:

  cold start (median of 3)          <= 1500 ms   am start -W TotalTime, after force-stop
  longest drawing step at start     <= 2000 ms   gfxinfo framestats, median of the 3 cold starts
  Home after an app, hot (median 5) <=  300 ms   Settings, then Home
  memory at idle (TOTAL PSS)        <=  100 MB   10 s after Home settles
  CPU at idle (mean of 3 samples)   <=    5 %    top, 5 s apart
  Core Keys crashes                 ==    0      dropbox + accessibility "Crashed services"

Before measuring it compiles Core and Core Keys with their startup profiles, the state Core
puts itself in after an update (Optimise.kt). Cold start force-stops Core, so the script only
runs on emulators (serial emulator-*): never point it at a real TV.

Usage: python tools/speed.py emulator-5556 [package]
Writes build/speed/<serial>-<time>.json next to the numbers it prints. Exit 1 when over a limit.
"""
import json
import os
import re
import statistics
import subprocess
import sys
import time

LIMITS = {"cold_ms": 1500, "start_draw_ms": 2000, "hot_ms": 300, "pss_mb": 100, "cpu_pct": 5.0, "keys_crashes": 0}
ACTIVITY = "tv.corebuilds.launcher.LauncherActivity"


def adb(serial, *args, check=False):
    r = subprocess.run(["adb", "-s", serial, "shell", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout.replace("\r", "")


def total_time(out):
    m = re.search(r"TotalTime: (\d+)", out)
    return int(m.group(1)) if m else None


def longest_draw(out):
    """The longest one frame spent drawing, in ms: the main thread waits for it, and past 5 s Android calls it a freeze."""
    longest = None
    for block in re.findall(r"---PROFILEDATA---\s*(.*?)---PROFILEDATA---", out, re.S):
        lines = block.strip().splitlines()
        head = lines[0].split(",") if lines else []
        for line in lines[1:]:
            f = dict(zip(head, line.split(",")))
            try:
                ms = (int(f["SwapBuffers"]) - int(f["IssueDrawCommandsStart"])) / 1e6
            except (KeyError, ValueError):
                continue
            if 0 <= ms < 60_000:
                longest = max(longest or 0, ms)
    return longest


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    serial = sys.argv[1]
    pkg = sys.argv[2] if len(sys.argv) > 2 else "tv.corebuilds.launcher.prototype.beta"
    keys = pkg + ".keys"
    if not serial.startswith("emulator-"):
        raise SystemExit("speed.py force-stops Core for cold starts: emulators only (emulator-NNNN).")
    if f"package:{pkg}" not in adb(serial, "pm", "list", "packages", pkg):
        raise SystemExit(f"{pkg} is not installed on {serial}")
    started = int(time.time() * 1000)
    home = f"{pkg}/{ACTIVITY}"

    # As Optimise does: Core loads its startup profile and is compiled from it, Core Keys (no
    # profile) is compiled whole. "Success" proves nothing, so the state is read back.
    adb(serial, "am", "start", "-W", "-n", home)
    time.sleep(8)
    adb(serial, "am", "broadcast", "-a", "androidx.profileinstaller.action.INSTALL_PROFILE",
        "-n", f"{pkg}/androidx.profileinstaller.ProfileInstallReceiver")
    for p, mode in ((pkg, "speed-profile"), (keys, "speed")):
        if f"package:{p}" in adb(serial, "pm", "list", "packages", p):
            adb(serial, "cmd", "package", "compile", "-m", mode, p)
            state = re.search(r"\[" + re.escape(p) + r"\]\s+path: .*\s+\S+: \[status=([a-z-]+)\]", adb(serial, "dumpsys", "-t", "60", "package", "dexopt"))
            state = state.group(1) if state else "not listed"
            print(f"compile {p}: {state}" + ("" if state == mode else f"  (wanted {mode}: the numbers below are for an uncompiled app)"))

    cold, draws = [], []
    for _ in range(3):
        # Another app in front first: force-stopping Core while it is Home has Android bring
        # it straight back, and the start below would then land on a running Core.
        adb(serial, "am", "start", "-W", "-a", "android.settings.SETTINGS")
        time.sleep(2)
        adb(serial, "am", "force-stop", pkg)
        time.sleep(2)
        out = adb(serial, "am", "start", "-W", "-n", home)
        t = total_time(out)
        if t is not None and "LaunchState: COLD" in out:
            cold.append(t)
        time.sleep(8)
        d = longest_draw(adb(serial, "dumpsys", "gfxinfo", pkg, "framestats"))
        if d is not None:
            draws.append(round(d))

    hot = []
    for _ in range(6):
        adb(serial, "am", "start", "-W", "-a", "android.settings.SETTINGS")
        time.sleep(3)
        out = adb(serial, "am", "start", "-W", "-n", home, "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
        t = total_time(out)
        if t is not None and "LaunchState: HOT" in out:
            hot.append(t)
        time.sleep(3)

    time.sleep(10)
    mem = adb(serial, "dumpsys", "meminfo", pkg)
    m = re.search(r"TOTAL PSS:\s+(\d+)", mem) or re.search(r"TOTAL\s+(\d+)", mem)
    pss_mb = round(int(m.group(1)) / 1024, 1) if m else None

    pid = adb(serial, "pidof", pkg).strip().split(" ")[0]
    cpu = []
    if pid:
        top = adb(serial, "top", "-b", "-n", "3", "-d", "5", "-p", pid)
        for line in top.splitlines():
            f = line.split()
            if f and f[0] == pid and len(f) > 8:
                try:
                    cpu.append(float(f[8]))
                except ValueError:
                    pass

    crashed = 1 if keys in (re.search(r"Crashed services:\{(.*)\}", adb(serial, "dumpsys", "accessibility")) or [None, ""])[1] else 0
    drop = adb(serial, "dumpsys", "dropbox", "--print", "data_app_crash")
    crashes = 0
    for block in drop.split("========================================"):
        mt = re.search(r"(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)", block)
        if f"Process: {keys}" in block and mt:
            at = time.mktime(time.strptime(mt.group(1), "%Y-%m-%d %H:%M:%S")) * 1000
            if at >= started - 60_000:
                crashes += 1

    result = {
        "serial": serial,
        "package": pkg,
        "model": adb(serial, "getprop", "ro.product.model").strip(),
        "android": adb(serial, "getprop", "ro.build.version.release").strip(),
        "cold_ms_runs": cold,
        "start_draw_ms_runs": draws,
        "hot_ms_runs": hot,
        "cold_ms": statistics.median(cold) if cold else None,
        "start_draw_ms": statistics.median(draws) if draws else None,
        "hot_ms": statistics.median(hot) if hot else None,
        "pss_mb": pss_mb,
        "cpu_pct": round(sum(cpu) / len(cpu), 1) if cpu else None,
        "keys_crashes": crashes + crashed,
    }
    failed = [k for k, limit in LIMITS.items() if result[k] is None or result[k] > limit]
    result["limits"] = LIMITS
    result["failed"] = failed

    out_dir = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "build", "speed")
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, f"{serial}-{time.strftime('%Y%m%d-%H%M%S')}.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2)

    for k, limit in LIMITS.items():
        mark = "FAIL" if k in failed else "ok"
        print(f"{mark:4}  {k:13} {result[k]!s:>8}  (limit {limit})")
    print(f"cold runs {cold}, longest drawing step at start {draws}, hot runs {hot}")
    print(f"saved {path}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
