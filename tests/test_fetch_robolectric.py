"""tools/fetch_robolectric.py: the launcher tests' Android jars, fetched whole or not at all."""
import contextlib
import hashlib
import io
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))

import fetch_robolectric as tool  # noqa: E402

GOOD = b"a whole jar"


class FetchRobolectricTest(unittest.TestCase):
    def run_with(self, answer):
        """main() against a made-up Maven Central: (exit code, output, repo, urls asked for)."""
        asked = []

        def urlopen(url, timeout):
            asked.append(url)
            return io.BytesIO(answer(url, asked.count(url)))

        out = io.StringIO()
        with mock.patch.object(tool.urllib.request, "urlopen", urlopen), contextlib.redirect_stdout(out):
            code = tool.main(self.repo, "https://central.invalid", wait=0)
        return code, out.getvalue(), asked

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = Path(folder.name)

    @staticmethod
    def good(url, _count):
        return hashlib.sha512(GOOD).hexdigest().encode() if url.endswith(".sha512") else GOOD

    def test_fetches_everything_once_then_keeps_it(self):
        code, _, asked = self.run_with(self.good)
        self.assertEqual((code, len(asked)), (0, 4 * len(tool.VERSIONS)))
        self.assertEqual(list(self.repo.rglob("*.part")), [])
        code, out, asked = self.run_with(self.good)
        self.assertEqual((code, asked), (0, []))
        self.assertIn("kept", out)

    def test_tries_again_after_a_dropped_connection_and_a_cut_off_file(self):
        def answer(url, count):
            if count == 1 and url.endswith(".jar"):
                raise ConnectionResetError("dropped")
            if count == 2 and url.endswith(".jar"):
                return GOOD[:4]
            return self.good(url, count)

        code, out, _ = self.run_with(answer)
        self.assertEqual(code, 0)
        self.assertIn("(try 3)", out)

    def test_names_the_file_it_cannot_fetch_and_leaves_no_broken_jar(self):
        code, out, _ = self.run_with(lambda url, n: self.good(url, n) if ".jar" not in url or ".sha512" in url else b"no")
        self.assertEqual(code, 1)
        self.assertIn("::error title=Robolectric download::android-all-instrumented-11-", out)
        self.assertEqual(list(self.repo.rglob("*.jar")), [])

    def test_the_list_and_both_caches_match_the_robolectric_the_launcher_uses(self):
        gradle = (ROOT / "launcher/app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('"org.robolectric:robolectric:4.17"', gradle)
        for name in ("core-launcher-prototype-ci.yml", "core-launcher-release.yml"):
            text = (ROOT / ".github/workflows" / name).read_text(encoding="utf-8")
            self.assertEqual(text.count("key: robolectric-4.17-1"), 2, name)
            self.assertLess(text.index("fetch_robolectric.py"), text.index("./gradlew"), name)


if __name__ == "__main__":
    unittest.main()
