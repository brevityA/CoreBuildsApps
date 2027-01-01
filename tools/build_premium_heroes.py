#!/usr/bin/env python3
"""The Core Premium page's pictures: app/src/play/assets/premium/<name>.jpg.

One for each extra (Plus.Extra's key), one for the page itself and one for when
Google Play does not answer, each cut down from a wall in Wallpapers/. The page
shows them at 660 x 372 dp, which is 1320 pixels wide on a 1080p panel. Only the
Google Play build has the page, so only it bundles them.

    python tools/build_premium_heroes.py
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/play/assets/premium"
SIZE = (1320, 744)

HEROES = {
    "offer": "series-16-aurum/corebuilds-169-sunburst.png",
    "away": "series-16-aurum/corebuilds-179-eclipse.png",
    "walls": "series-15-spectra/corebuilds-168-moonbow.png",
    "loop": "series-9-deep-space/corebuilds-85-event-horizon.png",
    "night": "series-9-deep-space/corebuilds-96-dark-side-moon.png",
    "projectivy": "series-15-spectra/corebuilds-160-soap-film.png",
    "priority": "series-15-spectra/corebuilds-159-hex-lens.png",
    "requests": "series-15-spectra/corebuilds-163-light-pillars.png",
}


def main() -> None:
    from PIL import Image

    OUT.mkdir(parents=True, exist_ok=True)
    for name, wall in HEROES.items():
        with Image.open(ROOT / "Wallpapers" / wall) as im:
            im.convert("RGB").resize(SIZE, Image.LANCZOS).save(
                OUT / f"{name}.jpg", quality=84, optimize=True, progressive=True)
    print(f"{len(HEROES)} pictures, {sum(p.stat().st_size for p in OUT.glob('*.jpg')) // 1024} KB")


if __name__ == "__main__":
    main()
