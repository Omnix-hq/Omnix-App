import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from release_plan import merged_pr, next_version, plan


class ReleaseTests(unittest.TestCase):
    def test_merge_only(self):
        pr = dict(base={"ref": "main"}, merged_at="today", merge_commit_sha="abc")
        self.assertEqual(merged_pr([pr], "abc"), pr)
        for change in (dict(merged_at=None), dict(base={"ref": "other"}), dict(merge_commit_sha="def")):
            self.assertIsNone(merged_pr([pr | change], "abc"))
        self.assertIsNone(merged_pr([], "abc"))

    def test_precedence_and_numeric_order(self):
        def bump(*labels):
            return next_version("0.2.1", ["v0.2.9", "v0.2.10", "v3.0.0-rc1"], set(labels), ["src/app"])
        self.assertEqual(bump(), "0.2.11")
        self.assertEqual(bump("bug"), "0.2.11")
        self.assertEqual(bump("feature", "fix"), "0.3.0")
        self.assertEqual(bump("enhancement", "breaking-change"), "1.0.0")
        self.assertIsNone(bump("skip-release", "breaking-change"))

    def test_docs_and_mixed_changes(self):
        files = ["README.md", "docs/image.png"]
        self.assertIsNone(next_version("0.2.1", [], set(), files))
        self.assertEqual(next_version("0.2.1", ["v0.1.5"], set(), files + ["src/a"]), "0.2.2")

    @patch("release_plan.api_pages")
    @patch("release_plan.output")
    def test_skip_old_merge_and_release_once(self, output, api):
        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "output"
            package = Path(folder) / "package.json"
            package.write_text('{"version":"0.2.1"}')
            pr = dict(number=17, labels=[{"name": "Feature"}], base={"ref": "main"},
                      merged_at="today", merge_commit_sha="abc")
            api.side_effect = [[pr], [pr], [{"filename": "src/feature"}]]
            output.side_effect = ["abc", "v0.3.0", "abc", "", "v0.2.3"]
            with patch.dict(os.environ, GITHUB_SHA="abc", GITHUB_REF="refs/heads/main",
                            GITHUB_OUTPUT=str(target)), patch("release_plan.PACKAGE", package):
                plan()
                self.assertFalse(target.exists())
                plan()
                self.assertEqual(target.read_text(), "version=0.3.0\n")

    def test_stamp_all_app_manifests(self):
        import shutil
        import subprocess
        import sys

        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as folder:
            for name in ("package.json", "package-lock.json", "src-tauri/tauri.conf.json",
                         "src-tauri/Cargo.toml", "src-tauri/Cargo.lock", "scripts/prepare_release.py",
                         "src-tauri/gen/android/app/build.gradle.kts", "src-tauri/gen/apple/project.yml",
                         "src-tauri/gen/apple/omnix_iOS/Info.plist"):
                target = Path(folder) / name
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy(root / name, target)
            subprocess.run([sys.executable, "-B", root / "scripts/stamp_release.py", "1.2.3", "3000"],
                           cwd=folder, check=True)
            subprocess.run([sys.executable, "scripts/prepare_release.py", "--tag", "v1.2.3"],
                           cwd=folder, check=True)
