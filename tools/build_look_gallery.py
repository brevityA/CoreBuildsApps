#!/usr/bin/env python3
"""The launcher's look gallery: Looks/looks/*.json in, Looks/gallery.json out.

A look is settings from a fixed list and the name of a Core Builds wallpaper or
Motion loop. No code, no addresses and no pictures from anyone else. Core reads
gallery.json from main, so a look is live the moment it lands there: nothing goes
in without Core Builds having seen it on a TV.

  python tools/build_look_gallery.py                 write Looks/gallery.json
  python tools/build_look_gallery.py --check         fail if it is stale or a look is not right
  python tools/build_look_gallery.py --add core-look.json --id night-drive --name "Night Drive" --by someone
                                                     take in a look sent through the issue form
"""
from __future__ import annotations

import argparse
import json
import re
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOOKS = ROOT / "Looks"
SOURCES = LOOKS / "looks"
PREVIEWS = LOOKS / "previews"
FEED = LOOKS / "gallery.json"

ID = re.compile(r"[a-z0-9][a-z0-9-]{0,39}")
PREVIEW_MAX = 400 * 1024
FEED_MAX = 512 * 1024
TEXT_MAX = 4096
META = ("name", "by", "rev", "needs", "wallpaper", "motion")

# LookShare.KEYS in the launcher, less what a gallery look never changes: how well
# someone can read the screen, and how far in their TV's picture has to sit.
KEYS = {
    "theme", "accent", "backdrop", "backdrop_live", "backdrop_dim", "wall_blur", "card_size", "card_scale", "card_opacity",
    "icon_plate", "show_names", "all_apps_grid", "row_spacing", "rows_place", "rows_align", "rows_top_v2",
    "scroll_mode", "rows_above", "edge_fade", "fade_bottom", "show_headline", "clock_style", "watch_info",
    "font_headline", "font_body", "accent_color", "surface_tone", "text_tone", "colour_theme", "accent_gradient",
    "motion_feel", "card_shape", "grid_panel", "hub_look", "widget_styles", "widget_looks", "top_bar_place",
    "launch_style", "icon_effect", "icon_effect_colour", "icon_effect_strength", "home_layout", "layout_looks",
    "diamonds", "honeycomb",
}
TYPES = {"b": bool, "i": int, "l": int, "f": (int, float), "s": str}


def is_key(key: str) -> bool:
    return key in KEYS or re.fullmatch(r"row_style_[A-Z0-9_]+", key) is not None


def read(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def wallpapers() -> set[str]:
    return {w["url"].rsplit("/", 1)[-1].rsplit(".", 1)[0] for w in read(ROOT / "Wallpapers/manifest.json")["wallpapers"]}


def loops() -> set[str]:
    return {m["url_1080p"].rsplit("/", 1)[-1].rsplit(".", 1)[0] for m in read(ROOT / "Motion/live-feed.json")}


def jpeg_size(data: bytes) -> tuple[int, int] | None:
    """Width and height from a JPEG's frame header, None when it is not a whole JPEG."""
    if data[:2] != b"\xff\xd8" or data[-2:] != b"\xff\xd9":
        return None
    at = 2
    while at + 9 < len(data) and data[at] == 0xFF:
        marker = data[at + 1]
        if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
            height, width = struct.unpack(">HH", data[at + 5:at + 9])
            return width, height
        at += 2 + struct.unpack(">H", data[at + 2:at + 4])[0]
    return None


def problems(look_id: str, look, walls: set[str], motions: set[str]) -> list[str]:
    """What is wrong with one look, in words. Empty when it can go in."""
    if not ID.fullmatch(look_id):
        return [f"{look_id}: an id is small letters, digits and dashes, 40 at most"]
    if not isinstance(look, dict):
        return [f"{look_id}: not a look"]
    out = [f"{k}: not part of a look file" for k in look if k not in META + ("settings",)]
    for key in ("name", "by"):
        value = look.get(key)
        if not isinstance(value, str) or not value.strip() or value != value.strip() or len(value) > 40 or not value.isprintable():
            out.append(f"{key}: one line of 1 to 40 characters")
    for key in ("rev", "needs"):
        if key in look and (type(look[key]) is not int or look[key] < 1):
            out.append(f"{key}: a whole number from 1")
    if "wallpaper" in look and look["wallpaper"] not in walls:
        out.append(f"wallpaper {look['wallpaper']!r}: not in Wallpapers/manifest.json")
    if "motion" in look:
        if look["motion"] not in motions:
            out.append(f"motion {look['motion']!r}: not in Motion/live-feed.json")
        if "wallpaper" not in look:
            out.append("motion: needs a wallpaper too, for TVs too light to play it")
    settings = look.get("settings")
    if not isinstance(settings, dict) or not settings:
        return [f"{look_id}: {p}" for p in out + ["settings: none"]]
    for key, entry in settings.items():
        if not is_key(key):
            out.append(f"{key}: not a setting a look may change")
        elif not isinstance(entry, dict) or set(entry) != {"t", "v"} or entry["t"] not in TYPES:
            out.append(f"{key}: not a value")
        elif not isinstance(entry["v"], TYPES[entry["t"]]) or (entry["t"] != "b" and isinstance(entry["v"], bool)):
            out.append(f"{key}: {entry['v']!r} is not of type {entry['t']}")
        elif entry["t"] == "s" and len(entry["v"]) > TEXT_MAX:
            out.append(f"{key}: too long")
    for key in ("font_headline", "font_body"):
        if settings.get(key, {}).get("v") == "CUSTOM":
            out.append(f"{key}: an imported font is not part of a look")
    if pictured(settings):
        out.append("widget_looks: a widget's own picture is not part of a look")
    data = (PREVIEWS / f"{look_id}.jpg").read_bytes() if (PREVIEWS / f"{look_id}.jpg").is_file() else None
    if data is None:
        out.append("no preview")
    elif jpeg_size(data) != (1280, 720):
        out.append("preview: a 1280x720 JPEG")
    elif len(data) > PREVIEW_MAX:
        out.append(f"preview: over {PREVIEW_MAX // 1024} KB")
    return [f"{look_id}: {p}" for p in out]


def pictured(settings: dict) -> bool:
    return any(len(w.split("/")) > 10 and w.split("/")[10] for w in str(settings.get("widget_looks", {}).get("v", "")).split(","))


def load() -> tuple[list[tuple[str, dict]], list[str]]:
    walls, motions = wallpapers(), loops()
    looks, wrong = [], []
    for path in sorted(SOURCES.glob("*.json")):
        try:
            look = read(path)
        except ValueError as error:
            wrong.append(f"{path.stem}: not JSON ({error})")
            continue
        wrong += problems(path.stem, look, walls, motions)
        looks.append((path.stem, look))
    names = [str(l.get("name", "")).lower() for _, l in looks if isinstance(l, dict)]
    wrong += [f"two looks are called {n!r}" for n in sorted({n for n in names if names.count(n) > 1})]
    ids = {i for i, _ in looks}
    wrong += [f"previews/{p.name}: no such look" for p in sorted(PREVIEWS.glob("*")) if p.suffix != ".jpg" or p.stem not in ids]
    return looks, wrong


def feed(looks: list[tuple[str, dict]]) -> str:
    return json.dumps({
        "gallery": "core-launcher", "v": 1,
        "looks": [{"id": i, **{k: l[k] for k in META if k in l}, "settings": dict(sorted(l["settings"].items()))}
                  for i, l in sorted(looks, key=lambda x: x[1]["name"].lower())],
    }, indent=1, ensure_ascii=False) + "\n"


def add(args) -> None:
    """A look file from the form, with everything that may not be in the gallery taken out."""
    sent = read(Path(args.add))
    if sent.get("app") != "core-launcher" or sent.get("kind") != "look" or not isinstance(sent.get("settings"), dict):
        sys.exit("That file is not a Core look")
    settings = {k: v for k, v in sent["settings"].items() if is_key(k)}
    for key in ("font_headline", "font_body"):
        if settings.get(key, {}).get("v") == "CUSTOM":
            del settings[key]
    if pictured(settings):
        parts = [w.split("/") for w in settings["widget_looks"]["v"].split(",")]
        settings["widget_looks"]["v"] = ",".join("/".join(p[:10]) for p in parts)
    look = {"name": args.name, "by": args.by}
    for key in ("wallpaper", "motion"):
        value = getattr(args, key) or sent.get(key)
        if value:
            look[key] = value
    look["settings"] = settings
    SOURCES.mkdir(parents=True, exist_ok=True)
    (SOURCES / f"{args.id}.json").write_text(json.dumps(look, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    dropped = sorted(set(sent["settings"]) - set(settings))
    print(f"Looks/looks/{args.id}.json written" + (f"; left out: {', '.join(dropped)}" if dropped else ""))
    print(f"Now try it on a TV, save a 1280x720 picture of it as Looks/previews/{args.id}.jpg, and run this again")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--add", metavar="FILE")
    for name in ("id", "name", "by", "wallpaper", "motion"):
        parser.add_argument(f"--{name}")
    args = parser.parse_args()
    if args.add:
        if not (args.id and args.name and args.by) or not ID.fullmatch(args.id):
            sys.exit("--add needs --id (small letters, digits, dashes), --name and --by")
        add(args)
        return 0
    looks, wrong = load()
    if wrong:
        print("\n".join(f"::error::{w}" for w in wrong))
        return 1
    text = feed(looks)
    if len(text.encode("utf-8")) > FEED_MAX:
        print("::error::gallery.json is longer than Core reads")
        return 1
    if args.check:
        if not FEED.is_file() or FEED.read_text(encoding="utf-8") != text:
            print("::error::Looks/gallery.json is stale: run python tools/build_look_gallery.py")
            return 1
    else:
        FEED.write_text(text, encoding="utf-8", newline="\n")
    print(f"Look gallery OK: {len(looks)} looks")
    return 0


if __name__ == "__main__":
    sys.exit(main())
