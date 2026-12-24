"""The launcher's update prompt shows what is new and what is fixed.

tools/generate_release_metadata.py splits a launcher changelog section into
`new` and `fixed` notes ({title, detail}) for Latestrelease/launcher-version.json;
Updates.notesFrom reads them. A section without `### Fixed` (0.3.2 and
earlier) is all new, and `highlights` stays for betas older than 0.3.3.
"""
from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import generate_release_metadata as gen  # noqa: E402

SAMPLE = """# Changelog

## [1.1.0] — 2026-12-08

### Fixed

- **Updates install.** It stopped at `Installing…`. Then more text.

### New

- **A prompt.** Home shows it.

## [1.0.0] — 2026-12-01

- **Old.** All new.
"""


class LauncherReleaseNotes(unittest.TestCase):
    def notes(self, version):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'CHANGELOG.md'
            p.write_text(SAMPLE, encoding='utf-8')
            return gen.changelog_notes(p, version), gen.changelog_highlights(p, version)

    def test_fixed_and_new_are_split_with_first_sentence_details(self):
        (new, fixed), highlights = self.notes('1.1.0')
        self.assertEqual(fixed, [{'title': 'Updates install', 'detail': 'It stopped at Installing….'}])
        self.assertEqual(new, [{'title': 'A prompt', 'detail': 'Home shows it.'}])
        self.assertEqual(highlights, ['Updates install.', 'A prompt.'])

    def test_a_section_without_headings_is_all_new(self):
        (new, fixed), _ = self.notes('1.0.0')
        self.assertEqual([n['title'] for n in new], ['Old'])
        self.assertEqual(fixed, [])

    def test_no_more_notes_than_the_prompt_has_room_for(self):
        bullets = lambda kind: '\n'.join(f'- **{kind} {i}.** Detail {i}.' for i in range(1, 9))
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'CHANGELOG.md'
            p.write_text(f"## [1.2.0] — 2026-12-24\n\n### New\n\n{bullets('New')}\n\n### Fixed\n\n{bullets('Fix')}\n", encoding='utf-8')
            new, fixed = gen.changelog_notes(p, '1.2.0')
        self.assertEqual([n['title'] for n in new], ['New 1', 'New 2', 'New 3'])
        self.assertEqual([n['title'] for n in fixed], ['Fix 1', 'Fix 2', 'Fix 3'])

    def test_the_real_changelog_has_notes_for_the_app_version(self):
        gradle = (ROOT / 'launcher/app/build.gradle.kts').read_text(encoding='utf-8')
        version = gen.gradle_value(gradle, 'versionName')
        new, fixed = gen.changelog_notes(ROOT / 'launcher/CHANGELOG.md', version)
        self.assertTrue(new or fixed, f'launcher/CHANGELOG.md has no notes for {version}')
        for note in new + fixed:
            self.assertLessEqual(len(note['detail']), gen.MAX_DETAIL)


if __name__ == '__main__':
    unittest.main()
