#!/usr/bin/env python3
"""Build the stand-alone Plasma applet from this directory."""
# SPDX-License-Identifier: GPL-3.0-only

from pathlib import Path
import sys
from zipfile import ZIP_STORED, ZipFile, ZipInfo


def main(output):
    source = Path(__file__).resolve().parent / "package"
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_name(output.name + ".tmp")
    # Stored entries keep the archive identical across distro zlib versions.
    with ZipFile(temporary, "w", compression=ZIP_STORED) as archive:
        for path in sorted(source.rglob("*"), key=lambda item: item.relative_to(source).as_posix()):
            if not path.is_file() or "__pycache__" in path.parts:
                continue
            entry = ZipInfo(path.relative_to(source).as_posix())
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, path.read_bytes())
    temporary.replace(output)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: package.py OUTPUT.plasmoid")
    main(sys.argv[1])

