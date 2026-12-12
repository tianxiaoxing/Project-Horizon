#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Build unsigned, plaintext homebrew fixtures for HNR package tests.

    python android/tests/pack_homebrew.py path/to/main.nso work/020/Example --name Example

Writes Example.nsp and Example.xci. Use a self-contained ARM64 NSO you can
redistribute. The NSO is embedded without any modification. Each container
carries a Program NCA3 (ExeFS) and a Meta NCA3 (Application CNMT).

These are development images only. No private material, encryption, signatures,
retail certificates, updates, Control NCA or RomFS. NPDM is minimal process
metadata for the test guest. HNR supplies its own service model. These images
are not for installation on a console and have not been tested on one.

Public layout references at https://switchbrew.org/wiki/ under NPDM, CNMT,
NCA_Format and Gamecard_Format. All offsets use little-endian notation.
"""

import argparse
from hashlib import sha256
from pathlib import Path
from struct import pack, pack_into


SECTOR = 0x200
BLOCK = 0x4000


def digest(data):
    return sha256(data).digest()


def padded(data, multiple):
    return data + bytes(-len(data) % multiple)


def partition(files, hashed=False):
    """PartitionFS, optionally with sector hashes for the gamecard."""
    names = bytearray()
    entries = bytearray()
    offset = 0
    for name, data in files:
        entries += pack("<QQI", offset, len(data), len(names))
        if hashed:
            region = data[:SECTOR]
            entries += pack("<IQ32s", len(region), 0, digest(region))
        else:
            entries += bytes(4)
        names += name.encode("ascii") + b"\0"
        offset += len(data)
    alignment = SECTOR if hashed else 16
    names += bytes(-(16 + len(entries) + len(names)) % alignment)
    magic = b"HFS0" if hashed else b"PFS0"
    header = pack("<4sIII", magic, len(files), len(names), 0)
    return b"".join([header, entries, names] + [data for _, data in files])


def npdm(program_id, name):
    # Main thread on core 0 with a 1 MiB stack and 64-bit addressing.
    meta = bytearray(0x80)
    pack_into("<4s8xBxBB12xI16s", meta, 0, b"META", 7, 0x2C, 0, 0x100000, name)
    # Application, one priority, no filesystem permissions or service names.
    # Allow ExitProcess, SleepThread, GetSystemTick and OutputDebugString.
    caps = pack("<IIII", 7 | (0x2C << 4) | (0x2C << 10),
                15 | ((1 << 7 | 1 << 11) << 5),
                15 | (1 << 29) | ((1 << 6 | 1 << 15) << 5),
                0x1FFF | (1 << 14))
    acid = bytearray(0x240)
    acid += pack("<I40x", 1)
    pack_into("<6I", acid, 0x220, 0x240, 0x2C, len(acid), 0, len(acid), len(caps))
    acid += caps
    pack_into("<4sI8xQQ", acid, 0x200, b"ACID", len(acid) - 0x100, program_id, program_id)
    aci = bytearray(0x40)
    pack_into("<4s12xQ", aci, 0, b"ACI0", program_id)
    aci += pack("<I8xIIII8x", 1, 0x1C, 4, 0x20, 4)
    pack_into("<6I", aci, 0x20, 0x40, 0x24, len(aci), 0, len(aci), len(caps))
    aci += caps
    body = padded(acid, 16)
    pack_into("<4I", meta, 0x70, 0x80 + len(body), len(aci), 0x80, len(acid))
    return bytes(meta + body + aci)


def nca(pfs, program_id, card, content_type):
    # One HierarchicalSha256 section. Hash only actual bytes of the final
    # block. Neither the PFS0 nor its hash table includes alignment padding.
    hashes = b"".join(digest(pfs[i:i + BLOCK]) for i in range(0, len(pfs), BLOCK))
    table = padded(hashes, SECTOR)
    section = table + padded(pfs, SECTOR)
    fs = bytearray(SECTOR)
    pack_into("<HBBB3x32sIIQQQQ", fs, 0, 2, 1, 2, 1, digest(hashes),
              BLOCK, 2, 0, len(hashes), len(table), len(pfs))
    header = bytearray(0xC00)
    size = len(header) + len(section)
    pack_into("<4sBB2xQQ", header, 0x200, b"NCA3", card, content_type, size, program_id)
    pack_into("<II", header, 0x240, len(header) // SECTOR, size // SECTOR)
    header[0x280:0x2A0] = digest(fs)
    header[0x400:0x600] = fs
    return bytes(header) + section


def archives(exefs, program_id, card):
    program = nca(exefs, program_id, card, 0)
    key = digest(program)
    # PackagedContentMetaHeader, ApplicationMetaExtendedHeader, one
    # PackagedContentInfo referring to the actual Program archive, digest.
    cnmt = pack("<QIBxHH14x", program_id, 0, 0x80, 16, 1)
    cnmt += pack("<Q8x", program_id + 0x800)
    cnmt += key + key[:16] + len(program).to_bytes(6, "little") + b"\x01\x00"
    meta = nca(partition([(f"Application_{program_id:016x}.cnmt", cnmt + digest(cnmt))]),
               program_id, card, 1)
    return [(key[:16].hex() + ".nca", program),
            (digest(meta)[:16].hex() + ".cnmt.nca", meta)]


def gamecard(files):
    # Trimmed layout. The normal partition mirrors the Application CNMT.
    update = partition([], True)
    normal = partition([files[1]], True)
    secure = partition(files, True)
    root = partition([("update", update), ("normal", normal), ("secure", secure)], True)
    header = bytearray(0x10000)
    end = (len(header) + len(root)) // SECTOR
    start = end - len(secure) // SECTOR
    pack_into("<4sIIxB10xI", header, 0x100, b"HEAD", start, 0xFFFFFFFF, 0xFA, end - 1)
    pack_into("<QQ32s", header, 0x130, len(header), SECTOR, digest(root[:SECTOR]))
    pack_into("<IIII", header, 0x180, 1, 2, 0, start)
    return bytes(header) + root


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("nso", type=Path)
    parser.add_argument("output", type=Path, help="output path without extension")
    parser.add_argument("--name", default="Application", help="NPDM name, at most 16 UTF-8 bytes")
    parser.add_argument("--id", type=lambda value: int(value, 0), help="aligned application ID")
    args = parser.parse_args()
    name = args.name.encode("utf-8")
    if not name or len(name) > 16 or b"\0" in name:
        parser.error("invalid process name")
    nso = args.nso.read_bytes()
    if len(nso) < 0x100 or nso[:4] != b"NSO0":
        parser.error("expected NSO0 main")
    program_id = args.id
    if program_id is None:
        program_id = 0x01F0000000000000 | (int.from_bytes(digest(nso)[:5], "big") & ~0xFFF)
    if not 0 < program_id < (1 << 64) or program_id & 0xFFF:
        parser.error("application ID must be a positive 64-bit multiple of 0x1000")
    exefs = partition([("main", nso), ("main.npdm", npdm(program_id, name))])
    args.output.parent.mkdir(parents=True, exist_ok=True)
    for suffix, build in ((".nsp", partition), (".xci", gamecard)):
        path = Path(str(args.output) + suffix)
        if path.resolve() == args.nso.resolve():
            parser.error("input and output must be distinct")
        image = build(archives(exefs, program_id, suffix == ".xci"))
        path.write_bytes(image)
        print(f"{path}  {len(image)} bytes  {digest(image).hex()}")


if __name__ == "__main__":
    main()
