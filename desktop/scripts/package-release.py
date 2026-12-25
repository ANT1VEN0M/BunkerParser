#!/usr/bin/env python3
"""Package cross-compiled desktop binaries into a release archive."""

from __future__ import annotations

import pathlib
import sys
import zipfile


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: package-release.py <version> <dist-dir>", file=sys.stderr)
        return 2
    version = sys.argv[1].lstrip("v")
    dist = pathlib.Path(sys.argv[2])
    binaries = sorted(
        p for p in dist.glob(f"BunkerParser-Desktop-{version}-*")
        if p.is_file() and p.suffix != ".zip"
    )
    if not binaries:
        print("no desktop binaries found in", dist, file=sys.stderr)
        return 1
    archive = dist / f"BunkerParser-Desktop-{version}.zip"
    root = f"BunkerParser-Desktop-{version}"
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as zf:
        for path in binaries:
            info = zipfile.ZipInfo(f"{root}/{path.name}")
            info.external_attr = 0o755 << 16
            zf.writestr(info, path.read_bytes())
        for extra in (pathlib.Path("README.md"), pathlib.Path(f"RELEASE_NOTES_{version}_RU.md")):
            if extra.is_file():
                info = zipfile.ZipInfo(f"{root}/{extra.name}")
                info.external_attr = 0o644 << 16
                zf.writestr(info, extra.read_bytes())
    for path in binaries:
        path.unlink()
    print(f"Desktop archive: {archive} ({archive.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
