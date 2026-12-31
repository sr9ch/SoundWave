"""Exercise the tagged source checks without creating tags or building releases."""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class ReleaseNotesTest(unittest.TestCase):
    def check_release(self, tag, *codes):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / 'CHANGELOG.md').write_text('## [2.0.0](url)\nNotes')
            gradle = root / 'android/app/build.gradle.kts'
            gradle.parent.mkdir(parents=True)
            gradle.write_text('versionName = getOrElse("2.0.0")\nversionCode = getOrElse(30)')
            previous = []
            for i, code in enumerate(codes):
                path = root / str(i)
                path.write_text(f'versionCode = getOrElse({code})')
                previous.append(path)
            return subprocess.run([sys.executable, Path(__file__).with_name('release_notes.py').resolve(),
                                   tag, *previous], cwd=root, capture_output=True, text=True)

    def test_preview_on_another_branch_can_have_a_higher_code(self):
        self.assertIn('Increase versionCode', self.check_release('v2.0.0', 28, 31).stderr)
        self.assertIn('Increase versionCode', self.check_release('v2.0.0', 30).stderr)
        self.assertEqual(self.check_release('v2.0.0', 28, 29).stdout, 'Notes\n')

    def test_tag_must_match_source(self):
        self.assertIn('Tag must match', self.check_release('v2.0.0-preview.1').stderr)


if __name__ == '__main__':
    unittest.main()
