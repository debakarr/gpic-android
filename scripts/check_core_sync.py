#!/usr/bin/env python3
"""Verify gpic-android contract files match the pinned debakarr/gpic-core tag.

Checks:
  - core.version matches gpic-core/VERSION
  - app/src/main/proto/*.proto matches gpic-core/protos/*.proto byte-for-byte
  - app/src/test/resources/core-fixtures/*.json matches gpic-core/fixtures/*.json byte-for-byte

Usage:
  python3 scripts/check_core_sync.py --local-core /path/to/gpic-core
  python3 scripts/check_core_sync.py                     # fetches pinned tag archive from GitHub
"""

from __future__ import annotations

import argparse
import hashlib
import sys
import tarfile
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

DEFAULT_REPO = "debakarr/gpic-core"


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _compare_file(local_path: Path, core_path: Path, label: str, errors: list[str]) -> None:
    if not core_path.is_file():
        errors.append(f"Missing in gpic-core: {label} ({core_path})")
        return
    if not local_path.is_file():
        errors.append(f"Missing in consumer repo: {label} ({local_path})")
        return
    if _sha256(local_path) != _sha256(core_path):
        errors.append(f"Content mismatch: {label}")


def _compare_glob(
    local_dir: Path,
    core_dir: Path,
    pattern: str,
    prefix: str,
    errors: list[str],
) -> int:
    if not core_dir.is_dir():
        errors.append(f"Missing directory in gpic-core: {core_dir}")
        return 0
    if not local_dir.is_dir():
        errors.append(f"Missing directory in consumer repo: {local_dir}")
        return 0

    core_files = {p.name: p for p in sorted(core_dir.glob(pattern)) if p.is_file()}
    local_files = {p.name: p for p in sorted(local_dir.glob(pattern)) if p.is_file()}

    if not core_files:
        errors.append(f"No {pattern} files found in gpic-core directory: {core_dir}")
        return 0

    for name in sorted(core_files.keys() - local_files.keys()):
        errors.append(f"Missing in consumer repo: {prefix}/{name}")
    for name in sorted(local_files.keys() - core_files.keys()):
        errors.append(f"Unexpected extra file in consumer repo: {prefix}/{name}")

    checked = 0
    for name in sorted(core_files.keys() & local_files.keys()):
        _compare_file(local_files[name], core_files[name], f"{prefix}/{name}", errors)
        checked += 1
    return checked


def _download_core_archive(repo: str, tag: str, dest_dir: Path) -> Path:
    url = f"https://github.com/{repo}/archive/refs/tags/{tag}.tar.gz"
    archive_path = dest_dir / f"{tag}.tar.gz"
    req = urllib.request.Request(url, headers={"User-Agent": "gpic-core-sync-check/1"})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            archive_path.write_bytes(resp.read())
    except urllib.error.URLError as e:
        raise RuntimeError(f"Failed to fetch {url}: {e}") from e

    with tarfile.open(archive_path, "r:gz") as tf:
        if sys.version_info >= (3, 12):
            tf.extractall(dest_dir, filter="data")
        else:
            tf.extractall(dest_dir)

    extracted_dirs = [p for p in dest_dir.iterdir() if p.is_dir()]
    if len(extracted_dirs) != 1:
        raise RuntimeError(f"Unexpected archive layout from {url}: {extracted_dirs}")
    return extracted_dirs[0]


def verify_sync(repo_root: Path, core_root: Path) -> tuple[bool, list[str], str]:
    errors: list[str] = []

    version_file = repo_root / "core.version"
    core_version_file = core_root / "VERSION"
    if not version_file.is_file():
        return False, [f"Missing {version_file}"], ""
    if not core_version_file.is_file():
        return False, [f"Missing {core_version_file}"], ""

    pinned = version_file.read_text(encoding="utf-8").strip()
    core_ver = core_version_file.read_text(encoding="utf-8").strip()
    if not pinned:
        errors.append("core.version is empty")
    elif pinned != core_ver:
        errors.append(f"Version mismatch: core.version='{pinned}' != gpic-core/VERSION='{core_ver}'")

    proto_count = _compare_glob(
        repo_root / "app" / "src" / "main" / "proto",
        core_root / "protos",
        "*.proto",
        "app/src/main/proto",
        errors,
    )
    fixture_count = _compare_glob(
        repo_root / "app" / "src" / "test" / "resources" / "core-fixtures",
        core_root / "fixtures",
        "*.json",
        "app/src/test/resources/core-fixtures",
        errors,
    )

    summary = (
        f"gpic-core@{pinned}: verified {proto_count} proto(s), "
        f"{fixture_count} fixture(s)"
    )
    return len(errors) == 0, errors, summary


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify sync with pinned gpic-core contract.")
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parent.parent,
        help="Path to gpic-android repository root",
    )
    parser.add_argument(
        "--local-core",
        type=Path,
        default=None,
        help="Local path to a gpic-core checkout (skips GitHub download)",
    )
    parser.add_argument(
        "--github-repo",
        default=DEFAULT_REPO,
        help=f"GitHub repo slug for remote archive fetch (default: {DEFAULT_REPO})",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    version_file = repo_root / "core.version"
    if not version_file.is_file():
        print(f"ERROR: Missing {version_file}", file=sys.stderr)
        return 1
    pinned_tag = version_file.read_text(encoding="utf-8").strip()
    if not pinned_tag:
        print("ERROR: core.version is empty", file=sys.stderr)
        return 1

    if args.local_core is not None:
        ok, errors, summary = verify_sync(repo_root, args.local_core.resolve())
    else:
        with tempfile.TemporaryDirectory(prefix="gpic-core-sync-") as tmp:
            try:
                core_root = _download_core_archive(args.github_repo, pinned_tag, Path(tmp))
            except RuntimeError as e:
                print(f"ERROR: {e}", file=sys.stderr)
                return 1
            ok, errors, summary = verify_sync(repo_root, core_root)

    if not ok:
        print(f"Core sync FAILED ({pinned_tag}):", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"OK: {summary}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
