#!/usr/bin/env python3
"""Promote only complete, exact-SHA artifacts from trusted repository CI runs."""
import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import sys
import tempfile
import urllib.parse
import urllib.request
import urllib.error
import zipfile
from pathlib import Path

WORKFLOW = ".github/workflows/next-ci.yml"
PLATFORMS = {"linux": ("x64", "tar.gz"), "macos": ("arm64", "zip"), "windows": ("x64", "zip")}
JOBS = {
    "Check exact commit reuse", "Java, SQLite and architecture", "PostgreSQL 18 migrations",
    "S3-compatible Artifact Store", "Web and Desktop UI", "Distribution archives", "Container deployment smoke",
    *(f"Desktop and installers ({os})" for os in ("ubuntu-latest", "macos-latest", "windows-latest")),
    *(f"Bundled Java runtime ({p})" for p in PLATFORMS),
    *(f"Native Electron and Tauri regression ({p})" for p in PLATFORMS),
}
MAX_ARCHIVE = 2 * 1024**3
SHA = re.compile(r"[0-9a-f]{40}\Z")
DIGEST = re.compile(r"sha256:[0-9a-f]{64}\Z")
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.]+)?\Z")


def groups(version):
    if not VERSION.fullmatch(version):
        raise ValueError("Invalid version")
    stem = f"wepush-next-{version}"
    result = {"wepush-next-distribution": {
        f"{stem}.tar.gz", f"{stem}.tar.gz.sha256", f"{stem}.zip", f"{stem}.zip.sha256",
        f"{stem}-sbom.cdx.json", f"wepush-next-java-sdk-{version}.zip",
    }}
    for platform, (arch, ext) in PLATFORMS.items():
        result[f"wepush-next-runtime-{platform}"] = {f"{stem}-{platform}-{arch}.{ext}"}
        desktop = set()
        for edition in ("", "lite-"):
            name = f"wepush-next-desktop-tauri-{edition}{version}-{platform}-{arch}"
            desktop.add(f"{name}.{ext}")
            if platform == "macos":
                desktop.add(f"{name}.dmg")
        result[f"wepush-next-desktop-{platform}-{arch}"] = desktop
    return result


def positive_int(value):
    return type(value) is int and value > 0


def trusted_run(run, repo_id, sha, workflow_id, branch):
    return (
        positive_int(run.get("id")) and run.get("workflow_id") == workflow_id
        and run.get("path") == WORKFLOW and run.get("head_sha") == sha
        and run.get("head_branch") == branch and run.get("event") in {"push", "workflow_dispatch"}
        and run.get("status") == "completed" and run.get("conclusion") == "success"
        and (run.get("repository") or {}).get("id") == repo_id
        and (run.get("head_repository") or {}).get("id") == repo_id
    )


def full_job_success(jobs):
    return (len(jobs) == len(JOBS) and {job.get("name") for job in jobs} == JOBS
            and all(job.get("status") == "completed" and job.get("conclusion") == "success" for job in jobs))


def artifact_plan(artifacts, run, repo_id, sha, version):
    expected = groups(version)
    if len(artifacts) != len(expected) or {a.get("name") for a in artifacts} != set(expected):
        raise ValueError("Incomplete or unexpected artifact set")
    plan = {}
    for artifact in artifacts:
        source = artifact.get("workflow_run") or {}
        if (artifact.get("expired") is not False or not positive_int(artifact.get("id"))
                or not DIGEST.fullmatch(artifact.get("digest") or "")
                or not positive_int(artifact.get("size_in_bytes")) or artifact["size_in_bytes"] > MAX_ARCHIVE
                or source.get("id") != run["id"] or source.get("head_sha") != sha
                or source.get("head_branch") != run["head_branch"]
                or source.get("repository_id") != repo_id or source.get("head_repository_id") != repo_id):
            raise ValueError("Artifact is expired, unverified or from an unexpected source")
        plan[artifact["name"]] = {key: artifact[key] for key in ("id", "digest", "size_in_bytes")}
    if len({a["id"] for a in plan.values()}) != len(plan):
        raise ValueError("Duplicate artifact IDs")
    return {"commit": sha, "run_id": run["id"], "branch": run["head_branch"], "artifacts": plan}


class API:
    def __init__(self, repo, token):
        if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo) or not token:
            raise ValueError("GitHub repository and token are required")
        self.base = f"https://api.github.com/repos/{repo}/actions"
        self.token = token

    def open(self, path):
        request = urllib.request.Request(self.base + path, headers={"Accept": "application/vnd.github+json",
                                                                           "X-GitHub-Api-Version": "2022-11-28"})
        # Do not forward the token to the signed artifact storage redirect.
        request.add_unredirected_header("Authorization", f"Bearer {self.token}")
        response = urllib.request.urlopen(request, timeout=90)
        if urllib.parse.urlsplit(response.geturl()).scheme != "https":
            response.close()
            raise ValueError("Insecure GitHub response")
        return response

    def json(self, path):
        with self.open(path) as response:
            return json.load(response)

    def download(self, artifact, destination):
        with self.open(f"/artifacts/{artifact['id']}/zip") as response, destination.open("xb") as output:
            count = 0
            digest = hashlib.sha256()
            while chunk := response.read(1024 * 1024):
                count += len(chunk)
                if count > artifact["size_in_bytes"] or count > MAX_ARCHIVE:
                    raise ValueError("Artifact exceeded its declared size")
                digest.update(chunk)
                output.write(chunk)
        if count != artifact["size_in_bytes"] or "sha256:" + digest.hexdigest() != artifact["digest"]:
            raise ValueError("Artifact archive size or SHA-256 differs from GitHub metadata")


def resolve(api, repo_id, sha, version, branches):
    workflow_id = api.json("/workflows/next-ci.yml")["id"]
    for branch in branches:
        query = urllib.parse.urlencode({"branch": branch, "head_sha": sha, "status": "success", "per_page": 100})
        runs = api.json(f"/workflows/{workflow_id}/runs?{query}")["workflow_runs"]
        for run in runs:
            if not trusted_run(run, repo_id, sha, workflow_id, branch):
                continue
            jobs = api.json(f"/runs/{run['id']}/jobs?filter=latest&per_page=100")["jobs"]
            if not full_job_success(jobs):
                continue
            artifacts = api.json(f"/runs/{run['id']}/artifacts?per_page=100")["artifacts"]
            try:
                return artifact_plan(artifacts, run, repo_id, sha, version)
            except ValueError as error:
                print(f"Not promoting CI run {run['id']}: {error}", file=sys.stderr)
    return None


def extract_flat(archive, destination, expected):
    with zipfile.ZipFile(archive) as zipped:
        entries = zipped.infolist()
        if len(entries) != len(expected) or {entry.filename for entry in entries} != expected:
            raise ValueError("Archive has missing, duplicate or unexpected entries")
        if sum(entry.file_size for entry in entries) > MAX_ARCHIVE:
            raise ValueError("Extracted artifact exceeds size bound")
        for entry in entries:
            mode = entry.external_attr >> 16
            if entry.is_dir() or stat.S_IFMT(mode) not in (0, stat.S_IFREG) or entry.file_size <= 0:
                raise ValueError("Unsafe or empty artifact entry")
            if (destination / entry.filename).exists():
                raise ValueError("Output already exists")
        for entry in entries:
            with zipped.open(entry) as source, (destination / entry.filename).open("xb") as target:
                shutil.copyfileobj(source, target, length=1024 * 1024)


def download(api, plan, sha, version, selected, destination):
    expected = groups(version)
    artifacts = plan.get("artifacts", {})
    if (plan.get("commit") != sha or not positive_int(plan.get("run_id"))
            or plan.get("branch") not in {"develop", "master"} or set(artifacts) != set(expected)
            or len({a.get("id") for a in artifacts.values()}) != len(expected)):
        raise ValueError("Artifact plan is not bound to the exact trusted commit")
    for artifact in artifacts.values():
        if (not positive_int(artifact.get("id")) or not DIGEST.fullmatch(artifact.get("digest") or "")
                or not positive_int(artifact.get("size_in_bytes")) or artifact["size_in_bytes"] > MAX_ARCHIVE):
            raise ValueError("Invalid artifact plan")
    names = list(expected) if selected == "all" else [selected]
    if any(name not in expected for name in names):
        raise ValueError("Unknown artifact group")
    destination.mkdir(parents=True, exist_ok=True)
    if any(destination.iterdir()):
        raise ValueError("Download destination must be empty")
    with tempfile.TemporaryDirectory(prefix="wepush-ci-artifact-") as work:
        archive = Path(work) / "artifact.zip"
        for name in names:
            api.download(artifacts[name], archive)
            extract_flat(archive, destination, expected[name])
            archive.unlink()
            print(f"Verified and extracted {name} from CI run {plan['run_id']}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", required=True)
    sub = parser.add_subparsers(dest="command", required=True)
    find = sub.add_parser("resolve")
    find.add_argument("--branch", action="append", choices=("develop", "master"), required=True)
    find.add_argument("--optional", action="store_true", help="Fall back to full CI rather than skipping")
    fetch = sub.add_parser("download")
    fetch.add_argument("--group", required=True)
    fetch.add_argument("--destination", type=Path, required=True)
    args = parser.parse_args()
    sha = os.environ["GITHUB_SHA"]
    if not SHA.fullmatch(sha):
        raise ValueError("Invalid GitHub SHA")
    api = API(os.environ["GITHUB_REPOSITORY"], os.environ["GH_TOKEN"])
    if args.command == "resolve":
        try:
            plan = resolve(api, int(os.environ["GITHUB_REPOSITORY_ID"]), sha, args.version, args.branch)
        except (OSError, ValueError, KeyError, TypeError) as error:
            if not args.optional:
                raise
            print(f"Unable to confirm prior CI; running full CI: {type(error).__name__}", file=sys.stderr)
            plan = None
        if plan is None and not args.optional:
            raise ValueError("No complete, successful, exact-commit CI with all unexpired artifacts. Run full CI on develop/master and retry the Release workflow.")
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(f"reused={'true' if plan else 'false'}\n")
            if plan:
                output.write("plan=" + json.dumps(plan, separators=(",", ":"), sort_keys=True) + "\n")
        if plan:
            print(f"Reusing exact commit {sha} from {plan['branch']} CI run {plan['run_id']}")
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
                summary.write(f"Verified full CI for `{sha}`: [run {plan['run_id']}](https://github.com/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{plan['run_id']}).\n")
    else:
        download(api, json.loads(os.environ["WEPUSH_CI_ARTIFACT_PLAN"]), sha, args.version, args.group, args.destination)


if __name__ == "__main__":
    main()
