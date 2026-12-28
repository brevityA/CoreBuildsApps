#!/usr/bin/env python3
"""
The app's screens as documentation: docs/app-ui-*.png, each with a caption.

The icon pack's frames are the app itself. DocsFramesTest.kt opens every screen
on an example TV under Robolectric and writes build/screens/docs-<frame>.png;
this puts a caption band under each and commits it. Until 2.8.0 this file drew
the screens a second time, by hand, and every redesign had to be made twice.
The Glyphs Pack has no such tests, so its one screen is still drawn here from
its own layout values.

The caption says what is invented (which apps the example TV has), because a
picture that hides its fictions ends up quoted in a release note.

Usage
-----
    ./gradlew :app:testBannersDebugUnitTest --tests '*DocsFramesTest'
    ./gradlew :app:testBannersPlayUnitTest --tests '*DocsFramesTest.catalogue'
    python tools/build_app_ui_mockups.py            # write docs/app-ui-*.png
                                                    #   and docs/app-ui-mockups.json
    python tools/build_app_ui_mockups.py --check    # fail if the committed frames
                                                    #   are not of the sources now
                                                    #   in the tree

--check needs no Android SDK. It hashes everything the frames show (layouts,
values, drawables, fonts, the catalog, the test that arranges the example TV)
and compares the hashes with the ones in docs/app-ui-mockups.json, then checks
that each committed PNG is the one recorded there. Edit a layout without
rendering again and it names the file. It does not re-render: text antialiasing
differs between machines, so fresh pixels prove nothing about the source.
Writing refuses renders older than any of those sources, for the same reason.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from alternates import is_alternate  # noqa: E402

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
RES = ROOT / "app/src/main/res"
FONTS = Path(__file__).resolve().parent / "fonts"
# A 1080p TV is 960dp wide, so one dp is two pixels. sp follows: the pack ships
# no font-scale overrides and a mockup of a 10-foot UI should be measured at
# the density the UI is designed for.
SCALE = 2
W, H = 1920, 1080
CAPTION_H = 64


def dp(value: float) -> int:
    return int(round(value * SCALE))


def _xml(path: Path) -> ET.Element:
    return ET.parse(path).getroot()


def load_dimens() -> dict[str, float]:
    out = {}
    for element in _xml(RES / "values/dimens.xml"):
        if element.tag == "dimen":
            out[element.get("name")] = float((element.text or "0").strip()[:-2] or 0)
    return out


def load_colors() -> dict[str, str]:
    out = {}
    for element in _xml(RES / "values/colors.xml"):
        if element.tag == "color":
            out[element.get("name")] = element.text.strip()
    return out


DIMENS = load_dimens()
COLORS = load_colors()
_FONT_CACHE: dict[tuple[str, int], ImageFont.FreeTypeFont] = {}


def font(role: str, size_sp: float, bold: bool = False) -> ImageFont.FreeTypeFont:
    """role: 'sans' (Outfit, the pack's family) or 'mono' (DejaVu Sans Mono)."""
    px = max(8, dp(size_sp))
    key = (role + ("-bold" if bold else ""), px)
    if key not in _FONT_CACHE:
        path = {
            ("sans", False): FONTS / "Outfit-Bold.ttf",
            ("sans", True): FONTS / "Outfit-ExtraBold.ttf",
            ("mono", False): FONTS / "DejaVuSansMono.ttf",
            ("mono", True): FONTS / "DejaVuSansMono-Bold.ttf",
        }[(role, bold)]
        # Layout engine pinned to BASIC on purpose, and this is the pin that
        # matters. Pillow uses raqm/harfbuzz for shaping and measurement when
        # the wheel can find it, and falls back to FreeType's own advances when
        # it cannot - so whether a runner has libraqm installed changes how wide
        # a string measures, which changes where wrap() breaks a line and where
        # a centred label sits. Same Pillow version, same fonts, same sources,
        # different frames: nine of nine differed between a workspace on CPython
        # 3.11 without raqm and a runner on 3.12, by 2-6% of pixels. BASIC is
        # available everywhere, so the frames are laid out by the same rules on
        # every machine that renders them.
        _FONT_CACHE[key] = ImageFont.truetype(
            str(path), px, layout_engine=ImageFont.Layout.BASIC)
    return _FONT_CACHE[key]


def colour(name: str, alpha: int | None = None) -> tuple:
    """Android resource colors are AARRGGBB; #RRGGBB means opaque."""
    hexed = COLORS[name].lstrip("#")
    if len(hexed) == 8:
        a, hexed = int(hexed[0:2], 16), hexed[2:]
    else:
        a = 255
    rgb = tuple(int(hexed[i:i + 2], 16) for i in (0, 2, 4))
    return rgb + (alpha if alpha is not None else a,)


def rrect(draw: ImageDraw.ImageDraw, box, radius: int, fill=None, outline=None, width=1):
    draw.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)


def text_width(draw: ImageDraw.ImageDraw, s: str, f) -> int:
    return int(draw.textlength(s, font=f))


# What the generator drew, per frame: the machine-independent half of the
# drift check. Text and pasted art are the content; geometry and colour come
# from dimens/colors, which the input hashes already cover.
RECORD: list[str] = []


def draw_text(draw, xy, s, f, fill, anchor="la"):
    RECORD.append("T|{}|{}|{}|{}|{}|{}".format(
        tuple(xy), s, getattr(f, "size", "?"),
        Path(getattr(f, "path", "") or "").name, tuple(fill), anchor))
    draw.text(xy, s, font=f, fill=fill, anchor=anchor)


def wrap(draw, s: str, f, max_width: int) -> list[str]:
    lines, current = [], ""
    for word in s.split(" "):
        trial = f"{current} {word}".strip()
        if text_width(draw, trial, f) <= max_width or not current:
            current = trial
        else:
            lines.append(current)
            current = word
    if current:
        lines.append(current)
    return lines


def caption(img: Image.Image, text: str) -> Image.Image:
    out = Image.new("RGBA", (W, H + CAPTION_H), colour("cb_void"))
    out.paste(img, (0, 0))
    draw = ImageDraw.Draw(out, "RGBA")
    f = font("mono", 10)
    limit = W - dp(DIMENS["cb_gutter_side"])
    while text_width(draw, text, f) > limit:
        text = text[:-2] + "\u2026"
    draw_text(draw, (dp(DIMENS["cb_gutter_side"]) // 2, H + CAPTION_H // 2),
              text, f, colour("cb_slate"), anchor="lm")
    return out


GLYPHS_RES = ROOT / "glyphs/src/main/res"


def _glyphs_values(file: str, tag: str) -> dict[str, str]:
    out = {}
    for element in _xml(GLYPHS_RES / "values" / file):
        if element.tag == tag:
            out[element.get("name")] = re.sub(
                r"\s+", " ", "".join(element.itertext())).strip().replace("\\'", "'")
    return out


def _glyphs_count(xml_file: str, attribute: str) -> int:
    """GlyphsHomeActivity.countItems: <item> rows carrying the attribute,
    alternates left out."""
    # The frame is the Play listing's screenshot, so it counts the Play lists.
    return sum(1 for el in _xml(ROOT / "glyphs/src/play/res/xml" / xml_file).iter("item")
               if el.get(attribute) is not None
               and not is_alternate(el.get(attribute)))


def glyphs_home_frame() -> tuple[Image.Image, str]:
    """GlyphsHomeActivity on glyphs_home.xml, the package's only screen, with
    the button focused as it is on entry (<requestFocus/>). Every size, colour
    and string is read from the glyphs/ module, and the counts are counted the
    way the activity counts them."""
    text = _glyphs_values("strings_home.xml", "string")
    dimen = {k: float(v[:-2]) for k, v in _glyphs_values("dimens.xml", "dimen").items()}
    hexes = _glyphs_values("colors.xml", "color")

    def rgb(name: str) -> tuple:
        h = hexes[name].lstrip("#")
        return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (255,)

    img = Image.new("RGBA", (W, H), rgb("glyphs_night"))
    draw = ImageDraw.Draw(img, "RGBA")
    x, y = dp(dimen["glyphs_home_pad_h"]), dp(dimen["glyphs_home_pad_v"])
    width = W - 2 * x
    gap, lead = dp(dimen["glyphs_home_gap"]), dp(dimen["glyphs_home_leading"])

    def block(s: str, size: float, colour_name: str, bold: bool = False) -> None:
        nonlocal y
        f = font("sans", size, bold=bold)
        for line in wrap(draw, s, f, width):
            draw_text(draw, (x, y), line, f, rgb(colour_name))
            y += dp(size) + int(dp(size) * 0.25) + lead

    block(text["glyphs_home_title"], dimen["glyphs_home_title"], "glyphs_ink", bold=True)
    y += gap
    icons = _glyphs_count("drawable.xml", "drawable")
    components = _glyphs_count("appfilter.xml", "component")
    counts = text["glyphs_home_counts"].replace("%1$d", str(icons)).replace("%2$d", str(components))
    block(counts, dimen["glyphs_home_counts"], "glyphs_cyan")
    y += gap
    block(text["glyphs_home_body"], dimen["glyphs_home_body"], "glyphs_slate")
    y += dp(dimen["glyphs_home_button_gap"])

    # The button: wrap_content with a 320dp minimum, cyan fill while focused,
    # CTA ink text (drawable/glyphs_button_bg.xml, color/glyphs_button_text.xml).
    f_btn = font("sans", dimen["glyphs_home_button_text"])
    label = text["glyphs_home_open"]
    bw = max(dp(dimen["glyphs_home_button_w"]),
             text_width(draw, label, f_btn) + 2 * dp(dimen["glyphs_home_button_pad"]))
    bh = dp(dimen["glyphs_home_button_h"])
    rrect(draw, [x, y, x + bw, y + bh], dp(dimen["glyphs_home_radius"]), fill=rgb("glyphs_cyan"))
    draw_text(draw, (x + bw // 2, y + bh // 2), label, f_btn, rgb("glyphs_cta_ink"), anchor="mm")
    y += bh + gap

    block(text["glyphs_home_hint"], dimen["glyphs_home_hint"], "glyphs_slate")
    y += gap
    for part in text["glyphs_home_privacy"].split("\\n"):
        block(part, dimen["glyphs_home_hint"], "glyphs_slate")
    note = (f"Glyphs Pack home: counts from its drawable.xml ({icons}) and "
            f"appfilter.xml ({components}), button focused; Outfit stands in for "
            f"the system sans")
    return img, note


# A fixed string, measured in every font the frames used. Neither a source nor
# a drawn label: the rasteriser's opinion of its own metrics. When two machines
# disagree about a frame this is what separates "a source moved" from "the
# layout engine moved", which are different failures with different fixes.
METRIC_PROBE = "Handgloves 943 \u00b7 components \u2014 Wi"


def metrics_probe() -> dict[str, float]:
    """{font@px: width of METRIC_PROBE}. Call after rendering, so every font
    the frames actually used is in the cache."""
    scratch = ImageDraw.Draw(Image.new("RGB", (8, 8)))
    return {
        f"{role}@{px}": round(scratch.textlength(METRIC_PROBE, font=f), 3)
        for (role, px), f in sorted(_FONT_CACHE.items())
    }


def environment() -> str:
    """The renderer's identity: what a byte comparison is actually between."""
    import platform
    parts = [f"python {platform.python_version()}"]
    try:
        from PIL import features
        parts.append(f"freetype {features.version('freetype2')}")
        parts.append(f"layout {'raqm' if features.check('raqm') else 'basic'}")
    except Exception:
        pass
    for mod, attr in (("PIL", "__version__"), ("qrcode", "__version__"),
                      ("fontTools", "version"), ("resvg_py", "__version__")):
        try:
            parts.append(f"{mod} {getattr(__import__(mod), attr, 'installed')}")
        except Exception:
            parts.append(f"{mod} absent")
    return ", ".join(parts)


SCREENS = ROOT / "app/build/screens"
EXAMPLE = ("The real screen, rendered on an example TV: Projectivy as Home, Core Builds' own apps, "
           "and invented ones without an icon")

# (frame, caption) for every screen DocsFramesTest.kt renders.
APP_FRAMES = [
    ("catalogue", EXAMPLE),
    ("catalogue-update", EXAMPLE + "; the update is invented"),
    ("catalogue-play", EXAMPLE + "; the Google Play build"),
    ("wallpapers", "The real screen, rendered on a 1080p TV"),
    ("settings", EXAMPLE),
    ("settings-display", EXAMPLE),
    ("faq", "The real screen, rendered on a 1080p TV"),
    ("auditor", EXAMPLE),
    ("auditor-qr", EXAMPLE + "; the code is real and opens an example request"),
    ("inspector", EXAMPLE),
    ("suite", EXAMPLE),
    ("launcher-compat", EXAMPLE),
]
GLYPHS_FRAME = "app-ui-glyphs-home.png"
FRAMES = [f"app-ui-{name}.png" for name, _ in APP_FRAMES] + [GLYPHS_FRAME]

# Everything a frame shows, as globs relative to the repo root.
APP_GLOBS = (
    "tools/catalog.json",
    "app/src/main/assets/version.json",
    "app/src/main/assets/appfilter.xml",
    "app/src/main/assets/manifest/wallpapers.json",
    "app/src/main/res/layout/*.xml",
    "app/src/main/res/values/*.xml",
    "app/src/main/res/drawable/*.xml",
    "app/src/main/res/color/*.xml",
    "app/src/main/res/font/*",
    "app/src/play/res/values/icon_pack.xml",
    "app/src/test/java/tv/corebuilds/iconpack/screens/DocsFramesTest.kt",
)
OTHER_GLOBS = (
    "tools/build_app_ui_mockups.py",
    "tools/fonts/*.ttf",
    "glyphs/src/main/res/layout/*.xml",
    "glyphs/src/main/res/values/*.xml",
    "glyphs/src/main/res/xml/*.xml",
    "glyphs/src/play/res/xml/*.xml",
)
MANIFEST = DOCS / "app-ui-mockups.json"


def sources(globs) -> list[Path]:
    return [p for g in globs for p in sorted(ROOT.glob(g)) if p.is_file()]


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def input_hashes() -> dict[str, str]:
    """{relative path: sha256} for every source the frames show."""
    return {p.relative_to(ROOT).as_posix(): digest(p.read_bytes())
            for p in sources(APP_GLOBS + OTHER_GLOBS)}


def png(img: Image.Image, note: str) -> bytes:
    buf = io.BytesIO()
    caption(img, note).convert("RGB").save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def glyphs_frame() -> tuple[bytes, str]:
    """(png bytes, digest of what was drawn) for the Glyphs Pack's screen."""
    RECORD.clear()
    img, note = glyphs_home_frame()
    return png(img, note), digest(("\n".join(RECORD) + "\n" + note).encode("utf-8"))


def write() -> int:
    newest = max(sources(APP_GLOBS), key=lambda p: p.stat().st_mtime)
    blobs: dict[str, bytes] = {}
    for name, note in APP_FRAMES:
        shot = SCREENS / f"docs-{name}.png"
        if not shot.exists() or shot.stat().st_mtime < newest.stat().st_mtime:
            print(f"{shot.relative_to(ROOT).as_posix()} is missing or older than "
                  f"{newest.relative_to(ROOT).as_posix()}: run DocsFramesTest first (see --help in the docstring)")
            return 1
        blobs[f"app-ui-{name}.png"] = png(Image.open(shot).convert("RGB"), note)
    blobs[GLYPHS_FRAME], drawn = glyphs_frame()
    for name in FRAMES:
        (DOCS / name).write_bytes(blobs[name])
        print(f"wrote docs/{name} ({len(blobs[name]) // 1024} KB)")
    MANIFEST.write_text(json.dumps({
        "note": "Which sources the frames in docs/ show, and which PNG each one is. "
                "Written by build_app_ui_mockups.py; never hand-edit.",
        "generator": "tools/build_app_ui_mockups.py",
        "inputs": input_hashes(),
        "metrics": metrics_probe(),
        "renderer": environment(),
        "glyphs_structure": drawn,
        "frames": {name: digest(blobs[name]) for name in FRAMES},
    }, indent=2, sort_keys=True) + "\n", encoding="utf-8", newline="\n")
    return 0


def problems() -> list[str]:
    if not MANIFEST.exists():
        return ["docs/app-ui-mockups.json is missing: nothing says what the frames show"]
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    out: list[str] = []
    was, now = manifest.get("inputs", {}), input_hashes()
    for label, names in (
        ("sources changed since the frames were rendered", [k for k in was if k in now and was[k] != now[k]]),
        ("sources the committed frames never saw", [k for k in now if k not in was]),
        ("sources that no longer exist", [k for k in was if k not in now]),
    ):
        if names:
            out.append(f"{label}: {sorted(names)}")
    recorded = manifest.get("frames", {})
    for name in FRAMES:
        path = DOCS / name
        if not path.exists():
            out.append(f"{name} is missing from docs/")
        elif digest(path.read_bytes()) != recorded.get(name):
            out.append(f"{name} is not the picture recorded in the manifest")
        else:
            with Image.open(path) as img:
                if img.size != (W, H + CAPTION_H):
                    out.append(f"{name} is {img.size}, not a {W}x{H} panel with its caption")
    stale = sorted(set(recorded) - set(FRAMES))
    if stale:
        out.append(f"the manifest lists frames nothing builds: {stale}")
    _, drawn = glyphs_frame()
    if manifest.get("glyphs_structure") != drawn:
        out.append(f"{GLYPHS_FRAME} does not depict what the sources now say")
    if manifest.get("metrics") != metrics_probe():
        out.append(f"text measures differently here than where {GLYPHS_FRAME} was drawn ({environment()})")
    return out


def main(argv: list[str]) -> int:
    if "--check" not in argv:
        return write()
    found = problems()
    for problem in found:
        print("  \u2717 " + problem)
        if os.environ.get("GITHUB_ACTIONS"):
            print(f"::error::{problem[:400]}")
    if found:
        print("Render the screens and run: python tools/build_app_ui_mockups.py")
        return 1
    print(f"mockups ok - {len(FRAMES)} frames show the {len(input_hashes())} sources in the tree")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
