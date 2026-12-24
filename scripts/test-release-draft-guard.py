#!/usr/bin/env python3
"""Test immutable public releases and exact-source draft continuation."""

from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import textwrap
import unittest
from unittest.mock import patch

guard = runpy.run_path(str(Path(__file__).resolve().with_name("release-draft-guard.py")))
choose_action = guard["choose_action"]
publish_asset = guard["publish_asset"]
releases_for_tag = guard["releases_for_tag"]
SHA = "a" * 40


def draft(sha=SHA, prerelease=False, assets=None):
    return dict(draft=True, target_commitish=sha, prerelease=prerelease, assets=assets or [])


class ReleaseGuardTest(unittest.TestCase):
    def test_new_release(self):
        self.assertEqual(choose_action([], SHA, "workflow_dispatch", True, False), ("create", []))

    def test_public_skips_both_triggers(self):
        release = dict(draft=False)
        for event in ("push", "workflow_dispatch"):
            with self.subTest(event=event):
                self.assertEqual(choose_action([release], SHA, event, True, False), ("skip", []))

    def test_resume_exact_draft(self):
        assets = [{"name": "already-built.apk"}]
        self.assertEqual(choose_action([draft(assets=assets)], SHA, "workflow_dispatch", True, False),
                         ("resume", assets))

    def test_different_source_channel_or_tag_push_rejected(self):
        for release, event, requested, pre in [
            (draft("b" * 40), "workflow_dispatch", True, False),
            (draft(), "workflow_dispatch", False, False),
            (draft(), "workflow_dispatch", True, True),
            (draft(), "push", True, False),
        ]:
            with self.subTest(event=event, release=release, requested=requested, pre=pre):
                with self.assertRaises(ValueError):
                    choose_action([release], SHA, event, requested, pre)

    def test_duplicate_release_rejected(self):
        with self.assertRaises(ValueError):
            choose_action([draft(), draft()], SHA, "workflow_dispatch", True, False)

    def test_paginated_listing_includes_drafts(self):
        pages = [[dict(tag_name="v0.1.0", draft=False)], [dict(tag_name="v1.0.45", **draft())]]
        with patch("subprocess.check_output", return_value=json.dumps(pages)) as get:
            self.assertEqual(releases_for_tag("demo/repo", "v1.0.45"), pages[1])
            self.assertIn("--paginate", get.call_args.args[0])
            self.assertIn("--slurp", get.call_args.args[0])

    def test_api_failure_is_not_absence(self):
        with patch("subprocess.check_output", side_effect=subprocess.CalledProcessError(1, ["gh"])):
            with self.assertRaises(subprocess.CalledProcessError):
                releases_for_tag("demo/repo", "v1.0.45")

    def test_existing_asset_matches_without_mutation(self):
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "a.apk"
            file.write_bytes(b"old bytes")
            prior = {"state": "uploaded", "size": file.stat().st_size,
                     "digest": "sha256:" + sha256(file.read_bytes()).hexdigest()}
            with patch("subprocess.run") as gh:
                self.assertTrue(publish_asset("demo/repo", "v1.0.45", file, {file.name: prior}))
                gh.assert_not_called()
                file.write_bytes(b"new bytes")
                self.assertFalse(publish_asset("demo/repo", "v1.0.45", file, {file.name: prior}))
                gh.assert_not_called()

    def test_public_tag_trigger_skips_expensive_builds(self):
        workflow = (Path(__file__).resolve().parents[1] / ".github/workflows/build.yml").read_text()
        section = workflow.split("      - name: Skip already published tags\n", 1)[1].split(
            "\n  build-android:", 1)[0]
        script = textwrap.dedent(section.split("        run: |\n", 1)[1])
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            fake = root / "gh"
            fake.write_text('#!/bin/sh\nprintf "%s\\n" "$MOCK_RELEASES"\nexit "$MOCK_EXIT"\n')
            fake.chmod(0o755)
            for event, releases, exit_code, expected in [
                ("push", [[{"tag_name": "v1.0.45", "draft": False}]], 0, "build=false"),
                ("push", [[{"tag_name": "v1.0.44", "draft": False}]], 0, "build=true"),
                ("push", [[{"tag_name": "v1.0.45", "draft": True}]], 0, "build=true"),
                ("workflow_dispatch", [], 1, "build=true"),
                ("push", [], 1, ""),
            ]:
                with self.subTest(event=event, releases=releases, exit_code=exit_code):
                    output = root / "output"
                    output.write_text("")
                    env = dict(os.environ, PATH=f"{root}:{os.environ['PATH']}",
                               GITHUB_EVENT_NAME=event, GITHUB_REF_TYPE="tag",
                               GITHUB_REF_NAME="v1.0.45", GITHUB_REPOSITORY="demo/repo",
                               GITHUB_OUTPUT=str(output), MOCK_RELEASES=json.dumps(releases),
                               MOCK_EXIT=str(exit_code))
                    result = subprocess.run(["bash", "-e", "-o", "pipefail", "-c", script],
                                            env=env, capture_output=True, text=True)
                    self.assertEqual(output.read_text().strip(), expected)
                    self.assertEqual(result.returncode == 0, bool(expected))

    def test_missing_asset_uploads_without_clobber(self):
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "a.apk"
            file.write_bytes(b"only new assets")
            with patch("subprocess.run", return_value=subprocess.CompletedProcess([], 0)) as gh:
                self.assertTrue(publish_asset("demo/repo", "v1.0.45", file, {}))
                self.assertEqual(gh.call_args.args[0], ["gh", "release", "upload", "v1.0.45",
                                                       str(file), "--repo", "demo/repo"])


if __name__ == "__main__":
    unittest.main()
