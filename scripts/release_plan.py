"""Select one version for a tested main merge. This script never writes a tag."""

import json
import os
from pathlib import Path
import re
import subprocess

PACKAGE = Path("package.json")
VERSION = re.compile(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}")


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def api_pages(endpoint):
    repo = os.environ["GITHUB_REPOSITORY"]
    pages = json.loads(output("gh", "api", "--paginate", "--slurp", f"repos/{repo}/{endpoint}"))
    return [item for page in pages for item in page]


def merged_pr(pulls, sha):
    return next((pr for pr in pulls if pr["merged_at"] and pr["base"]["ref"] == "main"
                 and pr["merge_commit_sha"] == sha), None)


def next_version(source, tags, labels, files):
    if "skip-release" in labels or not any(
        not (path.startswith("docs/") or path.lower().endswith((".md", ".rst")))
        for path in files
    ):
        return None
    if not VERSION.fullmatch(source):
        raise ValueError("Expected a stable source version")
    versions = [source] + [tag[1:] for tag in tags if tag.startswith("v") and VERSION.fullmatch(tag[1:])]
    major, minor, patch = max(tuple(map(int, v.split("."))) for v in versions)
    if "breaking-change" in labels:
        return f"{major + 1}.0.0"
    if labels & {"feature", "enhancement"}:
        return f"{major}.{minor + 1}.0"
    return f"{major}.{minor}.{patch + 1}"


def plan():
    sha = os.environ["GITHUB_SHA"]
    if os.environ["GITHUB_REF"] != "refs/heads/main" or output("git", "rev-parse", "HEAD") != sha:
        raise ValueError("Expected the exact tested main commit")
    pr = merged_pr(api_pages(f"commits/{sha}/pulls"), sha)
    if not pr:
        print("No merged PR for this main commit. Skipping release.")
        return
    # --contains also excludes old workflow reruns after a newer release.
    if any(VERSION.fullmatch(t[1:]) for t in output("git", "tag", "--contains", sha, "-l", "v*").splitlines()):
        print("Already included in a version tag. Skipping release.")
        return
    files = api_pages(f"pulls/{int(pr['number'])}/files")
    paths = [f[key] for f in files for key in ("filename", "previous_filename") if key in f]
    if not paths:
        raise ValueError("Missing PR file list")
    version = next_version(json.loads(PACKAGE.read_text())["version"],
                           output("git", "tag", "-l", "v*").splitlines(),
                           {label["name"].lower() for label in pr["labels"]}, paths)
    if not version:
        print("Documentation only or skip-release. Skipping release.")
        return
    print(f"PR #{pr['number']} at {sha} → v{version}")
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        print(f"version={version}", file=out)


if __name__ == "__main__":
    plan()
