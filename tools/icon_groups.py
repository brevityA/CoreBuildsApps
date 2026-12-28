#!/usr/bin/env python3
"""Which of the app's filters an icon sits under.

The catalog's `category` is printed on the banner, so it says what the art says
and it cannot be reworked without redrawing the pack. More than half the icons
carry the catch-all APP there. The filters on the app's Home screen are a
separate, smaller set, kept in tools/icon_groups.json:

  by_category  the group every icon of a category goes to
  icons        the exceptions, by drawable name
  new          what the New filter lists: icons added or redrawn since a version

build_icons.py writes the result as R.array.icon_groups, one row per grid tile.
`python tools/icon_groups.py` prints the size of each group.
"""
from __future__ import annotations

import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "tools" / "icon_groups.json"


def load() -> dict:
    return json.loads(SOURCE.read_text(encoding="utf-8"))


def group_of(icon: dict, table: dict) -> str:
    """The filter for one catalog icon. A category with no rule is an error."""
    named = {d: g for g, names in table["icons"].items() for d in names}
    category = icon.get("category") or "APP"
    return named.get(icon["drawable"]) or table["by_category"][category]


def problems(icons: list[dict], table: dict) -> list[str]:
    """Everything wrong with the table for these icons; empty when it is sound."""
    out: list[str] = []
    groups = table["groups"]
    known = {i["drawable"] for i in icons}
    seen: dict[str, str] = {}
    for group, names in table["icons"].items():
        if group not in groups:
            out.append(f"icons: unknown group {group}")
        for name in names:
            if name not in known:
                out.append(f"icons: {name} is not in the catalog")
            if name in seen:
                out.append(f"icons: {name} is in both {seen[name]} and {group}")
            seen[name] = group
    for category, group in table["by_category"].items():
        if group not in groups:
            out.append(f"by_category: {category} names unknown group {group}")
    for name in table["new"]["icons"]:
        if name not in known:
            out.append(f"new: {name} is not in the catalog")
    for category in sorted({i.get("category") or "APP" for i in icons}):
        if category not in table["by_category"]:
            out.append(f"by_category: nothing for {category}")
    return out


def main() -> int:
    icons = json.loads((ROOT / "tools/catalog.json").read_text(encoding="utf-8"))["icons"]
    table = load()
    wrong = problems(icons, table)
    for line in wrong:
        print(line)
    if wrong:
        return 1
    counts = Counter(group_of(i, table) for i in icons)
    for group in table["groups"]:
        print(f"{group:8s}{counts[group]:5d}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
