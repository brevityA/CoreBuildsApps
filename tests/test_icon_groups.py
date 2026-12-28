#!/usr/bin/env python3
"""Home's filters: every icon in exactly one, in step with the grid.

R.array.icon_groups, icon_new and icon_aliases (the search's other names) are
read by row number next to icon_pack, so an array one short files every later icon under its neighbour's filter. Both
packs are checked: Play leaves icons out and has arrays of its own.
"""
from pathlib import Path
import json
import re
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import icon_aliases  # noqa: E402
import icon_groups  # noqa: E402

CATALOG = json.loads((ROOT / "tools/catalog.json").read_text(encoding="utf-8"))
TABLE = icon_groups.load()
PACKS = {name: ROOT / f"app/src/{name}/res/values/icon_pack.xml" for name in ("main", "play")}
JAVA = ROOT / "app/src/main/java/tv/corebuilds/iconpack"


def arrays(path: Path) -> dict[str, list[str]]:
    return {node.get("name"): [(i.text or "").strip() for i in node]
            for node in ET.parse(path).getroot() if node.tag.endswith("array")}


class IconGroups(unittest.TestCase):
    def test_table_is_sound(self):
        self.assertEqual(icon_groups.problems(CATALOG["icons"], TABLE), [])

    def test_arrays_match_the_table_row_by_row(self):
        want = {i["drawable"]: icon_groups.group_of(i, TABLE) for i in CATALOG["icons"]}
        new = set(TABLE["new"]["icons"])
        for name, path in PACKS.items():
            a = arrays(path)
            pack = a["icon_pack"]
            self.assertGreater(len(pack), 900, name)
            self.assertEqual({len(a[k]) for k in ("icon_names", "icon_groups", "icon_new")}, {len(pack)}, name)
            base = [re.sub(r"_alt\d*$", "", d) for d in pack]
            self.assertEqual(a["icon_groups"], [want[d] for d in base], name)
            for d, b, flag in zip(pack, base, a["icon_new"], strict=True):
                self.assertEqual(flag, "1" if d in new or b in new else "0", f"{name}: {d}")

    def test_other_names_match_the_table_row_by_row(self):
        table = icon_aliases.load()
        self.assertEqual(icon_aliases.problems(CATALOG["icons"], table), [])
        for name, path in PACKS.items():
            a = arrays(path)
            want = ["|".join(table.get(re.sub(r"_alt\d*$", "", d), [])) for d in a["icon_pack"]]
            self.assertEqual([v.replace("\\'", "'") for v in a["icon_aliases"]], want, name)

    def test_home_has_a_filter_for_every_group(self):
        source = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
        for group in TABLE["groups"]:
            self.assertIn(f'"{group}" to ', source)

    def test_a_report_fills_the_forms_own_box(self):
        form = (ROOT / ".github/ISSUE_TEMPLATE/3.feedback.yml").read_text(encoding="utf-8")
        self.assertRegex(form, r"id: feedback\b")
        self.assertIn('"&feedback=" + enc(', (JAVA / "FeedbackActivity.kt").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
