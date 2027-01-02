"""The look gallery: what is in it is right, and what may not be in it is refused."""
import copy
import json
import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import build_look_gallery as gallery  # noqa: E402

WALLS, LOOPS = gallery.wallpapers(), gallery.loops()
LAUNCHER = ROOT / "launcher/app/src/main/java/tv/corebuilds/launcher"


class LookGallery(unittest.TestCase):
    def setUp(self):
        self.looks, self.wrong = gallery.load()

    def test_every_look_is_right_and_the_list_is_current(self):
        self.assertEqual([], self.wrong)
        self.assertTrue(self.looks)
        self.assertEqual(gallery.feed(self.looks), gallery.FEED.read_text(encoding="utf-8"))

    def bad(self, **change):
        look_id, look = copy.deepcopy(self.looks[0])
        settings = change.pop("settings", {})
        look.update(change)
        look["settings"].update(settings)
        return gallery.problems(look_id, look, WALLS, LOOPS)

    def test_what_may_not_be_in_a_look_is_refused(self):
        s = lambda v: {"t": "s", "v": v}  # noqa: E731
        for change in (
            {"wallpaper": "https://example.org/x.png"}, {"wallpaper": "../x"}, {"motion": "nope"}, {"name": ""}, {"name": "a\nb"},
            {"by": "x" * 41}, {"rev": 0}, {"rev": True}, {"script": "x"},
            {"settings": {"favourite_order": s("a")}}, {"settings": {"text_scale": {"t": "i", "v": 90}}}, {"settings": {"parental_pin": s("1")}},
            {"settings": {"theme": {"t": "i", "v": "x"}}}, {"settings": {"theme": {"t": "i", "v": True}}}, {"settings": {"theme": "CORE"}},
            {"settings": {"theme": s("x" * 5000)}}, {"settings": {"font_body": s("CUSTOM")}},
            {"settings": {"widget_looks": s("CLOCK/a/b/c/d/e/f/g/h/i/picture")}},
        ):
            self.assertTrue(self.bad(**copy.deepcopy(change)), change)
        self.assertEqual([], self.bad())

    def test_a_cut_short_preview_is_not_a_picture(self):
        data = (gallery.PREVIEWS / f"{self.looks[0][0]}.jpg").read_bytes()
        self.assertEqual((1280, 720), gallery.jpeg_size(data))
        self.assertIsNone(gallery.jpeg_size(data[:-100]))
        self.assertIsNone(gallery.jpeg_size(b""))

    def test_the_form_asks_for_what_the_tool_takes(self):
        form = (ROOT / ".github/ISSUE_TEMPLATE/4.share_a_look.yml").read_text(encoding="utf-8")
        self.assertIn('accept: ".json"', form)
        for field in ("look_name", "made_by", "look_file", "sharing"):
            self.assertIn(f"id: {field}", form)

    def test_keys_match_the_launcher(self):
        # The launcher lives on its own branch until it is merged; there it must agree with this tool.
        share, pages = LAUNCHER / "LookShare.kt", LAUNCHER / "LookGallery.kt"
        if not pages.is_file():
            self.skipTest("no look gallery in the launcher on this branch")
        words = lambda text: set(re.findall(r'"([a-z_0-9]+)"', text))  # noqa: E731
        keys = words(re.search(r"KEYS\s*=\s*(?:setOf|listOf)\((.*?)\n\s*\)", share.read_text(encoding="utf-8"), re.S).group(1))
        theirs = words(re.search(r"THEIRS\s*=\s*setOf\((.*?)\)", pages.read_text(encoding="utf-8"), re.S).group(1))
        self.assertEqual(keys - theirs, gallery.KEYS)
        self.assertIn("4.share_a_look.yml", pages.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
