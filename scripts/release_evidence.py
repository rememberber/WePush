#!/usr/bin/env python3
"""Small post-signing CI evidence; compare exact published bytes via GitHub digest."""
import argparse
import hashlib
import importlib.util
import tempfile
import zipfile
import json
import os
import re
from pathlib import Path


def fail(message):
    raise ValueError(message)


def hash_file(path):
    sha256 = hashlib.sha256()
    sha512 = hashlib.sha512()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            size += len(chunk)
            sha256.update(chunk)
            sha512.update(chunk)
    if not size:
        fail(f"Empty asset: {path.name}")
    return {"name": path.name, "size": size, "sha256": sha256.hexdigest(),
            "sha512": sha512.hexdigest()}


def records(directory):
    paths = sorted(directory.iterdir())
    if not paths or any(p.is_symlink() or not p.is_file() for p in paths):
        fail("Unexpected release directory contents")
    return [hash_file(p) for p in paths]


def verify_published(evidence, release):
    if release.get("tag_name") != evidence["tag"] or release.get("draft") is not False:
        fail("Unexpected release identity")
    actual = release.get("assets", [])
    expected = evidence["assets"]
    if len(actual) != len(expected) or len({a["name"] for a in actual}) != len(actual):
        fail("Published asset count/identity mismatch")
    by_name = {a["name"]: a for a in actual}
    for item in expected:
        asset = by_name.get(item["name"], {})
        if (asset.get("size") != item["size"] or asset.get("digest") != "sha256:" + item["sha256"]
                or type(asset.get("id")) is not int or asset["id"] < 1):
            fail("Published asset digest/size mismatch: " + item["name"])
        item["release_asset_id"] = asset["id"]
    if type(release.get("id")) is not int or release["id"] < 1:
        fail("Missing release ID")
    evidence["release_id"] = release["id"]
    evidence["published_digests_verified"] = True
    return evidence


def create(directory, product, source):
    tag, commit = os.environ["GITHUB_REF_NAME"], os.environ["GITHUB_SHA"]
    pattern = r"v\d+\.\d+\.\d+" if product == "classic" else r"next-v\d+\.\d+\.\d+(?:-[A-Za-z0-9.]+)?"
    if (os.environ["GITHUB_REPOSITORY"] != "rememberber/WePush" or
            not re.fullmatch(pattern, tag) or not re.fullmatch(r"[0-9a-f]{40}", commit)):
        fail("Wrong product, repository, tag or commit")
    if source.get("commit") != commit or type(source.get("run_id")) is not int or source["run_id"] < 1:
        fail("Evidence source does not identify exact CI commit/run")
    artifacts = source.get("artifacts")
    if product == "classic":
        if source["run_id"] != int(os.environ["GITHUB_RUN_ID"]):
            fail("Classic source is not the current packaging run")
        if not isinstance(artifacts, list) or len(artifacts) != 4 or {a.get("name") for a in artifacts} != {
                "mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64"}:
            fail("Incomplete Classic source plan")
        entries = artifacts
    else:
        if source.get("branch") not in ("master", "develop"):
            fail("Next source is not an accepted branch")
        if not isinstance(artifacts, dict) or set(artifacts) != {
            "wepush-next-distribution",
            "wepush-next-runtime-linux", "wepush-next-runtime-macos", "wepush-next-runtime-windows",
            "wepush-next-desktop-linux-x64", "wepush-next-desktop-macos-arm64", "wepush-next-desktop-windows-x64",
        }:
            fail("Incomplete Next source plan")
        plugin = source.get("signed_plugins", {})
        if (plugin.get("name") != "wepush-next-signed-plugins" or plugin.get("commit") != commit
                or plugin.get("run_id") != int(os.environ["GITHUB_RUN_ID"])):
            fail("Wrong signed plugin archive identity")
        entries = list(artifacts.values()) + [plugin]
    if (len({a.get("id") for a in entries}) != len(entries)
            or any(type(a.get("id")) is not int or a["id"] < 1 or
                   type(a.get("size_in_bytes")) is not int or not 0 < a["size_in_bytes"] <= 2 * 1024**3 or
                   not re.fullmatch(r"sha256:[a-f0-9]{64}", a.get("digest") or "") for a in entries)):
        fail("Missing or invalid source archive digest")
    return {"schema": 1, "product": "WePush " + product.title(), "tag": tag,
            "commit": commit, "repository": os.environ["GITHUB_REPOSITORY"],
            "version": tag.removeprefix("next-").removeprefix("v"),
            "run_id": int(os.environ["GITHUB_RUN_ID"]), "run_attempt": int(os.environ["GITHUB_RUN_ATTEMPT"]),
            "source": source, "signature_verified": True,
            "verification_scope": ("four signed OTA zip digests and current run packaging archive digest"
                if product == "classic" else "pinned release signature, complete SHA256SUMS and exact successful full candidate CI"),
            "assets": records(directory)}



def source_artifacts(artifacts, run_id, commit, repo_id, expected):
    if len(artifacts) != len(expected) or {a.get("name") for a in artifacts} != expected:
        fail("Unexpected CI artifact set")
    for artifact in artifacts:
        source = artifact.get("workflow_run", {})
        if (artifact.get("expired") is not False or type(artifact.get("id")) is not int
                or artifact["id"] < 1 or type(artifact.get("size_in_bytes")) is not int
                or not 0 < artifact["size_in_bytes"] <= 2 * 1024**3
                or not re.fullmatch(r"sha256:[a-f0-9]{64}", artifact.get("digest") or "")
                or source.get("id") != run_id or source.get("head_sha") != commit
                or source.get("repository_id") != repo_id or source.get("head_repository_id") != repo_id):
            fail("Untrusted/expired CI artifact")
    if len({a["id"] for a in artifacts}) != len(expected):
        fail("Duplicate CI artifact IDs")
    return artifacts


def classic_source_plan(artifacts, run_id, commit, repo_id):
    return source_artifacts(artifacts, run_id, commit, repo_id,
        {"mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64"})


def promotion_module():
    # Reuse Next's reviewed streaming ZIP digest and safe extraction code.
    path = Path(__file__).resolve().parents[1] / "next/scripts/ci-artifacts.py"
    spec = importlib.util.spec_from_file_location("ci_artifacts", path)
    promotion = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(promotion)
    return promotion


def fetch_classic(directory, source_path):
    promotion = promotion_module()
    run_id, repo_id = int(os.environ["GITHUB_RUN_ID"]), int(os.environ["GITHUB_REPOSITORY_ID"])
    commit, tag = os.environ["GITHUB_SHA"], os.environ["GITHUB_REF_NAME"]
    if not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
        fail("Invalid Classic tag")
    api = promotion.API(os.environ["GITHUB_REPOSITORY"], os.environ["GH_TOKEN"])
    plan = classic_source_plan(api.json(f"/runs/{run_id}/artifacts?per_page=100")["artifacts"], run_id, commit, repo_id)
    directory.mkdir()
    with tempfile.TemporaryDirectory() as temporary:
        for artifact in plan:
            archive = Path(temporary) / (artifact["name"] + ".zip")
            api.download(artifact, archive)
            with zipfile.ZipFile(archive) as zipped:
                names = zipped.namelist()
            prefix = f"WePush-{tag[1:]}-{artifact['name']}"
            ota = f"WePush-{tag[1:]}-classic-update-{artifact['name']}.zip"
            if (ota not in names or len(names) > 32 or not all(n == ota or
                    (n.startswith(prefix) and re.fullmatch(r"[A-Za-z0-9_.-]+", n)) for n in names)):
                fail("Unexpected Classic CI asset names")
            promotion.extract_flat(archive, directory, set(names))
            archive.unlink()
    source_path.write_text(json.dumps({"run_id": run_id, "commit": commit,
        "artifacts": [{k: a[k] for k in ("id", "name", "digest", "size_in_bytes")} for a in plan]}, indent=2))


def fetch_next_plugins(directory, source_path):
    promotion = promotion_module()
    run_id, repo_id = int(os.environ["GITHUB_RUN_ID"]), int(os.environ["GITHUB_REPOSITORY_ID"])
    commit, tag = os.environ["GITHUB_SHA"], os.environ["GITHUB_REF_NAME"]
    if not re.fullmatch(r"next-v\d+\.\d+\.\d+(?:-[A-Za-z0-9.]+)?", tag):
        fail("Invalid Next tag")
    api = promotion.API(os.environ["GITHUB_REPOSITORY"], os.environ["GH_TOKEN"])
    plan = source_artifacts(api.json(f"/runs/{run_id}/artifacts?per_page=100")["artifacts"],
                            run_id, commit, repo_id, {"wepush-next-signed-plugins"})
    version = tag.removeprefix("next-v")
    names = {f"wepush-provider-{protocol}-{version}.zip" for protocol in ("cmpp", "smgp", "sgip", "smpp")}
    names.add(f"wepush-provider-trusted-key-{version}.env")
    expected = names | {name + ".sha256" for name in names}
    directory.mkdir()
    with tempfile.TemporaryDirectory() as temporary:
        archive = Path(temporary) / "plugins.zip"
        api.download(plan[0], archive)
        promotion.extract_flat(archive, directory, expected)
    source_path.write_text(json.dumps({"run_id": run_id, "commit": commit,
        **{k: plan[0][k] for k in ("id", "name", "digest", "size_in_bytes")}}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)
    fetch = sub.add_parser("fetch-classic")
    fetch.add_argument("directory", type=Path)
    fetch.add_argument("source", type=Path)
    plugins = sub.add_parser("fetch-next-plugins")
    plugins.add_argument("directory", type=Path)
    plugins.add_argument("source", type=Path)
    new = sub.add_parser("create")
    new.add_argument("directory", type=Path)
    new.add_argument("product", choices=["classic", "next"])
    new.add_argument("source", type=Path)
    new.add_argument("output", type=Path)
    verify = sub.add_parser("verify-published")
    verify.add_argument("output", type=Path)
    verify.add_argument("release", type=Path)
    args = parser.parse_args()
    if args.cmd == "fetch-classic":
        fetch_classic(args.directory, args.source)
        return
    if args.cmd == "fetch-next-plugins":
        fetch_next_plugins(args.directory, args.source)
        return
    if args.cmd == "create":
        result = create(args.directory, args.product, json.loads(args.source.read_text()))
    else:
        result = verify_published(json.loads(args.output.read_text()), json.loads(args.release.read_text()))
    args.output.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")


if __name__ == "__main__":
    main()
