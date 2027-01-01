#!/usr/bin/env python3
"""
Core Builds Icon Pack — 16:9 banner generator.

Built on the composition grammar measured from Projectivy Icon Pack 1.1.9
(1002 icons at 320x180 RGBA), then re-expressed in Core Builds' visual
language. What was measured from their pack, over a 150-icon sample:

    canvas          320 x 180 RGBA (16:9)
    ink bounding    median 78% of width, 43% of height
    padding         median 35px left/right, ~51px top/bottom (on 320x180)
    centring        dead centre, both axes (median offset 0.0px)
    ink coverage    ~12% of the canvas — these read as marks, not blocks
    composition     glyph + wordmark side by side, or wordmark alone

Those are their structural rules and they are sound for a 10-foot UI. What we
keep is the Core Builds identity: original rounded-line glyphs, one accent,
one stroke-letter label/category lockup. Vendor artwork is reference material,
not a second icon style. Colour and provenance remain in tools/catalog.json.

No pack branding appears on any banner. Their DAZN icon is just DAZN; a
"CORE BUILDS" label on someone else's card is noise. The brand reads through
geometry and accent colour.

Writes:
  assets/banners/<drawable>.svg                    1280x720 master (4x)
  app/src/main/res/drawable-nodpi/<d>_banner.webp  320x180 RGBA lossless WebP
  app/src/main/res/values/banner_aliases.xml       dup-name -> canonical art
"""
import argparse
import json
import os
import sys
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from glyphs import (GLYPHS, apply_gradient, apply_secondary, classic_fit,  # noqa: E402
                    family_body, monoline)
from icon_style import display_accent  # noqa: E402
from glyphs import (GLYPHS, letter_body, stroke_label, stroke_label_width,  # noqa: E402
                    stroke_lockup, _settle)
from drawable_art import (ART_EXT, BRANDING_PNGS, alias_identical,
                          write_aliases_file)  # noqa: E402
import alternates  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "tools" / "catalog.json"
SVG_DIR = ROOT / "assets" / "banners"
PNG_DIR = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"
VAL_DIR = ROOT / "app" / "src" / "main" / "res" / "values"

# Master grid is 4x the 320x180 target so the downscale stays crisp.
W, H = 1280, 720
PNG_W, PNG_H = 320, 180

# The reference pack's measured median is 78% x 43%. Support feedback first
# approved a +10% increase; a further +5% step keeps the lockup within the
# 90% safe limit while giving the mark and name a little more shelf presence.
INK_W = W * 0.882         # first approved: 84%; follow-up: +5% width budget

GLYPH_H = 416             # v2.1.1: 360; cumulative +15.6% mark-height cap
GAP = 80                  # space between the glyph's INK and the wordmark.
                          # Until 1.9.4 this was 46 from the glyph's 512 grid
                          # box, so the visible gap was 46 plus whatever
                          # empty grid the glyph left on its right: 71 to 193
                          # units across the pack (18-48px at 320). 80 is the
                          # old median visible gap, now the same on every card.
HALF_STROKE = 16          # grid units the primary monoline stroke overhangs
METRICS = ROOT / "tools" / "glyph_metrics.json"
_INK = None


def glyph_ink_x(glyph):
    """(left, right) of a glyph's drawn ink on its 512 grid, after the
    committed classic fit, so the lockup is spaced by what is drawn rather
    than by the grid box around it. Geometry comes from the committed
    metrics (tools/glyph_metrics.json), keeping this a pure function of
    committed files; a glyph with no metrics falls back to the full grid."""
    global _INK
    if _INK is None:
        _INK = json.loads(METRICS.read_text(encoding="utf-8"))["metrics"]
    box = _INK.get(glyph)
    if box is None:
        return 0.0, 512.0
    x0, _y0, x1, _y1 = box
    fit_body = classic_fit(glyph, "")
    if fit_body:
        # classic_fit maps the ink centre to 256 and scales about it.
        import re
        scale = float(re.search(r"scale\(([\d.]+)\)", fit_body).group(1))
        half = scale * (x1 - x0) / 2
        return 256 - half - HALF_STROKE, 256 + half + HALF_STROKE
    return x0 - HALF_STROKE, x1 + HALF_STROKE
INK = "#E6EDF3"           # Brand Guide §03
CARD = "#151923"          # the grid card, also the fallback back fill
# No rail since 2.0.1. Banners carried a 16px accent bar down the left edge
# from 1.x; users read it as clutter beside the mark. The glyph and the
# icon-coloured kicker still give colour-sampling launchers (Monet's
# navigation glow) the icon's own hue to read.
KICKER = 46               # category line size, in the name's em units
KICK_CAP = 34             # its cap height: a label, a step under the name
KICK_WEIGHT = 9           # its stroke
KICK_TRACK = .6           # letter gap as a share of the cap: tracked out so
                          # the category reads as a label, not a second name.
                          # Until 2.0.0 this constant existed (as 7.0px) but
                          # nothing applied it, so VOD/LIVE/SPORT set tight in
                          # the same bold as the name and competed with it.


# Banner labels are drawn in the icons' own stroke letters (2.0.0).
#
# Until 2.0.0 the name was Outfit Bold beside a monoline glyph: a solid sans
# next to a drawn line, two voices on one card. The name now uses the same
# _STROKE_LETTERS skeleton as every letter inside the icons, a step lighter
# than the glyph's stroke so the mark still leads (glyphs.stroke_label_metrics).
# The two support-led scale steps raise the mark/name caps; the fit solver keeps
# long labels inside the safe area while category and gap remain fixed.


def _measure(text, size):
    """Width of `text` at `size` in the stroke-letter label."""
    return stroke_label_width(text, size)


def esc(s):
    return (s.replace("&", "&amp;").replace("<", "&lt;")
             .replace(">", "&gt;").replace('"', "&quot;"))


MAX_TYPE = 143             # v2.1.1: 124; cumulative +15.3%, fit still governs names
MIN_TYPE = 71              # corresponding minimum after the follow-up +5% step


def split_name(name):
    """
    Break a long name across two lines at its most balanced space.

    Shrinking "Projectivy Launcher" to 54px to fit one line made it a third
    the size of "VLC" on the neighbouring card — a 3.5x spread across the set,
    which reads as inconsistent in a row. Two lines keeps every wordmark in
    the same optical range.
    """
    if len(name) <= 11:
        return [name]
    if " " not in name:
        # No space to break on (e.g. "Xtreamplayeranddownloader"). Long
        # single tokens blew past the 90% safe-area limit because fit_type
        # can only shrink to MIN_TYPE. Split near the middle instead.
        if len(name) > 16:
            k = len(name) // 2
            return [name[:k], name[k:]]
        return [name]
    words = name.split()
    best, gap = None, 10 ** 9
    for k in range(1, len(words)):
        a, b = " ".join(words[:k]), " ".join(words[k:])
        if abs(len(a) - len(b)) < gap:
            best, gap = (a, b), abs(len(a) - len(b))
    return list(best)


def fit_type(lines):
    """Largest size at which every line fits the wordmark column."""
    budget = INK_W - GLYPH_H - GAP
    size = MAX_TYPE
    while size > MIN_TYPE and max(_measure(l, size) for l in lines) > budget:
        size -= 2
    return size


def hex_host(cx, cy, r, color):  # retired in style AA
    """
    UNUSED. Kept for reference only.

    Google's TV icon guidance: "Avoid adding any border around the logo as
    they get cropped and create unpolished visuals." Style AA drops the host.

    Original note:
    Concept F's container: the brand's point-up hexagon (§02 — the stance is
    load-bearing, never rotated), tinted in the app's own accent.

    Deliberately a light wash plus a hairline. At full strength across 81
    icons a row reads as "hexagons" before it reads as apps, which is the
    generic trap. At this weight it hosts the mark without becoming it.
    """
    import math
    pts = " ".join(
        f"{cx + r * math.cos(math.radians(60 * i - 90)):.1f},"
        f"{cy + r * math.sin(math.radians(60 * i - 90)):.1f}"
        for i in range(6))
    return (f'<polygon points="{pts}" fill="{color}" fill-opacity="0.10" '
            f'stroke="{color}" stroke-opacity="0.42" stroke-width="7" '
            f'stroke-linejoin="round"/>')


def glyph_paint(glyph, accent, *, monochrome=False, gradient=None, mark=None,
                style=None, secondary=None):
    """The glyph body in its catalog paint: flat accent, gradient or duotone.

    One place for the three treatments so the banner and the square icon
    (glyphs.render_svg) cannot drift apart.
    """
    body = monoline(family_body(glyph, accent, mark, style))
    if monochrome:
        return body
    if secondary:
        body = apply_secondary(body, accent, secondary)
    if gradient:
        body = apply_gradient(body, accent, gradient)
    return body


def render(name, glyph, accent, category=None, *, monochrome=False,
         gradient=None, mark=None, style=None, secondary=None):
    """
    Centred glyph + wordmark, with the Core Builds signature:

      * an uppercase mono category kicker above the name (concept H)
      * the same single-accent rounded-line glyph as the square icon

    `mark` carries the catalog's adaptive wordmark token so the glyph bubble
    sets the same short type as the square icon beside the full name.

    Concepts E/G/I were rejected: their signal lives in the card BACKGROUND,
    which we do not own — these PNGs are transparent and Projectivy draws
    whatever colour the user picked behind them. Kicker, name and glyph are
    all drawn ink, so they survive any card colour.
    """
    accent = display_accent(accent, monochrome=monochrome)
    lines = split_name(name)
    size = fit_type(lines)
    text_w = max(_measure(l, size) for l in lines)
    scale = GLYPH_H / 512
    # Lay the lockup out by the glyph's drawn ink, not its grid box: the same
    # GAP between mark and name on every card, whatever the mark's shape.
    ink_l, ink_r = glyph_ink_x(glyph)
    glyph_w = (ink_r - ink_l) * scale
    total = glyph_w + GAP + text_w

    ink_x = (W - total) / 2
    start_x = ink_x - ink_l * scale

    gy = (H - GLYPH_H) / 2
    tx = ink_x + glyph_w + GAP

    lead = size * 1.08
    has_kick = bool(category)
    # Kicker sits above the name; drop the block so the pair stays centred.
    shift = (KICKER * 0.85) / 2 if has_kick else 0

    if len(lines) == 1:
        baselines = [H / 2 + size * 0.355 + shift]
    else:
        top = H / 2 - lead / 2 + size * 0.355 + shift
        baselines = [top, top + lead]

    spans = ""
    if has_kick:
        ky = baselines[0] - size * 0.92 - 10
        # The category kicker (VOD, STREAM, LIVE...) wears the icon's own
        # colour. It used to be one fixed cyan on every card, so a
        # colour-sampling launcher (Monet's navigation glow) could read cyan
        # off a red, violet or green banner. The already-normalised primary
        # accent keeps glyph and kicker one colour story; a duotone's
        # second colour stays inside the mark. The app name stays light ink.
        kick_paths, _ = stroke_label([category], KICK_CAP / .7, tx, [ky + 2], accent,
                                     weight=KICK_WEIGHT, gap=KICK_CAP * KICK_TRACK)
        spans += kick_paths + "\n  "

    name_paths, _ = stroke_label(lines, size, tx, baselines, INK)
    spans += name_paths

    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" '
        f'viewBox="0 0 {W} {H}">\n'
        f'  <g transform="translate({start_x:.0f},{gy:.0f}) '
        f'scale({scale:.5f})">{classic_fit(glyph, glyph_paint(glyph, accent, monochrome=monochrome, gradient=gradient, mark=mark, style=style, secondary=secondary))}</g>\n'
        f'  {spans}</svg>\n'
    )


def render_glyph_only(glyph, accent, *, monochrome=False, gradient=None,
                      mark=None, style=None, secondary=None):
    """Mark-only variant — used when a name adds nothing (e.g. Core Builds)."""
    accent = display_accent(accent, monochrome=monochrome)
    box = 380
    scale = box / 512
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" '
        f'viewBox="0 0 {W} {H}">\n'
        f'  <g transform="translate({(W - box) / 2:.0f},{(H - box) / 2:.0f}) '
        f'scale({scale:.5f})">{glyph_paint(glyph, accent, monochrome=monochrome, gradient=gradient, mark=mark, style=style, secondary=secondary)}</g>\n'
        f'</svg>\n'
    )


WORDMARK_W, WORDMARK_H = 600, 360   # ink budget of a wordmark-only banner
WORDMARK_SCALE = 1.25               # and the most a mark may grow to fill it
LINE_W = 860                        # and of a long word set on one line


def one_line(name, glyph):
    """The mark's text on one line, when the square icon had to break a single
    word over two ("tiv/ify"): the 16:9 card has room for the whole word.
    None keeps the square's own drawing, stacked words (HBO max) included."""
    text = (getattr(GLYPHS[glyph], "wm", None) or ("",))[0]
    if "/" not in text or " " in name:
        return None
    joined = text.replace("/", "")
    return joined if joined.casefold() == name.casefold() else name.lower()


def render_wordmark(name, glyph, accent, category=None, *, monochrome=False,
                    gradient=None, secondary=None):
    """The mark under its category line, with no name beside it: for a mark
    that already is the app's name (catalog `banner_style: wordmark`), where
    the standard lockup said it twice ("hulu Hulu")."""
    accent = display_accent(accent, monochrome=monochrome)
    ink_l, ink_r = glyph_ink_x(glyph)
    _x0, top, _x1, bottom = _INK.get(glyph, (0, 0, 512, 512))
    ink_h = bottom - top + 2 * HALF_STROKE
    scale = min(WORDMARK_W / (ink_r - ink_l), WORDMARK_H / ink_h, WORDMARK_SCALE)
    tx, ty = W / 2 - 256 * scale, H / 2 - 256 * scale
    paint = glyph_paint(glyph, accent, monochrome=monochrome, gradient=gradient,
                        secondary=secondary)
    line = one_line(name, glyph)
    if line:
        width, cap_h = LINE_W / WORDMARK_SCALE - 2 * HALF_STROKE, 130
        cap, _gap = _settle(line, width, cap_h)
        drop = .34 if any(ch in "gjpqy" for ch in line) else 0
        ink_h = (letter_body(line) + drop) * cap + 2 * HALF_STROKE
        scale = WORDMARK_SCALE
        tx, ty = W / 2 - 256 * scale, H / 2 - 256 * scale
        paint = monoline(stroke_lockup(line, accent, cap_h=cap_h, max_w=width))
        if gradient:
            paint = apply_gradient(paint, accent, gradient)
    kick = ""
    if category:
        gap = KICK_CAP * KICK_TRACK
        width = stroke_label_width(category, KICK_CAP / .7, gap=gap)
        base = H / 2 - ink_h * scale / 2 - KICK_CAP
        kick, _ = stroke_label([category], KICK_CAP / .7, (W - width) / 2, [base],
                               accent, weight=KICK_WEIGHT, gap=gap)
        kick = f"  {kick}\n"
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" '
        f'viewBox="0 0 {W} {H}">\n'
        f'  <g transform="translate({tx:.0f},{ty:.0f}) '
        f'scale({scale:.5f})">{paint if line else classic_fit(glyph, paint)}</g>\n'
        f'{kick}</svg>\n'
    )


def recentre(svg):
    """
    Rasterise once, measure the real ink box, and shift the lockup so the
    drawn art is exactly centred.

    Glyph grids are not tight to their ink and serif text carries side
    bearings, so geometric centring alone leaves a visible few-px drift —
    obvious when cards sit in a row. Measuring beats estimating.
    """
    try:
        import io
        import re
        from svg_renderer import svg2png
        from PIL import Image
    except (ImportError, OSError):
        return svg

    png = svg2png(bytestring=svg.encode(),
                  output_width=W, output_height=H,
                  background_color=None)
    bbox = Image.open(io.BytesIO(png)).convert("RGBA").getchannel("A").getbbox()
    if not bbox:
        return svg
    l, t, r, b = bbox
    dx = (W - (l + r)) / 2
    dy = (H - (t + b)) / 2
    if abs(dx) < 0.5 and abs(dy) < 0.5:
        return svg
    body = svg.split(">", 1)[1].rsplit("</svg>", 1)[0]
    head = svg.split(">", 1)[0] + ">"
    return (f'{head}\n  <g transform="translate({dx:.1f},{dy:.1f})">'
            f'{body}</g>\n</svg>\n')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--all", action="store_true",
                    help="accepted for compatibility; every icon always builds")
    ap.parse_args()

    data = json.loads(CATALOG.read_text(encoding="utf-8"))
    icons = sorted(data["icons"], key=lambda i: i["name"].lower())

    # Every icon gets a banner, unconditionally. Banners are what appfilter
    # maps to, so a partial run would point the mapping at drawables that do
    # not exist and those apps would fall back to their stock icon.
    targets = icons

    SVG_DIR.mkdir(parents=True, exist_ok=True)
    for i in targets:
        mono = i.get("color_note") == "monochrome"
        if i.get("banner_style") == "glyph":
            svg = render_glyph_only(i["glyph"], i["color"], monochrome=mono,
                                    gradient=i.get("gradient"),
                                    mark=i.get("mark"),
                                    style=i.get("mark_style"),
                                    secondary=i.get("secondary"))
            # Wordmark marks are not ink-centred on the 512 grid either; the
            # banner centring audit holds them to the same 3px tolerance.
            svg = recentre(svg)
        elif i.get("banner_style") == "wordmark":
            svg = recentre(render_wordmark(
                i["name"], i["glyph"], i["color"], i.get("category"), monochrome=mono,
                gradient=i.get("gradient"), secondary=i.get("secondary")))
        else:
            # banner_glyph overrides the square icon's mark on the 16:9 card
            # (e.g. TizenTube: banner carries the emblem's tip dot).
            svg = render(i.get("banner_name", i["name"]), i.get("banner_glyph", i["glyph"]), i["color"],
                         i.get("category"), monochrome=mono,
                         gradient=i.get("gradient"), mark=i.get("mark"),
                         style=i.get("mark_style"),
                         secondary=i.get("secondary"))
            svg = recentre(svg)
        (SVG_DIR / f"{i['drawable']}.svg").write_text(svg, encoding="utf-8")
    print(f"\u2713 banner SVGs written ({len(targets)}/{len(targets)}) "
          f"\u2192 assets/banners/")

    try:
        import io
        from PIL import Image
        from svg_renderer import svg2png
    except (ImportError, OSError):
        print("\u26a0 no SVG rasterizer is available \u2014 art skipped. "
              "Run: pip install -r tools/requirements.txt")
        return 0

    PNG_DIR.mkdir(parents=True, exist_ok=True)
    for i in targets:
        raw = svg2png(
            url=str(SVG_DIR / f"{i['drawable']}.svg"),
            output_width=PNG_W, output_height=PNG_H,
            background_color=None)
        Image.open(io.BytesIO(raw)).save(
            PNG_DIR / f"{i['drawable']}_banner{ART_EXT}", "WEBP", lossless=True)
    print(f"\u2713 banner WebP {PNG_W}x{PNG_H} transparent written "
          f"({len(targets)}/{len(targets)}) \u2192 res/drawable-nodpi/")
    # Alternates (tools/alternates.py): the supplied 16:9 lockup, resampled.
    # Manual-only, so outside the alias pass and every appfilter.
    for d, spec in alternates.entries(data):
        alternates.banner(spec).save(PNG_DIR / f"{d}_banner{ART_EXT}", "WEBP",
                                     lossless=True)
    if alternates.entries(data):
        print(f"\u2713 alternate banners written "
              f"({len(alternates.entries(data))}): "
              + ", ".join(f"{d}_banner" for d, _ in alternates.entries(data)))

    # Identical banners ship once (renamed-app twins); stale banner PNGs go.
    banner_files = [PNG_DIR / f"{i['drawable']}_banner{ART_EXT}" for i in targets]
    banner_files = [f for f in banner_files if f.exists()]
    aliases = alias_identical(banner_files)
    write_aliases_file(VAL_DIR / "banner_aliases.xml", aliases,
                       "tools/build_banners.py")
    for stale in PNG_DIR.glob("*_banner.png"):
        if stale.name not in BRANDING_PNGS:
            stale.unlink()
    print(f"\u2713 banner_aliases.xml written ({len(aliases)} dup names \u2192 "
          f"canonical art); stale banner PNGs removed")
    print(f"\nBanners complete \u2014 {len(targets)} at 16:9, centred lockups "
          f"with the current ~15% mark/name scale vs v2.1.1.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
