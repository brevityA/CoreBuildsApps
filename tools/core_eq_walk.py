#!/usr/bin/env python3
"""Walk Core EQ on emulators the way a person does, and record it.

Unit tests render each screen but do not press keys on a running app. That is
how a Set-up check the remote could not enter passed them all. This presses the
real keys, pairs a phone emulator with a TV emulator over a real socket, and
fails when:

* a screen has no focus, or Up and Down leave it where it was;
* a phone command does not change the setting on the TV;
* the app crashes on either device.

Pictures and, with scrcpy, a video of each device go to --out.

  python tools/core_eq_walk.py --tv emulator-5556 --phone emulator-5560 \
      --apk coreeq/app/build/outputs/apk/debug/app-debug.apk --out walk-out

Needs a saved profile on the TV for the correction switch; without one that
step is reported as skipped. Emulators only, unless --real-device is given: it
presses keys, pairs, and changes settings. Not a CI gate: CI has no emulators.
"""
from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "tv.corebuilds.eq.debug"
MAIN = f"{PKG}/tv.corebuilds.eq.MainActivity"
UP, DOWN, LEFT, OK = 19, 20, 21, 23
RAIL = ["Home", "Listening", "Manual EQ", "Extra effects", "Profiles", "Phone", "Advanced"]
# On these, Up and Down change a band instead of moving on.
KEYS_EDIT = {"Manual EQ"}


def focused(dump: str) -> str | None:
    """From `dumpsys activity top`: the second group of flags starts P (pressed), F (focused)."""
    hits = re.findall(r"(\S+\{\w+) [A-Za-z.]{9} \.F\S* (\S+)", dump.split(f"ACTIVITY {PKG}")[-1])
    return " ".join(hits[-1]) if hits else None


def pairing_details(texts: list[str]) -> tuple[str | None, str | None]:
    """The port and the one-time code, from the words on the TV."""
    port = next((m[1] for t in texts if (m := re.match(r"Port: (\d+)", t))), None)
    code = next((re.sub(r"\s", "", t) for t in texts if re.fullmatch(r"(?:[0-9a-f]{4}\s?){8}", t)), None)
    return port, code


def stored_choice(modes: str, content_type: str) -> str:
    """The Listening choice in the TV's own settings files."""
    line = next((line for line in modes.splitlines() if '"manual_override_mode"' in line), "")
    mode = re.search(r">(movie_tv|gaming|everyday)<", line)
    if mode and mode[1] != "everyday":
        return {"movie_tv": "movie"}.get(mode[1], mode[1])
    kind = re.search(r'name="\w*type\w*">(music|news)<', modes + content_type)
    return kind[1] if kind else "everyday"


class Device:
    def __init__(self, adb: str, serial: str, out: Path):
        self.adb, self.serial, self.out = adb, serial, out

    def run(self, *args: str, timeout: int = 40) -> bytes:
        return subprocess.run([self.adb, "-s", self.serial, *args], capture_output=True, timeout=timeout).stdout

    def sh(self, command: str) -> str:
        return self.run("shell", command).decode("utf-8", "replace")

    def key(self, *codes: int, wait: float = 0.35) -> None:
        for code in codes:
            self.sh(f"input keyevent {code}")
            time.sleep(wait)

    def picture(self, name: str) -> None:
        (self.out / f"{name}.png").write_bytes(self.run("exec-out", "screencap -p"))

    def focus(self) -> str | None:
        """The focused view, as its class, address and place on screen."""
        return focused(self.sh("dumpsys activity top"))

    def nodes(self) -> list[dict[str, str]]:
        raw = self.run("exec-out", "uiautomator dump /dev/tty").decode("utf-8", "replace")
        end = raw.rfind("</hierarchy>")
        return [n.attrib for n in ET.fromstring(raw[raw.index("<?xml"):end + 12]).iter("node")] if end > 0 else []

    def node(self, rid: str) -> dict[str, str] | None:
        return next((n for n in self.nodes() if n["resource-id"].endswith(":id/" + rid)), None)

    def tap(self, rid: str) -> bool:
        """Tap a view by id, scrolling down to it when it is off screen."""
        for _ in range(4):
            found = self.node(rid)
            if found and self.tap_node(found):
                return True
            self.sh("input swipe 500 1500 500 900 250")
            time.sleep(0.6)
        return False

    def tap_node(self, node: dict[str, str]) -> bool:
        x0, y0, x1, y1 = map(int, re.findall(r"\d+", node["bounds"]))
        if y1 - y0 <= 20:
            return False  # a sliver at the edge of the page
        self.sh(f"input tap {(x0 + x1) // 2} {(y0 + y1) // 2}")
        time.sleep(0.6)
        return True

    def close_keyboard(self) -> None:
        """It covers the next field. Back only while it is up, or Back would leave the app."""
        if "mInputShown=true" in self.sh("dumpsys input_method"):
            self.key(4, wait=0.5)

    def pref(self, name: str) -> str:
        return self.sh(f"run-as {PKG} cat shared_prefs/{name}.xml")

    def crashes(self) -> list[str]:
        log = self.sh("logcat -d -b crash")
        return [line for line in log.splitlines() if "FATAL EXCEPTION" in line or f"Process: {PKG}" in line]


class Recording:
    """scrcpy without a window: it never takes the mouse or the keyboard."""

    def __init__(self, scrcpy: str | None, device: Device, name: str, limit: int):
        self.process, self.device = None, device
        if scrcpy:
            self.process = subprocess.Popen(
                [scrcpy, "-s", device.serial, "--no-window", "--no-audio", "--no-control", "--max-fps=30",
                 f"--time-limit={limit}", f"--record={device.out / (name + '.mp4')}"],
                env={**os.environ, "ADB": device.adb}, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def stop(self) -> None:
        """End scrcpy's helper on the device: scrcpy then closes the video properly, which killing it would not."""
        if self.process and self.process.poll() is None:
            self.device.sh("pkill -f com.genymobile.scrcpy.Server")
            try:
                self.process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                self.process.terminate()


def open_from_rail(tv: Device, index: int) -> None:
    tv.sh(f"am start --activity-clear-top -n {MAIN}")
    time.sleep(1.6)
    tv.key(LEFT, LEFT, LEFT, LEFT, wait=0.2)
    tv.key(*[UP] * 7, wait=0.12)
    tv.key(*[DOWN] * index, wait=0.2)
    tv.key(OK)
    time.sleep(1.4)


def walk_screen(tv: Device, name: str, problems: list[str]) -> int:
    opened = time.monotonic()
    start = tv.focus()
    while start is None and time.monotonic() - opened < 3:  # a busy computer draws the screen late
        time.sleep(0.3)
        start = tv.focus()
    if start is None:
        problems.append(f"TV {name}: nothing is focused when it opens")
        return 0
    tv.picture("tv-" + name.lower().replace(" ", "-"))
    seen = {start}
    if name in KEYS_EDIT:
        return len(seen)
    now = start
    for code in (DOWN, UP):
        still = 0
        for _ in range(16):
            before = now
            tv.key(code, wait=0.1)
            now = tv.focus()
            if now is None:
                problems.append(f"TV {name}: the focus disappeared")
                return len(seen)
            seen.add(now)
            still = still + 1 if now == before else 0
            if still == 2:
                break
    if len(seen) == 1:
        problems.append(f"TV {name}: Up and Down reach nothing")
    return len(seen)


def walk_tv(tv: Device, problems: list[str]) -> None:
    for index, name in enumerate(RAIL):
        open_from_rail(tv, index)
        print(f"TV    {name}: {walk_screen(tv, name, problems)} places reached")
    for step, name in enumerate(["What this TV supports", "Set-up check"]):
        open_from_rail(tv, len(RAIL) - 1)
        tv.key(*[DOWN] * step, OK)
        time.sleep(1.4)
        print(f"TV    {name}: {walk_screen(tv, name, problems)} places reached")


def redirect(tv: Device, port: str, add: bool) -> None:
    tv.run("emu", "redir", "add" if add else "del", f"tcp:{port}:{port}" if add else f"tcp:{port}")


def walk_phone(tv: Device, phone: Device, problems: list[str]) -> None:
    open_from_rail(tv, RAIL.index("Phone"))
    tv.key(OK)
    time.sleep(1.5)
    port, code = pairing_details([n["text"] for n in tv.nodes()])
    tv.picture("tv-pairing")
    if not port or not code:
        problems.append("TV Phone: no port or pairing code on screen")
        return
    redirect(tv, port, True)  # the phone reaches this PC as 10.0.2.2, and the PC passes it to the TV
    try:
        phone.sh(f"am force-stop {PKG}")
        phone.sh(f"am start -n {MAIN}")
        for _ in range(12):
            if phone.node("phone_tab_tv"):
                break
            time.sleep(0.5)
        phone.picture("phone-first-open")
        if not phone.node("phone_host") and phone.node("phone_pair_another"):
            phone.tap("phone_pair_another")
        phone.tap("phone_manual_pair_toggle")
        for field, value in (("phone_host", "10.0.2.2"), ("phone_port", port), ("phone_pair_code", code)):
            phone.tap(field)
            shown = phone.node(field)
            old = len(shown["text"]) if shown else 0
            phone.sh("input keyevent 123 " + "67 " * old)
            phone.sh(f"input text {value}")
            phone.close_keyboard()
        phone.tap("phone_pair")
        for _ in range(10):  # replacing a saved TV asks first
            shown = phone.nodes()
            if any("Connected to" in n["text"] for n in shown):
                break
            ok = next((n for n in shown if n["resource-id"] == "android:id/button1"), None)
            if ok:
                phone.tap_node(ok)
        else:
            phone.picture("phone-not-paired")
            said = phone.node("phone_feedback")
            problems.append(f"Phone: did not connect to the TV ({said['text'] if said else 'no message'})")
            return
        print("Phone paired with the TV")
        phone.tap("phone_tab_control")
        phone.picture("phone-control")
        shown = {n["resource-id"].split("/")[-1]: n for n in phone.nodes()}
        for chip in ("music", "news", "gaming", "movie", "everyday"):
            if f"phone_mode_{chip}" not in shown or not phone.tap_node(shown[f"phone_mode_{chip}"]):
                problems.append(f"Phone: no {chip} choice")
                continue
            time.sleep(0.8)
            lit = phone.node(f"phone_mode_{chip}")
            chosen = tv_choice(tv)
            good = chosen == chip and lit is not None and lit["text"].startswith("✓")
            print(f"Phone {chip}: the TV has {chosen}{'' if good else '  <- wrong'}")
            if not good:
                problems.append(f"Phone: chose {chip}, but the TV has {chosen} and the chip reads {lit and lit['text']}")
        if "active_profile_id" in tv.pref("core_eq_profiles"):
            for _ in range(2):  # off and on, or on and off: left as it was
                before = correction(tv)
                phone.tap("phone_correction_toggle")
                time.sleep(2.5)
                after = correction(tv)
                print(f"Phone correction: {before} -> {after}")
                if before == after:
                    problems.append("Phone: the correction switch changed nothing on the TV")
        else:
            print("Phone correction: skipped, the TV has no profile")
        phone.tap("phone_tab_measure")
        phone.picture("phone-measure")
        phone.tap("phone_tab_tv")
        phone.picture("phone-tv")
    finally:
        redirect(tv, port, False)


def tv_choice(tv: Device) -> str:
    """What the TV itself stored, not what it told the phone."""
    return stored_choice(tv.pref("core_eq_modes"), tv.pref("core_eq_content_type"))


def correction(tv: Device) -> str:
    return "on" if 'name="correction_enabled" value="true"' in tv.pref("core_eq_profiles") else "off"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--tv", required=True)
    parser.add_argument("--phone")
    parser.add_argument("--apk")
    parser.add_argument("--out", default="walk-out")
    parser.add_argument("--adb", default=shutil.which("adb") or "adb")
    parser.add_argument("--scrcpy", default=shutil.which("scrcpy"))
    parser.add_argument("--only", choices=["tv", "phone"], help="one half; the phone half still needs --tv")
    parser.add_argument("--real-device", action="store_true", help="allow a serial that is not an emulator")
    args = parser.parse_args()
    sys.stdout.reconfigure(line_buffering=True)
    serials = [s for s in (args.tv, args.phone) if s]
    if not args.real_device and any(not s.startswith("emulator-") for s in serials):
        parser.error("this presses keys and changes settings: emulators only, unless --real-device is given")
    out = Path(args.out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    devices = [Device(args.adb, s, out) for s in serials]
    for device in devices:
        if args.apk and b"Success" not in device.run("install", "-r", args.apk, timeout=120):
            print(f"could not install on {device.serial}")
            return 2
        device.sh("logcat -c -b crash")
    problems: list[str] = []
    tv = devices[0]
    recording = Recording(args.scrcpy, tv, "tv", 300)
    if args.only != "phone":
        walk_tv(tv, problems)
    if len(devices) > 1 and args.only != "tv":
        phone_recording = Recording(args.scrcpy, devices[1], "phone", 300)
        walk_phone(tv, devices[1], problems)
        phone_recording.stop()
    recording.stop()
    for device in devices:
        problems += [f"{device.serial} crashed: {line}" for line in device.crashes()]
    print("\n".join(["", "PROBLEMS"] + problems) if problems else "\nNo problems found")
    print(f"Pictures and video: {out}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
