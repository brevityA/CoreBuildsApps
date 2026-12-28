#!/usr/bin/env python3
"""Other names the icon search answers to.

An app keeps its icon when it is renamed, and people keep typing the old name.
tools/icon_aliases.json lists those names by drawable: former names and the
short ones everyone uses. They are for searching only and are never shown.

build_icons.py writes them as R.array.icon_aliases, one row per grid tile, and
build_gallery.py puts them in the web gallery's search.
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "tools" / "icon_aliases.json"


def load() -> dict[str, list[str]]:
    return json.loads(SOURCE.read_text(encoding="utf-8"))["icons"]


def problems(icons: list[dict], table: dict[str, list[str]]) -> list[str]:
    """Everything wrong with the table for these icons; empty when it is sound."""
    out: list[str] = []
    names = {i["drawable"]: i["name"] for i in icons}
    for drawable, aliases in table.items():
        if drawable not in names:
            out.append(f"{drawable} is not in the catalog")
            continue
        if not aliases:
            out.append(f"{drawable} has no names")
        folded = [a.casefold() for a in aliases]
        if len(set(folded)) != len(folded):
            out.append(f"{drawable} lists a name twice")
        for alias in aliases:
            if not alias.strip() or alias != alias.strip() or "|" in alias:
                out.append(f"{drawable}: bad name {alias!r}")
            if alias.casefold() == names[drawable].casefold():
                out.append(f"{drawable}: {alias} is already its name")
    return out
