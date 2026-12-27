#!/usr/bin/env python3
"""Create a Classic-only OTA archive of the complete native application image.

The layout records executable permissions and relative symlinks, and is covered by the signed ZIP digest.
The existing installer is never changed. The exact archive is extracted by the updater's Java verifier.
"""
from __future__ import annotations
import argparse
import os
import re
import shutil
import stat
import subprocess
import tempfile
import zipfile
from pathlib import Path
try:
    from .collect_release_assets import parse_project_info
except ImportError:
    from collect_release_assets import parse_project_info

PLATFORMS = {"mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64"}
IDENTITY = "classic-update.identity"


def find_root(source: Path, platform: str) -> Path:
    if platform.startswith("mac"):
        options = [source / "WePush.app", source / "WePush" / "WePush.app"]
    else:
        options = [source / "WePush"]
    roots = [p for p in options if p.is_dir() and not p.is_symlink()]
    if len(roots) != 1:
        raise ValueError(f"Expected one native Classic application image in {source}: {options}")
    return roots[0]


def safe_path(relative: str) -> None:
    if not relative or len(relative) > 400 or any(x in relative for x in "\\:\x00\r\n\t") or relative.startswith("/"):
        raise ValueError(f"Unsafe archive path: {relative!r}")
    for part in relative.split("/"):
        if part in ("", ".", "..") or part.endswith((".", " ")) or re.fullmatch(r"(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\..*)?", part):
            raise ValueError(f"Unsafe archive component: {part!r}")


def write_archive(root: Path, output: Path, version: str, platform: str) -> None:
    entries = ["wepush-classic-layout-v1", f"version={version}", f"platform={platform}"]
    folded: set[str] = set()
    with zipfile.ZipFile(output, "x", zipfile.ZIP_DEFLATED, compresslevel=3, allowZip64=True) as archive:
        for path in sorted(root.rglob("*"), key=lambda p: p.relative_to(root).as_posix()):
            relative = path.relative_to(root).as_posix()
            safe_path(relative)
            if relative.casefold() in folded:
                raise ValueError(f"Case-fold collision in app image: {relative}")
            folded.add(relative.casefold())
            mode = f"{stat.S_IMODE(path.lstat().st_mode) & 0o777:03o}"
            if path.is_symlink():
                link = os.readlink(path)
                if platform.startswith("windows") or any(x in link for x in "\\:\x00\r\n\t") or Path(link).is_absolute() or not path.resolve(strict=True).is_relative_to(root.resolve()):
                    raise ValueError(f"Unsafe link in app image: {relative}")
                entries.append(f"l\t{mode}\t{relative}\t{link}")
            elif path.is_dir():
                entries.append(f"d\t{mode}\t{relative}")
            elif path.is_file():
                entries.append(f"f\t{mode}\t{relative}")
                archive.write(path, f"app/{relative}")
            else:
                raise ValueError(f"Unsupported special file: {relative}")
        archive.writestr("layout.tsv", "\n".join(entries) + "\n")


def package(source: Path, output: Path, platform: str, project_root: Path) -> Path:
    if platform not in PLATFORMS:
        raise ValueError("Unsupported platform")
    version = parse_project_info(project_root / "pom.xml").version
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Invalid Classic version")
    source_root = find_root(source, platform)
    if not (any(source_root.rglob(f"WePush-{version}.jar")) or any(source_root.rglob(f"WePush-{version}-runnable.jar"))):
        raise ValueError("Missing exact-version Classic JAR")
    output.mkdir(parents=True, exist_ok=True)
    name = f"WePush-{version}-classic-update-{platform}.zip"
    destination = output / name
    if destination.exists():
        raise FileExistsError(destination)
    with tempfile.TemporaryDirectory(prefix="wepush-classic-ota-") as tmp:
        root = Path(tmp) / source_root.name
        # ditto preserves macOS bundle attributes. On Windows/Linux ordinary file modes and links suffice.
        if platform.startswith("mac"):
            subprocess.run(["/usr/bin/ditto", str(source_root), str(root)], check=True)
        else:
            shutil.copytree(source_root, root, symlinks=True)
        marker = root / ("Contents/Resources" if platform.startswith("mac") else "") / IDENTITY
        marker.write_bytes(f"WePush Classic\n{version}\n{platform}\n".encode("utf-8"))
        if platform.startswith("mac"):
            subprocess.run(["/usr/bin/codesign", "--force", "--deep", "--sign", "-", "--timestamp=none", str(root)], check=True)
            subprocess.run(["/usr/bin/codesign", "--verify", "--deep", "--strict", str(root)], check=True)
        partial = Path(tmp) / name
        write_archive(root, partial, version, platform)
        # Validate all files with the same Java extractor and native signature check used by the updater.
        subprocess.run(["java", "-Djava.awt.headless=true", "-cp", str(project_root / "target" / f"WePush-{version}.jar"),
                        "com.fangxuele.tool.push.update.ClassicUpdatePackageVerifier", str(partial), version, platform], check=True)
        shutil.copy2(partial, destination)
    print(f"Verified Classic OTA archive: {destination} ({destination.stat().st_size} bytes)")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--platform", required=True, choices=sorted(PLATFORMS))
    args = parser.parse_args()
    package(args.source_dir.resolve(), args.output_dir.resolve(), args.platform, Path(__file__).resolve().parents[1])
