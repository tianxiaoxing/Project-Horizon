import argparse
import hashlib
import io
import os
from pathlib import Path, PurePosixPath
import subprocess
import tarfile
import tempfile


UPSTREAM_SHA256 = "58fc7a91e9d2c595459836bc0064989a0d067715f700193f2ca7c1b38c3219bd"
NOTICE = """Watt Toolkit 3.3.0 for Linux ARM64
Copyright (c) BeyondDimension and contributors. GPL-3.0.
Source and build instructions: https://github.com/BeyondDimension/SteamTools/tree/3.3.0
Official binaries: https://github.com/BeyondDimension/SteamTools/releases/tag/3.3.0

Xvfb from Ubuntu's xorg-server package and certutil from Ubuntu's nss package
retain their respective copyrights and terms in this directory.
Ubuntu sources: https://launchpad.net/ubuntu/+source/xorg-server
                https://launchpad.net/ubuntu/+source/nss
"""


def check_elf(path):
    with path.open("rb") as source:
        header = source.read(20)
    if header[:6] != b"\x7fELF\x02\x01" or header[18:20] != b"\xb7\x00":
        raise ValueError(f"Expected an ARM64 ELF file: {path}")


def add_bytes(archive, name, content, mode=0o644):
    entry = tarfile.TarInfo(name)
    entry.size = len(content)
    entry.mode = mode
    archive.addfile(entry, io.BytesIO(content))


def copy_watt(upstream, target):
    with upstream.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != UPSTREAM_SHA256:
            raise ValueError("Watt Toolkit archive failed its pinned SHA256 check")
    seen = set()
    with tarfile.open(upstream, "r:gz") as source:
        for member in source:
            path = PurePosixPath(member.name)
            if path.is_absolute() or ".." in path.parts or not path.parts or path.parts[0] == "horizon":
                raise ValueError(f"Unexpected Watt Toolkit archive path: {member.name}")
            name = path.as_posix()
            if name in seen or not (member.isfile() or member.isdir()):
                raise ValueError(f"Unexpected Watt Toolkit archive member: {member.name}")
            seen.add(name)
            entry = tarfile.TarInfo(name)
            entry.mode = member.mode & 0o777
            entry.type = member.type
            entry.size = member.size
            if member.isfile():
                with source.extractfile(member) as content:
                    target.addfile(entry, content)
            else:
                target.addfile(entry)


def prepare(args):
    binaries = {
        "horizon/watt-compat.so": args.compat,
        "horizon/bin/Xvfb": args.xvfb,
        "horizon/bin/certutil-real": args.certutil,
    }
    for path in binaries.values():
        check_elf(path)
    scripts = {
        "horizon/watt-session": args.assets / "watt-session",
        "horizon/bin/certutil": args.assets / "watt-certutil",
        "horizon/bin/pkexec": args.assets / "watt-pkexec",
    }
    notices = {
        "Watt-Toolkit-GPL-3.0.txt": args.watt_license,
        "Xorg-server-copyright": args.xorg_license,
        "NSS-copyright": args.nss_license,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output.parent) as temp:
        raw = Path(temp) / "payload.tar"
        compressed = Path(temp) / "payload.tar.zst"
        with tarfile.open(raw, "w") as target:
            copy_watt(args.upstream, target)
            for name, source in binaries.items():
                add_bytes(target, name, source.read_bytes(), 0o755)
            for name, source in scripts.items():
                script = source.read_text(encoding="utf-8")
                if not script.startswith("#!/"):
                    raise ValueError(f"Expected a shell script: {source}")
                add_bytes(target, name, script.encode("utf-8"), 0o755)
            add_bytes(target, "horizon/licenses/NOTICE.txt", NOTICE.encode("utf-8"))
            for name, source in notices.items():
                add_bytes(target, f"horizon/licenses/{name}", source.read_bytes())
        subprocess.run([str(args.zstd), "-q", "-T0", "-8", str(raw), "-o", str(compressed)], check=True)
        os.replace(compressed, args.output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Prepare the bundled Horizon Watt Toolkit asset")
    for name in ("upstream", "compat", "xvfb", "certutil", "watt-license", "xorg-license", "nss-license", "assets", "zstd", "output"):
        parser.add_argument(f"--{name}", required=True, type=Path)
    prepare(parser.parse_args())
