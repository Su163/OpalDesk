#!/usr/bin/env python3
"""Retain existing releases and safely resume only an identical unpublished draft."""

from __future__ import annotations

from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
import sys

EXISTING_ASSETS = Path("dist/existing-release-assets.json")
MANIFEST = Path("dist/release-assets.txt")


def releases_for_tag(repo: str, tag: str) -> list[dict]:
    # The releases/tags endpoint does not reliably return an unpublished draft.
    # List all pages, and never treat a failed API request as an absence.
    pages = json.loads(subprocess.check_output([
        "gh", "api", "--paginate", "--slurp",
        f"repos/{repo}/releases?per_page=100",
    ], text=True))
    return [release for page in pages for release in page if release["tag_name"] == tag]


def choose_action(releases: list[dict], sha: str, event: str,
                  draft_requested: bool, prerelease_requested: bool) -> tuple[str, list[dict]]:
    if not releases:
        return "create", []
    if len(releases) != 1:
        raise ValueError("Multiple releases for the same tag; inspect them before proceeding")
    release = releases[0]
    if release["draft"] is False:
        # A tag created while publishing a draft can trigger a new build;
        # the completed public release must never be edited by that build.
        return "skip", []
    if (event != "workflow_dispatch" or not draft_requested
            or release["target_commitish"] != sha
            or release["prerelease"] != prerelease_requested):
        raise ValueError("Existing draft does not match the requested source/channel; refusing to alter it")
    return "resume", release["assets"]


def preflight() -> None:
    source = Path("release-source/helper/build.gradle.kts").read_text()
    match = re.search(r'versionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"', source)
    if not match:
        raise ValueError("Unable to resolve a stable source version")
    version = match.group(1)
    tag = f"v{version}"
    event = os.environ["EVENT_NAME"]
    sha = os.environ["GITHUB_SHA"]
    if event == "push" and os.environ["GITHUB_REF_NAME"] != tag:
        raise ValueError(f"Tag does not match source version {version}")
    action, assets = choose_action(
        releases_for_tag(os.environ["REPO"], tag), sha, event,
        os.environ.get("DRAFT_REQUESTED") == "true",
        os.environ.get("PRERELEASE_REQUESTED") == "true",
    )
    EXISTING_ASSETS.parent.mkdir(parents=True, exist_ok=True)
    EXISTING_ASSETS.write_text(json.dumps(assets))
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        out.write(f"version={version}\ntag={tag}\naction={action}\n")
    if action == "skip":
        print(f"Release {tag} is already public; never overwrite existing assets.")
    elif action == "resume":
        print(f"Resume unpublished {tag} draft at the same source commit; keep existing assets.")


def asset_matches(asset: dict, file: Path) -> bool:
    if asset.get("state") != "uploaded" or asset.get("size") != file.stat().st_size:
        return False
    digest = sha256()
    with file.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return asset.get("digest") == f"sha256:{digest.hexdigest()}"


def publish_asset(repo: str, tag: str, file: Path, existing: dict[str, dict]) -> bool:
    prior = existing.get(file.name)
    if prior is not None:
        if asset_matches(prior, file):
            print(f"Verified existing {file.name}, retaining the same bytes")
            return True
        print(f"::error::Existing asset {file.name} differs; refusing to overwrite")
        return False
    # The server also rejects a race where an asset appears after preflight.
    result = subprocess.run(["gh", "release", "upload", tag, str(file), "--repo", repo])
    return result.returncode == 0


def upload_assets() -> int:
    files = [Path(line) for line in MANIFEST.read_text().splitlines() if line]
    existing_list = json.loads(EXISTING_ASSETS.read_text())
    existing = {asset["name"]: asset for asset in existing_list}
    if len(existing) != len(existing_list) or len({file.name for file in files}) != len(files):
        raise ValueError("Duplicate asset names; refusing an ambiguous upload")
    failed = False
    android_uploaded = 0
    for file in files:
        if publish_asset(os.environ["GITHUB_REPOSITORY"], os.environ["TAG"], file, existing):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                summary.write(f"Published or verified {file.name}\n")
            if str(file).startswith("dist/android/"):
                android_uploaded += 1
        else:
            print(f"::error::Failed to publish {file}")
            failed = True
    if android_uploaded == 2:
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            out.write("android_published=true\n")
    return int(failed)


def main() -> int:
    try:
        if sys.argv[1:] == ["preflight"]:
            preflight()
            return 0
        if sys.argv[1:] == ["upload"]:
            return upload_assets()
        raise ValueError("Usage: release-draft-guard.py preflight|upload")
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        print(f"::error::{error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
