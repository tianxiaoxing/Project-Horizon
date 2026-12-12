#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Repackage two published Switch homebrew games for local compatibility tests.

2048 v1.1.0: save these as work/020/2048.nro and work/020/2048-LICENSE.txt:
https://github.com/BernardoGiordano/2048/releases/download/1.1.0/2048.nro
https://raw.githubusercontent.com/BernardoGiordano/2048/1.1.0/LICENSE

Orbit Pong: save these as work/020/other/orbit-pong.nro and work/020/other/LICENSE:
https://raw.githubusercontent.com/jzc9307/NEXARC-Emulator/51ea42526b562c8e0f2b955d389b062d4c37d272/Resources/Homebrew/orbit-pong.nro
https://raw.githubusercontent.com/jzc9307/NEXARC-Emulator/51ea42526b562c8e0f2b955d389b062d4c37d272/LICENSE

    python android/tests/package_games.py
    python android/tests/package_games.py --game "Orbit Pong"

The authors supply NROs. The unsigned NSP and XCI packages are local builds.
Keep upstream license notices with all copies. See android/COMPAT-NOTICE.txt.
"""

import argparse
import subprocess
import sys
from hashlib import sha256
from pathlib import Path
from struct import pack_into, unpack_from


GAMES = {
    "2048": ("2048.nro", "2048-LICENSE.txt", "main.nso",
             "cd7e7f343830920196590d99c82a9f1ab8a375eeaeb943fa6c671aa68250a20d"),
    "Orbit Pong": ("other/orbit-pong.nro", "other/LICENSE", "Orbit Pong.nso",
                   "919dc1708f59a2121ed54cf5a390535fe44b37e270ffd39e2600a1db8c795942"),
}


def package(folder, game):
    filename, notice, executable, expected = GAMES[game]
    source = folder / filename
    nro = source.read_bytes()
    if sha256(nro).hexdigest() != expected:
        raise ValueError(f"expected unmodified upstream {filename}")
    if not (folder / notice).is_file():
        raise ValueError(f"include the upstream MIT license as {notice}")
    print(f"{source}  {len(nro)} bytes  {expected}")
    image_size, = unpack_from("<I", nro, 0x18)
    bss, = unpack_from("<I", nro, 0x38)
    icon_offset, icon_size = unpack_from("<QQ", nro, image_size + 8)
    icon_start = image_size + icon_offset
    icon = nro[icon_start:icon_start + icon_size]

    # The NRO text segment includes its initial branch and MOD0 pointer.
    # Copy all segments unchanged, including any padding and their virtual
    # offsets. NSO0 flags 3..5 enable SHA-256, 0..2 remain uncompressed.
    nso = bytearray(0x100)
    pack_into("<4s8xI", nso, 0, b"NSO0", 0x38)
    nso[0x40:0x60] = nro[0x40:0x60]  # build ID
    for i in range(3):
        offset, size = unpack_from("<II", nro, 0x20 + 8 * i)
        segment = nro[offset:offset + size]
        pack_into("<IIII", nso, 0x10 + 16 * i, len(nso), offset, size, bss if i == 2 else 0)
        pack_into("<I", nso, 0x60 + 4 * i, size)
        pack_into("<32s", nso, 0xA0 + 32 * i, sha256(segment).digest())
        nso.extend(segment)
    if nso[0x100:] != nro[:image_size]:
        raise ValueError("NSO memory image differs from the original executable")
    path = folder / executable
    path.write_bytes(nso)
    print(f"{path}  {len(nso)} bytes  {sha256(nso).hexdigest()}", flush=True)
    if icon:
        (folder / (game + ".jpg")).write_bytes(icon)
    # pack_homebrew derives a stable application ID from each NSO's digest.
    subprocess.run([sys.executable, Path(__file__).with_name("pack_homebrew.py"),
                    path, folder / game, "--name", game], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("directory", nargs="?", type=Path, default=Path("work/020"))
    parser.add_argument("--game", choices=GAMES, help="build just one game")
    args = parser.parse_args()
    for game in ([args.game] if args.game else GAMES):
        package(args.directory, game)


if __name__ == "__main__":
    main()
