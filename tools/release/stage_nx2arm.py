import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import posixpath
import tarfile
from zipfile import ZipFile


UPSTREAM_SHA256 = 'ff5efe54cc4d3bb45764921e44fae5eb041bff399f82e12904236241e381599c'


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


def stage(apk_path, output):
    with apk_path.open('rb') as f:
        apk_sha = hashlib.file_digest(f, 'sha256').hexdigest()
    if apk_sha != UPSTREAM_SHA256:
        raise ValueError('The release APK does not match the published SHA-256')
    output.mkdir(parents=True, exist_ok=False)
    seen = set()
    with ZipFile(apk_path) as apk:
        manifest = json.loads(apk.read('assets/manifest.json'))
        if manifest['schema'] != 'nx2a.phone-assets.v2':
            raise ValueError('Unexpected nx2Arm payload format')
        payload_stamp = apk.read('assets/payload-stamp').decode('ascii').strip()
        (output / 'profiles.json').write_bytes(apk.read('assets/profiles.json'))
        (output / 'libadrenotools.so').write_bytes(apk.read('lib/arm64-v8a/libadrenotools.so'))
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
        for name in ('tool/porter/cli.py', 'tool/tools/nx_extract/nx_extract.dll', 'tool/toolchain/clang/bin/clang'):
            if name not in seen:
                raise ValueError(f'Missing required tool: {name}')
    identifier = hashlib.sha256(f'horizon-split-tar-v2:{payload_stamp}'.encode()).hexdigest()
    (output / 'build-id').write_text(identifier + '\n', encoding='ascii')
    print(f'Staged {len(seen)} tool entries and both environment archives from nx2Arm alpha04')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description='Prepare Horizon tools from nx2Arm v0.4.1-alpha04')
    parser.add_argument('apk', type=Path)
    parser.add_argument('output', type=Path, help='New output directory')
    args = parser.parse_args()
    stage(args.apk, args.output)
