import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import posixpath
import tarfile
from zipfile import ZipFile


UPSTREAM_VERSION = 'v0.4.1-alpha06'
UPSTREAM_SHA256 = '182dc6b315e6798e892fc3b0ece6f8789367bf38d07b2bf5cc5b1efa20153602'
PROFILES_SHA256 = '5e9cf1ba07fa020b0706d6aec1002c8b9fd3be4ae42607e65d7789a79c289480'


def safe_name(name):
    parts = PurePosixPath(name).parts
    if not parts or name.startswith('/') or '..' in parts or '\\' in name:
        raise ValueError(f'Unsafe entry: {name}')
    return parts


def tar_member(member, prefix, archive, output):
    member.name = member.name.removeprefix(prefix + '/')
    safe_name(member.name)
    member.mode &= 0o777
    member.pax_headers.pop('path', None)
    member.pax_headers.pop('linkpath', None)
    if member.islnk():
        if not member.linkname.startswith(prefix + '/'):
            raise ValueError(f'Hard link crosses payload directory: {member.linkname}')
        member.linkname = member.linkname.removeprefix(prefix + '/')
        safe_name(member.linkname)
    elif member.issym():
        parent = posixpath.dirname(member.name)
        link = member.linkname
        if link.startswith('/'):
            member.linkname = posixpath.relpath(link.lstrip('/') or '.', parent or '.')
        normalized = posixpath.normpath(posixpath.join(parent, member.linkname))
        if normalized == '..' or normalized.startswith('../'):
            raise ValueError(f'Symlink escapes payload: {member.name}')
    elif not (member.isdir() or member.isfile()):
        raise ValueError(f'Unexpected entry kind: {member.name}')
    output.addfile(member, archive.extractfile(member) if member.isfile() else None)


def verify_apk(apk_path):
    with apk_path.open('rb') as f:
        apk_sha = hashlib.file_digest(f, 'sha256').hexdigest()
    if apk_sha != UPSTREAM_SHA256:
        raise ValueError('The release APK does not match the published SHA-256')


def stage_overlay_font(apk, output):
    font = apk.read('assets/font/ui.bin')
    if len(font) < 8 or font[:4] != b'NXPF':
        raise ValueError('Invalid nx2Arm overlay font')
    licenses = [info for info in apk.infolist()
                if info.filename.startswith('assets/font/') and info.filename.endswith('.txt')]
    if not any(info.filename == 'assets/font/OFL.txt' for info in licenses):
        raise ValueError('Missing nx2Arm overlay font license')
    output.mkdir(parents=True, exist_ok=False)
    (output / 'ui.bin').write_bytes(font)
    for info in licenses:
        path = output.joinpath(*safe_name(info.filename)[2:])
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(apk.read(info))


def stage(apk_path, output):
    verify_apk(apk_path)
    seen = set()
    with ZipFile(apk_path) as apk:
        manifest = json.loads(apk.read('assets/manifest.json'))
        if manifest['schema'] != 'nx2a.phone-assets.v2':
            raise ValueError('Unexpected nx2Arm payload format')
        payload_stamp = apk.read('assets/payload-stamp').decode('ascii').strip()
        profiles_manifest = apk.read('assets/profiles.json')
        if json.loads(profiles_manifest)['sha256'] != PROFILES_SHA256:
            raise ValueError('The APK profile metadata does not match the published profile ZIP')
        output.mkdir(parents=True, exist_ok=False)
        (output / 'profiles.json').write_bytes(profiles_manifest)
        (output / 'libadrenotools.so').write_bytes(apk.read('lib/arm64-v8a/libadrenotools.so'))
        stage_overlay_font(apk, output / 'font')
        with apk.open('assets/payload.pkg') as raw, tarfile.open(fileobj=raw, mode='r|gz') as src, \
                tarfile.open(output / 'rootfs.pkg', 'w:gz', compresslevel=5) as rootfs, \
                tarfile.open(output / 'dotnet.pkg', 'w:gz', compresslevel=5) as dotnet, \
                tarfile.open(output / 'tools.pkg', 'w:gz', compresslevel=5) as tools:
            for member in src:
                parts = safe_name(member.name)
                if len(parts) == 1 or parts[0] == 'agent':
                    continue
                if parts[0] == 'rootfs':
                    tar_member(member, 'rootfs', src, rootfs)
                    continue
                if parts[:3] == ('tool', 'toolchain', 'dotnet'):
                    if len(parts) > 3:
                        tar_member(member, 'tool/toolchain/dotnet', src, dotnet)
                    continue
                if parts[0] != 'tool':
                    raise ValueError(f'Unexpected payload tree: {member.name}')
                seen.add(member.name)
                tar_member(member, 'tool', src, tools)
        for name in ('tool/porter/phone_cli.py', 'tool/tools/nx_extract/nx_extract.dll', 'tool/toolchain/clang/bin/clang'):
            if name not in seen:
                raise ValueError(f'Missing required tool: {name}')
    identifier = hashlib.sha256(f'horizon-split-tar-v2:{payload_stamp}'.encode()).hexdigest()
    (output / 'build-id').write_text(identifier + '\n', encoding='ascii')
    print(f'Staged {len(seen)} tool entries and both environment archives from nx2Arm {UPSTREAM_VERSION}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=f'Prepare Horizon tools from nx2Arm {UPSTREAM_VERSION}')
    parser.add_argument('apk', type=Path)
    parser.add_argument('output', type=Path, help='New output directory')
    args = parser.parse_args()
    stage(args.apk, args.output)
