#!/usr/bin/env python3
"""
Generates docs/apps-banner.png — the README's hero.

The two products Core Builds leads with sit in large panels across the top:
the Core Builds Icon Pack and the Core Builds Launcher. The rest of the
suite (Core Line, Core Shift, Core Motion, Core Doctor, Core EQ) runs in a
strip beneath them, each with its glyph, name and Downloader code.

Suite names, codes and the icon pack's counts are read from suite.json,
tools/catalog.json and Wallpapers/manifest.json, so the hero cannot fall
behind a release the way the hand-written four-app version did (it still
read "921 icons + 70 wallpapers" at 983 and 102). The launcher has no
suite.json entry: it ships as a public beta on the `launcher` pre-release
lane, and its name, line and Downloader code (9745273, which resolves to
launcher/core-builds-launcher.apk) are stated in LAUNCHER below.

Reading the counts at build time was not enough on its own: nothing re-ran
the script, and the hero still read "983 icons + 102 wallpapers" at 1045
and 132. Every run now writes docs/apps-banner.json, the exact text the
banner prints, and `--check` (wired into suite-ci) fails when that text no
longer matches the sources. It compares text rather than PNG bytes: font
rendering differs between machines.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "apps-banner.png"
STAMP = ROOT / "docs" / "apps-banner.json"

BG = "#0d1117"
PANEL = "#151923"
TEXT_PRIMARY = "#e6edf3"
TEXT_MUTED = "#8b949e"
DIVIDER = "#21262d"

# Per-app art: suite.json key -> short display name, colour, glyph and the
# one-liner. "{icons}" and "{wallpapers}" are filled from the catalog and
# the wallpaper manifest.
ART = {
    "iconpack": ("Core Builds Icon Pack", "#00d4ff", "iconpack",
                 "{icons} icons + {wallpapers} wallpapers for Projectivy"),
    "line": ("Core Line", "#f0883e", "coreline", "Sports and channel ticker"),
    "shift": ("Core Shift", "#a371f7", "coreshift", "Motion wallpaper browser"),
    "motion": ("Core Motion", "#58a6ff", "coremotion", "Projectivy wallpaper plugin"),
    "doctor": ("Core Doctor", "#3fb950", "coredoctor", "Streaming diagnostics"),
    "eq": ("Core EQ", "#db61a2", "coreeq", "Room EQ from the remote"),
}
# Not a suite.json app: a public beta on the `launcher` pre-release lane, so
# its words and its Downloader code are stated here.
LAUNCHER = {
    "name": "Core Builds Launcher",
    "tagline": "Android TV home screen with a live TV guide · beta",
    "code": "9745273",
    "color": "#ffb020",  # Brand Guide Amber: apart from the pack's cyan
    "glyph": "launcher",
}
# The leading pair, in order. Every other suite app goes in the strip.
FEATURED = ("iconpack", "launcher")
NUMBER_WORDS = {3: "three", 4: "four", 5: "five", 6: "six", 7: "seven", 8: "eight"}


def load_apps() -> dict[str, dict]:
    suite = json.loads((ROOT / "suite.json").read_text(encoding="utf-8"))
    icons = len(json.loads((ROOT / "tools" / "catalog.json").read_text(encoding="utf-8"))["icons"])
    wallpapers = json.loads((ROOT / "Wallpapers" / "manifest.json").read_text(encoding="utf-8"))["count"]
    apps = {}
    for key, app in suite["apps"].items():
        if key not in ART:
            raise SystemExit(f"suite.json app {key!r} has no banner art in build_apps_banner.py")
        name, color, glyph, tagline = ART[key]
        code = app.get("downloader", "")
        apps[key] = {
            "name": name,
            "tagline": tagline.format(icons=icons, wallpapers=wallpapers),
            # A placeholder such as [USER TO SUPPLY] is never printed: a banner
            # that showed it would send people to type nonsense into Downloader.
            "code": code if re.fullmatch(r"\d+", code or "") else "no code yet",
            "color": color,
            "glyph": glyph,
        }
    apps["launcher"] = dict(LAUNCHER)
    return apps


APPS = load_apps()
LEAD = [APPS[k] for k in FEATURED]
REST = [a for k, a in APPS.items() if k not in FEATURED]

W, H = 1280, 500
MARGIN = 40
GAP = 24
PANEL_Y, PANEL_H = 92, 196
STRIP_TOP = PANEL_Y + PANEL_H + 26


def _hex_points(cx, cy, r):
    """Point-up hexagon vertices."""
    import math
    pts = []
    for i in range(6):
        angle = math.radians(60 * i - 90)
        pts.append(f"{cx + r * math.cos(angle):.1f},{cy + r * math.sin(angle):.1f}")
    return " ".join(pts)


def _glyph_iconpack(cx, cy, color):
    r = 32
    hex_pts = _hex_points(cx, cy, r)
    return (
        f'<polygon points="{hex_pts}" fill="none" stroke="{color}" '
        f'stroke-width="3" stroke-linejoin="round"/>'
        f'<rect x="{cx-8}" y="{cy-8}" width="16" height="16" rx="2" '
        f'fill="{color}" opacity="0.8" transform="rotate(45 {cx} {cy})"/>'
    )


def _glyph_coreline(cx, cy, color):
    y_top = cy - 18
    bars = ""
    for i, w in enumerate([40, 52, 34, 46]):
        yy = y_top + i * 12
        bars += (
            f'<rect x="{cx - w//2}" y="{yy}" width="{w}" height="6" '
            f'rx="3" fill="{color}" opacity="{0.9 - i*0.15}"/>'
        )
    return bars


def _glyph_coreshift(cx, cy, color):
    r = 28
    return (
        f'<circle cx="{cx}" cy="{cy}" r="{r}" fill="none" stroke="{color}" '
        f'stroke-width="3"/>'
        f'<path d="M{cx-10} {cy-6} L{cx+10} {cy-6} L{cx+10} {cy+10} '
        f'L{cx} {cy+4} L{cx-10} {cy+10} Z" fill="{color}" opacity="0.7"/>'
        f'<circle cx="{cx}" cy="{cy-2}" r="6" fill="{color}" opacity="0.9"/>'
    )


def _glyph_coredoctor(cx, cy, color):
    return (
        f'<circle cx="{cx}" cy="{cy}" r="28" fill="none" stroke="{color}" '
        f'stroke-width="3"/>'
        f'<rect x="{cx-3}" y="{cy-16}" width="6" height="32" rx="3" '
        f'fill="{color}"/>'
        f'<rect x="{cx-16}" y="{cy-3}" width="32" height="6" rx="3" '
        f'fill="{color}"/>'
    )


def _glyph_coremotion(cx, cy, color):
    """A play mark in a ring, with two arcs trailing it: a loop that moves."""
    return (
        f'<circle cx="{cx}" cy="{cy}" r="28" fill="none" stroke="{color}" '
        f'stroke-width="3"/>'
        f'<path d="M{cx-7} {cy-11} L{cx+11} {cy} L{cx-7} {cy+11} Z" '
        f'fill="{color}" opacity="0.85" stroke="{color}" stroke-width="2" '
        f'stroke-linejoin="round"/>'
        f'<path d="M{cx-40} {cy-12} Q{cx-46} {cy} {cx-40} {cy+12}" fill="none" '
        f'stroke="{color}" stroke-width="3" stroke-linecap="round" opacity="0.6"/>'
        f'<path d="M{cx-48} {cy-18} Q{cx-56} {cy} {cx-48} {cy+18}" fill="none" '
        f'stroke="{color}" stroke-width="3" stroke-linecap="round" opacity="0.35"/>'
    )


def _glyph_coreeq(cx, cy, color):
    """Four slider tracks with knobs at different heights: a room curve."""
    parts = []
    for i, knob in enumerate([8, -10, 4, -4]):
        x = cx - 21 + i * 14
        parts.append(
            f'<line x1="{x}" y1="{cy-22}" x2="{x}" y2="{cy+22}" stroke="{color}" '
            f'stroke-width="3" stroke-linecap="round" opacity="0.45"/>'
        )
        parts.append(f'<circle cx="{x}" cy="{cy + knob}" r="5" fill="{color}"/>')
    return "".join(parts)


def _glyph_launcher(cx, cy, color):
    """A TV whose screen is a home screen: one wide preview over a row of tiles."""
    return (
        f'<rect x="{cx-30}" y="{cy-22}" width="60" height="40" rx="6" fill="none" '
        f'stroke="{color}" stroke-width="3"/>'
        f'<rect x="{cx-21}" y="{cy-14}" width="42" height="12" rx="3" '
        f'fill="{color}" opacity="0.85"/>'
        + "".join(
            f'<rect x="{cx-21 + i*15}" y="{cy+2}" width="12" height="8" rx="2" '
            f'fill="{color}" opacity="{0.6 - i*0.12:.2f}"/>'
            for i in range(3)
        )
        + f'<line x1="{cx-12}" y1="{cy+26}" x2="{cx+12}" y2="{cy+26}" stroke="{color}" '
        f'stroke-width="3" stroke-linecap="round"/>'
    )


GLYPH_FNS = {
    "iconpack": _glyph_iconpack,
    "launcher": _glyph_launcher,
    "coreline": _glyph_coreline,
    "coreshift": _glyph_coreshift,
    "coremotion": _glyph_coremotion,
    "coredoctor": _glyph_coredoctor,
    "coreeq": _glyph_coreeq,
}


def _glyph(app, cx, cy, scale):
    inner = GLYPH_FNS[app["glyph"]](cx, cy, app["color"])
    return (f'<g transform="translate({cx} {cy}) scale({scale}) '
            f'translate({-cx} {-cy})">{inner}</g>')


def _chip(x, y, text, color, size, anchor="start"):
    """A rounded pill sized to its text; x is the left edge or the centre."""
    w = round(len(text) * size * 0.62 + size * 1.8)
    h = round(size * 2)
    left = x if anchor == "start" else x - w / 2
    return (
        f'<rect x="{left:.0f}" y="{y - h/2:.0f}" width="{w}" height="{h}" rx="{h/2:.0f}" '
        f'fill="{color}" opacity="0.13"/>'
        f'<text x="{left + w/2:.0f}" y="{y + size*0.36:.0f}" text-anchor="middle" '
        f'fill="{color}" font-family="ui-monospace,monospace" font-size="{size}">{text}</text>'
    )


def subtitle() -> str:
    n = NUMBER_WORDS.get(len(REST), str(len(REST)))
    return f"a home screen and an icon pack for your TV, and {n} apps beside them"


def build_svg():
    parts = [f'<rect width="{W}" height="{H}" fill="{BG}"/>']
    order = LEAD + REST
    stops = " ".join(
        f'<stop offset="{round(100 * i / max(1, len(order) - 1))}%" stop-color="{a["color"]}"/>'
        for i, a in enumerate(order)
    )
    parts.append(f'<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="0">{stops}'
                 f'</linearGradient></defs>')
    parts.append(f'<rect x="0" y="0" width="{W}" height="3" fill="url(#g)"/>')

    parts.append(
        f'<text x="{W//2}" y="46" text-anchor="middle" fill="{TEXT_PRIMARY}" '
        f'font-family="Georgia,serif" font-size="28" font-weight="bold">Core Builds Apps</text>'
    )
    parts.append(
        f'<text x="{W//2}" y="70" text-anchor="middle" fill="{TEXT_MUTED}" '
        f'font-family="ui-monospace,monospace" font-size="13">{subtitle()}</text>'
    )

    # The leading pair: one panel each, glyph left, words right.
    pw = (W - 2 * MARGIN - GAP) // 2
    for i, app in enumerate(LEAD):
        px = MARGIN + i * (pw + GAP)
        parts.append(
            f'<rect x="{px}" y="{PANEL_Y}" width="{pw}" height="{PANEL_H}" rx="18" '
            f'fill="{PANEL}" stroke="{app["color"]}" stroke-opacity="0.35" stroke-width="1.5"/>'
        )
        gx, gy = px + 104, PANEL_Y + PANEL_H // 2
        parts.append(f'<circle cx="{gx}" cy="{gy}" r="64" fill="{app["color"]}" opacity="0.09"/>')
        parts.append(_glyph(app, gx, gy, 1.6))
        tx = px + 200
        parts.append(
            f'<text x="{tx}" y="{PANEL_Y + 82}" fill="{TEXT_PRIMARY}" font-family="Georgia,serif" '
            f'font-size="27" font-weight="bold">{app["name"]}</text>'
        )
        parts.append(
            f'<text x="{tx}" y="{PANEL_Y + 112}" fill="{TEXT_MUTED}" '
            f'font-family="ui-monospace,monospace" font-size="13">{app["tagline"]}</text>'
        )
        label = app["code"] if not app["code"].isdigit() else f"Downloader {app['code']}"
        parts.append(_chip(tx, PANEL_Y + 146, label, app["color"], 13))

    # The rest of the suite: a strip of equal columns.
    cw = (W - 2 * MARGIN) / len(REST)
    gy = STRIP_TOP + 34
    for i, app in enumerate(REST):
        cx = round(MARGIN + cw * i + cw / 2)
        if i:
            dx = round(MARGIN + cw * i)
            parts.append(f'<line x1="{dx}" y1="{STRIP_TOP}" x2="{dx}" y2="{H - 30}" '
                         f'stroke="{DIVIDER}" stroke-width="1"/>')
        parts.append(f'<circle cx="{cx}" cy="{gy}" r="30" fill="{app["color"]}" opacity="0.08"/>')
        parts.append(_glyph(app, cx, gy, 0.72))
        parts.append(
            f'<text x="{cx}" y="{gy + 62}" text-anchor="middle" fill="{TEXT_PRIMARY}" '
            f'font-family="Georgia,serif" font-size="17" font-weight="bold">{app["name"]}</text>'
        )
        parts.append(
            f'<text x="{cx}" y="{gy + 84}" text-anchor="middle" fill="{TEXT_MUTED}" '
            f'font-family="ui-monospace,monospace" font-size="12">{app["tagline"]}</text>'
        )
        parts.append(_chip(cx, gy + 116, app["code"], app["color"], 12, anchor="middle"))

    parts.append(f'<rect x="0" y="{H-3}" width="{W}" height="3" fill="url(#g)"/>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" '
            f'viewBox="0 0 {W} {H}">{"".join(parts)}</svg>')


def printed() -> dict:
    """Every word and number the banner draws, in drawing order."""
    return {
        "subtitle": subtitle(),
        "featured": [{k: a[k] for k in ("name", "tagline", "code")} for a in LEAD],
        "apps": [{k: a[k] for k in ("name", "tagline", "code")} for a in REST],
    }


def check() -> int:
    want = printed()
    try:
        have = json.loads(STAMP.read_text(encoding="utf-8"))
    except FileNotFoundError:
        have = None
    if have == want:
        print("✓ docs/apps-banner.png prints what suite.json, the catalog and the wallpaper manifest say")
        return 0
    print("✗ docs/apps-banner.png is stale. It prints:", file=sys.stderr)
    print(json.dumps(have, indent=2, ensure_ascii=False), file=sys.stderr)
    print("but should print:", file=sys.stderr)
    print(json.dumps(want, indent=2, ensure_ascii=False), file=sys.stderr)
    print("Regenerate: pip install cairosvg && python tools/build_apps_banner.py", file=sys.stderr)
    return 1


def main():
    if "--check" in sys.argv[1:]:
        raise SystemExit(check())
    import cairosvg  # only the render needs it; --check runs without

    svg_text = build_svg()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    cairosvg.svg2png(
        bytestring=svg_text.encode(),
        write_to=str(OUT),
        output_width=W,
        output_height=H,
        background_color=None,
    )
    STAMP.write_text(json.dumps(printed(), indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"✓ docs/apps-banner.png ({W}x{H}) · {LEAD[0]['tagline']}")


if __name__ == "__main__":
    main()
